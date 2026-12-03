package com.wadadak.course.internal.admin;

import com.wadadak.common.config.TimeConfig;
import com.wadadak.common.entity.UuidV7;
import com.wadadak.common.exception.AppException;
import com.wadadak.common.paging.NumberedPage;
import com.wadadak.common.region.Region;
import com.wadadak.common.region.RegionDirectory;
import com.wadadak.course.CourseErrorCode;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseDetail;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseRow;
import com.wadadak.course.internal.admin.AdminCourseQueries.AdminCourseStats;
import com.wadadak.course.internal.course.Course;
import com.wadadak.course.internal.course.CourseRepository;
import com.wadadak.course.internal.course.CourseType;
import com.wadadak.event.course.CourseStatus;
import com.wadadak.event.course.CourseStatusChangedEvent;
import com.wadadak.member.MemberApi;
import com.wadadak.member.MemberProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 운영자 코스 관리(운영자 웹 "코스 관리"). 보기와 운영자 삭제. */
@Slf4j
@Service
@RequiredArgsConstructor
class AdminCourseService {

    private final AdminCourseQueries queries;
    private final CourseRepository courseRepository;
    private final MemberApi memberApi;
    private final RegionDirectory regions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional(readOnly = true)
    public AdminCourseStats stats() {
        // 이번 주 = 이번 주 월요일 0시(Asia/Seoul)부터. 운영자 리뷰 관리와 같은 기준이다
        LocalDate monday = LocalDate.now(clock.withZone(TimeConfig.SEOUL)).with(DayOfWeek.MONDAY);
        return queries.stats(monday.atStartOfDay(TimeConfig.SEOUL).toInstant());
    }

    @Transactional(readOnly = true)
    public NumberedPage<AdminCourseRow> courses(CourseStatus status, CourseType type, int page, int size) {
        NumberedPage<AdminCourseRow> rows = queries.rows(status, type, page * size, size);
        return new NumberedPage<>(fill(rows.content()), rows.totalCount());
    }

    /** 없으면 COURSE-001 */
    @Transactional(readOnly = true)
    public AdminCourseDetail detail(UUID courseId) {
        AdminCourseDetail detail = queries.detail(courseId);
        if (detail == null) {
            throw new AppException(CourseErrorCode.COURSE_NOT_FOUND);
        }
        return new AdminCourseDetail(fill(List.of(detail.course())).getFirst(), detail.tags(), detail.route(),
                detail.viewCount(), detail.adminMemo());
    }

    /**
     * 운영자 삭제. 등록자 삭제(B7)와 같은 길이다: 지금 숨기고(새로 안 보이고 진입도 막힘) 24시간 뒤 배치가 삭제한다.
     * 상태 변경 이벤트도 같아서 랭킹 · 리뷰 · 러닝 쪽은 등록자 삭제와 똑같이 처리한다.
     * 없음(COURSE-001) → 공개 중이 아님(COURSE-002: 이미 삭제 예정이거나 삭제됨).
     *
     * @param memo 운영자가 남긴 사유(선택). 빈 글자는 없음으로 본다
     */
    @Transactional
    public void delete(UUID courseId, String memo) {
        // 만료 배치 · 완주 연장 · 등록자 삭제와 같은 코스를 함께 바꾸지 않게 행을 잠그고 읽는다
        Course course = courseRepository.findForUpdate(courseId)
                .orElseThrow(() -> new AppException(CourseErrorCode.COURSE_NOT_FOUND));
        if (!course.isActive()) {
            throw new AppException(CourseErrorCode.COURSE_NOT_AVAILABLE);
        }
        Instant now = clock.instant();
        course.deleteByAdmin(memo == null || memo.isBlank() ? null : memo.strip(), now);
        // @Version은 flush할 때 오른다. 바뀐 버전을 이벤트에 실어야 받는 쪽이 순서를 맞춘다(등록자 삭제와 같다)
        courseRepository.flush();
        events.publishEvent(new CourseStatusChangedEvent(UuidV7.create(), now, course.getId(), course.getStatus(),
                course.getStatusReason(), course.getVersion()));
        log.info("운영자 코스 삭제 courseId={} status={} reason={} version={}", course.getId(), course.getStatus(),
                course.getStatusReason(), course.getVersion());
    }

    /** 등록자 닉네임과 지역 이름을 한 번에 받아 채운다. 표시용이라 못 받으면 비워 둔다 */
    private List<AdminCourseRow> fill(List<AdminCourseRow> rows) {
        if (rows.isEmpty()) {
            return rows;
        }
        Set<UUID> creatorIds = rows.stream().map(AdminCourseRow::creatorId).collect(Collectors.toSet());
        Map<UUID, MemberProfile> profiles = memberApi.getProfiles(creatorIds).stream()
                .collect(Collectors.toMap(MemberProfile::memberId, Function.identity()));
        Collection<String> codes = rows.stream().map(AdminCourseRow::regionCode).collect(Collectors.toSet());
        Map<String, Region> regionsByCode = regions.findSigungus(codes).stream()
                .collect(Collectors.toMap(Region::code, Function.identity()));
        return rows.stream().map(row -> row.with(profiles, regionsByCode)).toList();
    }
}
