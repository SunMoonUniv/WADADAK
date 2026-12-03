package com.wadadak.course.internal.admin;

import com.wadadak.common.paging.NumberedPage;
import com.wadadak.common.response.ApiResult;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseDetail;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseRow;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseStats;
import com.wadadak.course.internal.course.CourseType;
import com.wadadak.event.course.CourseStatus;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 운영자 웹 "코스 관리". 회원 JWT가 아니라 운영자 계정(HTTP Basic)으로만 부른다(SecurityConfig가 {@code /api/v1/admin/**}를 막는다).
 *
 * <p>나중에 course를 떼어내면 게이트웨이가 {@code /api/v1/admin/courses}를 course로 보낸다.
 * 페이지는 0부터, 한 페이지 1~100개(기본 20). 범위 밖이면 COMMON-001.
 */
@RestController
@RequestMapping("/api/v1/admin/courses")
@RequiredArgsConstructor
class AdminCourseController {

    private final AdminCourseService service;

    @Operation(summary = "[운영자] 코스 관리 숫자 카드",
            description = "공개 중 · 이번 주 등록(월요일부터, Asia/Seoul) · 삭제 예정(숨겨져 24시간 뒤 삭제를 기다림) · 운영자 삭제 누적.")
    @GetMapping("/stats")
    ApiResult<AdminCourseStats> stats() {
        return ApiResult.success(service.stats());
    }

    @Operation(summary = "[운영자] 코스 목록",
            description = "최근 등록순. status: ACTIVE 공개 중 · HIDDEN 삭제 예정 · DELETED 삭제됨, type: CUSTOM 직접 그림 · GPS 달린 길. "
                    + "statusReason: EXPIRED 기간 만료 · USER_DELETED 등록자 삭제 · ADMIN_DELETED 운영자 삭제. "
                    + "region은 출발점의 시 · 군 · 구, 닉네임 · 지역을 못 받으면 null. 삭제된 코스는 통계가 지워져 완주 · 리뷰가 0이다.")
    @GetMapping
    ApiResult<NumberedPage<AdminCourseRow>> courses(
            @RequestParam(required = false) CourseStatus status,
            @RequestParam(required = false) CourseType type,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResult.success(service.courses(status, type, page, size));
    }

    @Operation(summary = "[운영자] 코스 상세",
            description = "목록 한 줄 값(course)과 특징 · 경로(첫 점 출발) · 조회 수 · 운영자 삭제 사유(adminMemo). 없으면 COURSE-001.")
    @GetMapping("/{courseId}")
    ApiResult<AdminCourseDetail> detail(@PathVariable UUID courseId) {
        return ApiResult.success(service.detail(courseId));
    }

    @Operation(summary = "[운영자] 코스 삭제",
            description = "등록자 삭제와 같게 지금 숨기고(목록 · 지도 · 검색에서 빠지고 진입도 막힘) 24시간 뒤 삭제한다. 되돌릴 수 없다. "
                    + "memo는 삭제 사유(선택, 200자)로 운영자 웹에서만 보인다. 등록자의 내 코스에는 삭제 예정으로 보인다. "
                    + "없음 COURSE-001, 이미 삭제 예정 · 삭제됨 COURSE-002.")
    @PostMapping("/{courseId}/delete")
    ApiResult<Void> delete(@PathVariable UUID courseId, @Valid @RequestBody DeleteCourseRequest request) {
        service.delete(courseId, request.memo());
        return ApiResult.success();
    }

    /** @param memo 삭제 사유(선택, 200자) */
    record DeleteCourseRequest(@Size(max = 200) String memo) {
    }
}
