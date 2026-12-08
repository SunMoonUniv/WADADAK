package com.wadadak.run.internal.metrics;

import java.util.List;

/**
 * 추정 소모 칼로리. 앱 run_calories.dart와 계산 순서까지 같게 유지한다.
 * <ul>
 *   <li>CALORIE_V1(PACE_V4 이하·버전 없음): 체중 × 거리(km). 과거 기록은 다시 계산하지 않는다</li>
 *   <li>CALORIE_V2(PACE_V5): ACSM 산소 소비 공식. 이동 구간마다 걷기/달리기 계수와 안정 대사를 더하고,
 *       오르막은 누적 상승 높이만큼 더한다. 정지·일시정지·GPS 공백 시간은 지어내지 않는다</li>
 * </ul>
 */
public final class RunCalories {
    public static final String VERSION_V2 = "PACE_V5";
    /** 걷기→달리기로 바뀌는 보통 속도(약 7.2km/h). 이보다 느린 이동 구간은 걷기 공식을 쓴다 */
    public static final double WALK_MAX_MPS = 2.0;
    static final double WALK_ML_PER_KG_M = 0.1, RUN_ML_PER_KG_M = 0.2;
    static final double REST_ML_PER_KG_MIN = 3.5, CLIMB_ML_PER_KG_M = 0.9;
    /** 산소 1L ≈ 5kcal. ml/kg × kg ÷ 1000 × 5 = ÷ 200 */
    static final double ML_PER_KCAL = 200.0;

    private RunCalories() {}

    public static Double estimate(String calculationVersion, Double weightKg, double distanceM,
                                  List<FreeRunCalculator.Travel> travels, Double elevationGainM) {
        if (weightKg == null) return null;
        if (!VERSION_V2.equals(calculationVersion)) return weightKg * distanceM / 1000.0;
        double oxygen = 0;
        for (FreeRunCalculator.Travel t : travels) {
            long dt = t.end() - t.start();
            if (dt <= 0) continue;
            double perMeter = t.distance() * 1000 < WALK_MAX_MPS * dt ? WALK_ML_PER_KG_M : RUN_ML_PER_KG_M;
            oxygen += perMeter * t.distance() + REST_ML_PER_KG_MIN * dt / 60000.0;
        }
        if (elevationGainM != null && elevationGainM > 0) oxygen += CLIMB_ML_PER_KG_M * elevationGainM;
        return oxygen * weightKg / ML_PER_KCAL;
    }
}
