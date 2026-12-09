package com.wadadak.run.internal.judging;

import com.wadadak.run.internal.GpsQuality;
import com.wadadak.run.internal.RunContracts.CourseOutcome;
import com.wadadak.run.internal.RunContracts.Input;
import com.wadadak.run.internal.RunContracts.Kind;

import java.util.ArrayList;
import java.util.List;

/**
 * 이상 기록 표시. 속도 상한(12m/s) 안쪽 부정행위(자전거·킥보드 등)를 의심 사유로만 남긴다.
 * 정책 ERR-08에 따라 판정·랭킹에는 손대지 않고, 관리자가 조회해 판단한다.
 */
public final class RunSuspicion {

    public enum Reason {
        /** 코스 완주 시간이 거리별 하한(세계기록 × {@link #RECORD_MARGIN})보다 빠름 */
        PACE_TOO_FAST,
        /** 달리는 속도 구간에서 보폭(거리 ÷ 걸음)이 {@link #MAX_STRIDE_M}를 넘는 거리 비율이 {@link #MAX_BAD_STRIDE_RATIO} 초과 */
        STRIDE_IMPLAUSIBLE,
        /** 케이던스 입력이 하나도 없어 보폭을 볼 수 없음. 걸음 센서가 없는 기기도 여기 걸린다 */
        NO_CADENCE,
        /** 앱이 모의 위치(Android isMock)를 감지해 그 구간을 GAP(reason {@link #MOCK_LOCATION_GAP})으로 보냄 */
        MOCK_LOCATION
    }

    /** 앱이 모의 위치 점을 버리고 남기는 GAP 사유 */
    static final String MOCK_LOCATION_GAP = "MOCK_LOCATION";

    // ponytail: 실주행 검증 전 잠정값. 오탐이 보이면 조정하고, 확정되면 설정으로 옮긴다
    static final double RECORD_MARGIN = 1.1;
    static final double MAX_STRIDE_M = 2.2;
    static final double MAX_BAD_STRIDE_RATIO = 0.2;
    /** 이보다 느린 구간은 보폭을 보지 않는다(걷기·정지). 9km/h */
    static final double RUNNING_SPEED_MPS = 2.5;
    /** 걸음 표본 시간 중 GPS가 덮은 비율이 이보다 낮으면 그 표본은 보지 않는다 */
    static final double MIN_GPS_COVERAGE = 0.5;

    /** 남자 세계기록(거리 m, 시간 초): 1km · 5km · 10km · 하프 · 풀. 사이는 페이스를 선형 보간한다 */
    private static final double[][] WORLD_RECORDS = {
            {1000, 132}, {5000, 755}, {10000, 1571}, {21097.5, 3402}, {42195, 7235}};

    private RunSuspicion() {
    }

    /**
     * @param course 코스 판정 결과. 자유 러닝이면 null
     * @param inputs 업로드된 원본 입력(seq 순)
     */
    public static List<Reason> check(CourseOutcome course, List<Input> inputs) {
        List<Reason> reasons = new ArrayList<>();
        if (course != null && course.completed()
                && course.courseElapsedSeconds() < minSeconds(course.courseDistanceMeters())) {
            reasons.add(Reason.PACE_TOO_FAST);
        }
        List<Input> cadence = inputs.stream().filter(i -> i.kind() == Kind.CADENCE).toList();
        if (cadence.isEmpty()) {
            reasons.add(Reason.NO_CADENCE);
        } else if (badStrideRatio(cadence, travels(inputs)) > MAX_BAD_STRIDE_RATIO) {
            reasons.add(Reason.STRIDE_IMPLAUSIBLE);
        }
        if (inputs.stream().anyMatch(i -> i.kind() == Kind.GAP && MOCK_LOCATION_GAP.equals(i.reason()))) {
            reasons.add(Reason.MOCK_LOCATION);
        }
        return List.copyOf(reasons);
    }

    /** 거리별 하한 시간(초) = 보간한 세계기록 페이스 × 거리 × 여유 */
    static double minSeconds(double meters) {
        double[] first = WORLD_RECORDS[0];
        double[] last = WORLD_RECORDS[WORLD_RECORDS.length - 1];
        double pace; // 초/m
        if (meters <= first[0]) {
            pace = first[1] / first[0];
        } else if (meters >= last[0]) {
            pace = last[1] / last[0];
        } else {
            int i = 1;
            while (WORLD_RECORDS[i][0] < meters) {
                i++;
            }
            double[] a = WORLD_RECORDS[i - 1];
            double[] b = WORLD_RECORDS[i];
            double t = (meters - a[0]) / (b[0] - a[0]);
            pace = a[1] / a[0] + (b[1] / b[0] - a[1] / a[0]) * t;
        }
        return pace * meters * RECORD_MARGIN;
    }

    /** 이어진 GPS 두 표본 사이 이동. 거리 계산(FreeRunCalculator)과 같은 품질·속도·간격 기준 */
    private record Travel(long start, long end, double meters) {
    }

    private static List<Travel> travels(List<Input> inputs) {
        List<Travel> travels = new ArrayList<>();
        Input previous = null;
        boolean paused = false;
        for (Input p : inputs) {
            switch (p.kind()) {
                case PAUSE -> { paused = true; previous = null; }
                case RESUME -> { paused = false; previous = null; }
                case GAP -> previous = null;
                case GPS -> {
                    if (paused || !GpsQuality.good(p)) { previous = null; continue; }
                    if (previous != null) {
                        long dt = p.elapsedMs() - previous.elapsedMs();
                        double d = previous.location().distanceMeters(p.location());
                        if (dt > 0 && dt <= GpsQuality.MAX_INTERVAL_MS && d / (dt / 1000.0) <= GpsQuality.MAX_SPEED_MPS) {
                            travels.add(new Travel(previous.elapsedMs(), p.elapsedMs(), d));
                        }
                    }
                    previous = p;
                }
                default -> {
                }
            }
        }
        return travels;
    }

    /**
     * 달리는 속도인 걸음 표본들의 거리 중 보폭이 상한을 넘는 거리 비율. 볼 표본이 없으면 0.
     * ponytail: 표본 × 이동 이중 반복 O(n·m). 4시간 기록도 수천만 번 이하라 그대로 둔다. 느려지면 두 포인터로 바꾼다
     */
    private static double badStrideRatio(List<Input> cadence, List<Travel> travels) {
        double judged = 0;
        double bad = 0;
        for (Input c : cadence) {
            long end = c.sampleEndMs() != null ? c.sampleEndMs() : c.elapsedMs();
            long start = end - c.durationMs();
            double meters = 0;
            long covered = 0;
            for (Travel t : travels) {
                long overlap = Math.min(t.end(), end) - Math.max(t.start(), start);
                if (overlap > 0) {
                    meters += t.meters() * overlap / (t.end() - t.start());
                    covered += overlap;
                }
            }
            if (covered < c.durationMs() * MIN_GPS_COVERAGE) {
                continue;
            }
            meters = meters * c.durationMs() / covered; // GPS가 덮지 못한 부분까지 같은 속도로 본다
            if (meters / (c.durationMs() / 1000.0) < RUNNING_SPEED_MPS) {
                continue;
            }
            judged += meters;
            if (c.steps() == 0 || meters / c.steps() > MAX_STRIDE_M) {
                bad += meters;
            }
        }
        return judged == 0 ? 0 : bad / judged;
    }
}
