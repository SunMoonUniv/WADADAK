package com.wadadak.run.internal.metrics;

import java.util.List;

/**
 * 추정 소모 칼로리. 앱 run_calories.dart와 계산 순서까지 같게 유지한다.
 * <ul>
 *   <li>CALORIE_V1(PACE_V4 이하·버전 없음): 체중 × 거리(km). 과거 기록은 다시 계산하지 않는다</li>
 *   <li>CALORIE_V2(PACE_V5): 걷기 구간은 Pandolf 걷기 공식(1.5 + 1.5v² W/kg), 달리기 구간은 ACSM 달리기 공식
 *       (0.2 ml/kg/m + 안정 3.5 ml/kg/분)을 쓴다. 오르막은 누적 상승에 들어간 오르막마다 높이 × 계수를 더하는데,
 *       그 시간에 걸은 비율만큼 걷기 1.8, 달린 비율만큼 달리기 0.9 ml/kg/m를 쓴다(ACSM).
 *       내리막은 내려간 높이 1m마다 (0.9 − 2.5 × 경사) ml/kg를 뺀다. 완만할수록 많이 아끼고, 가파르면 제동에 힘을 써서
 *       덜 아끼다가 경사 36%부터는 빼지 않는다(Minetti 2002 곡선 근사). 경사는 내려간 높이 ÷ 그동안 이동한 거리다.
 *       정지·일시정지·GPS 공백 시간은 지어내지 않는다</li>
 * </ul>
 */
public final class RunCalories {
    public static final String VERSION_V2 = "PACE_V5";
    /** 걷기→달리기로 바뀌는 보통 속도(약 7.2km/h). 이보다 느린 이동 구간은 걷기 공식을 쓴다 */
    public static final double WALK_MAX_MPS = 2.0;
    /** Pandolf(1977) 걷기: 서 있는 대사 1.5 W/kg + 1.5 × 속도² W/kg. ACSM 걷기 공식은 빠른 걸음에서 낮게 나와 쓰지 않는다 */
    static final double WALK_STAND_W_PER_KG = 1.5, WALK_SPEED_W_PER_KG = 1.5;
    /** 산소 1ml ≈ 5cal = 20.92J. 걷기 에너지(J/kg)를 산소(ml/kg)로 바꿀 때 쓴다 */
    static final double J_PER_ML = 20.92;
    static final double RUN_ML_PER_KG_M = 0.2;
    static final double REST_ML_PER_KG_MIN = 3.5, RUN_CLIMB_ML_PER_KG_M = 0.9, WALK_CLIMB_ML_PER_KG_M = 1.8;
    /** 내리막 1m당 아끼는 산소: 거의 평평할 때 0.9 ml/kg, 경사 1(100%)당 2.5씩 줄어 36%에서 0이 된다 */
    static final double DESCENT_ML_PER_KG_M = 0.9, DESCENT_GRADE_LOSS = 2.5;
    /** 누적 상승에 더해진 오르막(또는 같은 방법으로 찾은 내리막) 하나. 시각은 기록 시작부터의 ms, 높이는 양수 */
    public record Climb(long startMs, long endMs, double heightM) {}
    /** 산소 1L ≈ 5kcal. ml/kg × kg ÷ 1000 × 5 = ÷ 200 */
    static final double ML_PER_KCAL = 200.0;

    private RunCalories() {}

    static boolean walking(FreeRunCalculator.Travel t) {
        return t.distance() * 1000 < WALK_MAX_MPS * (t.end() - t.start());
    }

    public static Double estimate(String calculationVersion, Double weightKg, double distanceM,
                                  List<FreeRunCalculator.Travel> travels, List<Climb> climbs, List<Climb> descents) {
        if (weightKg == null) return null;
        if (!VERSION_V2.equals(calculationVersion)) return weightKg * distanceM / 1000.0;
        double oxygen = 0;
        for (FreeRunCalculator.Travel t : travels) {
            long dt = t.end() - t.start();
            if (dt <= 0) continue;
            if (walking(t)) {
                double speed = t.distance() * 1000 / dt;
                oxygen += (WALK_STAND_W_PER_KG + WALK_SPEED_W_PER_KG * speed * speed) * dt / 1000.0 / J_PER_ML;
            } else {
                oxygen += RUN_ML_PER_KG_M * t.distance() + REST_ML_PER_KG_MIN * dt / 60000.0;
            }
        }
        for (Climb c : climbs) {
            if (!(c.heightM() > 0)) continue;
            long walkMs = 0, runMs = 0;
            for (FreeRunCalculator.Travel t : travels) {
                long overlap = Math.min(t.end(), c.endMs()) - Math.max(t.start(), c.startMs());
                if (overlap <= 0) continue;
                if (walking(t)) walkMs += overlap; else runMs += overlap;
            }
            oxygen += walkMs + runMs == 0 ? RUN_CLIMB_ML_PER_KG_M * c.heightM()
                : c.heightM() * (WALK_CLIMB_ML_PER_KG_M * walkMs + RUN_CLIMB_ML_PER_KG_M * runMs) / (walkMs + runMs);
        }
        for (Climb d : descents) {
            if (!(d.heightM() > 0)) continue;
            double distance = 0;
            for (FreeRunCalculator.Travel t : travels) {
                long dt = t.end() - t.start();
                long overlap = Math.min(t.end(), d.endMs()) - Math.max(t.start(), d.startMs());
                if (dt <= 0 || overlap <= 0) continue;
                distance += t.distance() * overlap / dt;
            }
            // 그동안 이동이 없으면 경사를 알 수 없으므로 빼지 않는다
            if (!(distance > 0)) continue;
            oxygen -= d.heightM() * Math.max(0, DESCENT_ML_PER_KG_M - DESCENT_GRADE_LOSS * d.heightM() / distance);
        }
        return oxygen * weightKg / ML_PER_KCAL;
    }
}
