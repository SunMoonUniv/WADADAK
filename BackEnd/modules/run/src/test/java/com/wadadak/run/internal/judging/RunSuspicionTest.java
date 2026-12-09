package com.wadadak.run.internal.judging;

import com.wadadak.run.internal.RunContracts.CourseOutcome;
import com.wadadak.run.internal.RunContracts.Input;
import com.wadadak.run.internal.RunContracts.Kind;
import com.wadadak.run.internal.judging.RunSuspicion.Reason;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static com.wadadak.run.internal.judging.RouteGeometryTest.geo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RunSuspicionTest {

    static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");

    /** 1초마다 GPS로 speed(m/s) 직진, 5초마다 걸음 표본(stepsPerSecond). stepsPerSecond가 음수면 걸음 표본 없음 */
    static List<Input> run(int seconds, double speed, double stepsPerSecond) {
        List<Input> inputs = new ArrayList<>();
        inputs.add(input(inputs, Kind.START, 0, null, null, null, null));
        for (int s = 1; s <= seconds; s++) {
            long ms = s * 1000L;
            inputs.add(input(inputs, Kind.GPS, ms, geo(speed * s, 0), 5.0, null, null));
            if (stepsPerSecond >= 0 && s % 5 == 0) {
                inputs.add(input(inputs, Kind.CADENCE, ms, null, null, (int) Math.round(stepsPerSecond * 5), 5000L));
            }
        }
        inputs.add(input(inputs, Kind.END, seconds * 1000L, null, null, null, null));
        return inputs;
    }

    static Input input(List<Input> inputs, Kind kind, long ms, com.wadadak.common.geo.GeoPoint at, Double accuracy,
                       Integer steps, Long durationMs) {
        return new Input(inputs.size(), kind, ms, T0.plusMillis(ms), at, accuracy, null, null, null,
                steps, durationMs, durationMs == null ? null : ms, null, null, null, null);
    }

    static CourseOutcome completed(int meters, long seconds) {
        return new CourseOutcome(null, "코스", 1, meters, true, "COMPLETED", meters, 100, T0, seconds, seconds, true);
    }

    @Test
    void mockLocationGapIsFlagged() {
        List<Input> inputs = run(300, 3.3, 2.8);
        inputs.add(inputs.size() - 1, new Input(inputs.size() - 1, Kind.GAP, 150_000, T0.plusMillis(150_000), null, null,
                "MOCK_LOCATION", null, null, null, null, null, null, null, null, null));
        assertThat(RunSuspicion.check(null, inputs)).containsExactly(Reason.MOCK_LOCATION);
        // 일반 GPS 끊김은 의심하지 않는다
        List<Input> ordinary = run(300, 3.3, 2.8);
        ordinary.add(ordinary.size() - 1, new Input(ordinary.size() - 1, Kind.GAP, 150_000, T0.plusMillis(150_000), null, null,
                "NO_FIX", null, null, null, null, null, null, null, null, null));
        assertThat(RunSuspicion.check(null, ordinary)).isEmpty();
    }

    @Test
    void ordinaryRunIsClean() {
        // 3.3m/s(5:03/km), 초당 2.8걸음 → 보폭 1.18m
        assertThat(RunSuspicion.check(completed(1000, 303), run(300, 3.3, 2.8))).isEmpty();
    }

    @Test
    void bicycleHasNoSteps() {
        // 7m/s 자전거, 폰이 걸음을 거의 세지 않음 → 보폭 7m 이상
        assertThat(RunSuspicion.check(null, run(300, 7, 0.4))).containsExactly(Reason.STRIDE_IMPLAUSIBLE);
    }

    @Test
    void missingCadenceIsFlaggedSeparately() {
        assertThat(RunSuspicion.check(null, run(60, 3, -1))).containsExactly(Reason.NO_CADENCE);
    }

    @Test
    void slowSectionsAreNotJudged() {
        // 걷기 1.4m/s에 걸음이 적어도(보폭 2.8m) 달리는 속도가 아니면 보지 않는다
        assertThat(RunSuspicion.check(null, run(60, 1.4, 0.5))).isEmpty();
    }

    @Test
    void courseFasterThanRecordFloorIsFlagged() {
        // 5km 하한 = 755 × 1.1 = 830.5초
        assertThat(RunSuspicion.minSeconds(5000)).isCloseTo(830.5, within(1e-9));
        List<Input> clean = run(60, 3.3, 2.8);
        assertThat(RunSuspicion.check(completed(5000, 830), clean)).containsExactly(Reason.PACE_TOO_FAST);
        assertThat(RunSuspicion.check(completed(5000, 831), clean)).isEmpty();
        // 미완주는 랭킹에 안 오르므로 보지 않는다
        CourseOutcome incomplete = new CourseOutcome(null, "코스", 1, 5000, false, "DISTANCE_SHORT", 100, 2, null, 60, 60, false);
        assertThat(RunSuspicion.check(incomplete, clean)).isEmpty();
    }

    @Test
    void eventFromBeforeSuspicionFieldStillReads() {
        // 배포 순서가 섞여도(필드 없는 메시지 · DLQ 재처리) core가 빈 목록으로 받는다
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var event = new com.wadadak.event.run.RunSessionEndedEvent(java.util.UUID.randomUUID(), T0, java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), null, false, 1000, 0, 0, 0, 0, false, null, T0, T0, T0, "v", List.of("NO_CADENCE"));
        String withField = json.writeValueAsString(event);
        assertThat(json.readValue(withField, com.wadadak.event.run.RunSessionEndedEvent.class).suspicionReasons())
                .containsExactly("NO_CADENCE");
        String old = withField.replace(",\"suspicionReasons\":[\"NO_CADENCE\"]", "");
        assertThat(old).doesNotContain("suspicionReasons");
        assertThat(json.readValue(old, com.wadadak.event.run.RunSessionEndedEvent.class).suspicionReasons()).isEmpty();
    }

    @Test
    void recordFloorInterpolatesAndClampsPace() {
        // 1km 미만·풀 초과는 끝 페이스, 사이는 페이스 보간이라 거리가 늘수록 하한도 는다
        assertThat(RunSuspicion.minSeconds(500)).isCloseTo(132 * 0.5 * 1.1, within(1e-9));
        assertThat(RunSuspicion.minSeconds(50000)).isCloseTo(7235.0 / 42195 * 50000 * 1.1, within(1e-9));
        assertThat(RunSuspicion.minSeconds(7500)).isBetween(RunSuspicion.minSeconds(5000), RunSuspicion.minSeconds(10000));
    }
}
