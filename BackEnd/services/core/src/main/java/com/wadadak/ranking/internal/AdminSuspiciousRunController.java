package com.wadadak.ranking.internal;

import com.wadadak.common.paging.NumberedPage;
import com.wadadak.common.response.ApiResult;
import com.wadadak.ranking.internal.AdminSuspiciousRunService.Reason;
import com.wadadak.ranking.internal.AdminSuspiciousRunService.SuspiciousRun;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 운영자 이상 기록 조회. 운영자 계정(HTTP Basic)으로만 부른다(SecurityConfig의 /api/v1/admin/**). 조회만 하고 처리하지 않는다. */
@RestController
@RequestMapping("/api/v1/admin/suspicious-runs")
@RequiredArgsConstructor
class AdminSuspiciousRunController {

    private final AdminSuspiciousRunService service;

    @Operation(summary = "[운영자] 이상 기록 목록",
            description = "의심 사유가 있는 삭제 안 된 기록, 최근 등록 순. 의심일 뿐 부정 기록으로 확정한 것이 아니고 랭킹에도 그대로 있다. "
                    + "reason은 그 사유가 들어 있는 기록만(PACE_TOO_FAST 코스 기록이 하한보다 빠름 · STRIDE_IMPLAUSIBLE 보폭이 비정상 · "
                    + "NO_CADENCE 걸음 기록 없음 · MOCK_LOCATION 모의 위치 감지), days는 최근 며칠(오늘 포함, Asia/Seoul, 1~365). "
                    + "코스 칸(courseId · courseName · courseElapsedSeconds · courseDistanceMeters)은 코스를 완주한 기록에만 있고 "
                    + "자유 러닝 · 미완주는 null. 코스 이름 · 닉네임을 못 받으면 null. 페이지는 0부터, 한 페이지 1~100개(기본 20).")
    @GetMapping
    ApiResult<NumberedPage<SuspiciousRun>> list(
            @RequestParam(required = false) Reason reason,
            @RequestParam(required = false) @Min(1) @Max(365) Integer days,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResult.success(service.list(reason, days, page, size));
    }
}
