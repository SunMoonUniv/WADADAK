package com.wadadak.course.internal.admin;

import com.wadadak.common.geo.GeoPoint;
import com.wadadak.common.paging.NumberedPage;
import com.wadadak.common.region.Region;
import com.wadadak.course.internal.course.CourseGeometry;
import com.wadadak.course.internal.course.CourseTag;
import com.wadadak.course.internal.course.CourseType;
import com.wadadak.course.internal.course.Difficulty;
import com.wadadak.course.internal.course.Retention;
import com.wadadak.event.course.CourseStatus;
import com.wadadak.event.course.CourseStatusReason;
import com.wadadak.member.MemberProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 운영자 코스 관리 SQL과 응답 모양. 화면 조회라 JPA 대신 {@link JdbcClient}로 직접 읽는다(운영자 리뷰 관리와 같다).
 *
 * <p>[번호 페이징] {@code count(*) OVER ()}는 LIMIT으로 자르기 전의 전체 행 수를 행마다 붙여 준다.
 * 그래서 개수 · 목록 쿼리를 따로 보내지 않아도 표 아래 페이지 번호를 그릴 수 있다.
 */
@Repository
@RequiredArgsConstructor
class AdminCourseQueries {

    /**
     * 표 한 줄 값. 뒤에 WHERE를 붙인다. 통계 행이 없는 코스(완주 · 리뷰 0)도 나오게 LEFT JOIN 한다.
     * 완주 · 리뷰 수는 내 코스(G4)처럼 0 아래로 내보내지 않는다(증감 순서가 꼬이면 -1이 될 수 있다).
     * greatest는 NULL(통계 행 없음)을 건너뛰어 0이 된다. 평점은 리뷰 API처럼 소수 첫째 자리 반올림이다.
     * {@code %s}에는 더 읽을 칸을 넣는다(목록은 전체 개수, 상세는 경로 등).
     */
    private static final String ROWS = """
            SELECT c.id, c.name, c.course_type, c.difficulty, c.creator_id, c.sigungu_code, c.distance_meters,
                   c.status, c.status_reason, c.created_at, c.expires_at, c.hidden_at,
                   greatest(s.completion_count, 0) AS completion_count, greatest(s.review_count, 0) AS review_count,
                   CASE WHEN s.review_count > 0 THEN round(s.rating_sum::numeric / s.review_count, 1) END AS average_rating%s
            FROM course.courses c
            LEFT JOIN course.course_stats s ON s.course_id = c.id
            """;

    private final JdbcClient jdbc;

    /**
     * 숫자 카드. 삭제 예정 = 숨겨져 24시간 뒤 삭제를 기다리는 코스(만료 · 등록자 삭제 · 운영자 삭제 모두).
     *
     * @param weekStart 이번 주 월요일 0시(Asia/Seoul)
     */
    AdminCourseStats stats(Instant weekStart) {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE status = 'ACTIVE') AS active_courses,
                               count(*) FILTER (WHERE created_at >= :weekStart) AS week_registered,
                               count(*) FILTER (WHERE status = 'HIDDEN') AS deleting_courses,
                               count(*) FILTER (WHERE status_reason = 'ADMIN_DELETED') AS admin_deleted
                        FROM course.courses""")
                .param("weekStart", timestamp(weekStart))
                .query((rs, rowNum) -> new AdminCourseStats(rs.getLong("active_courses"), rs.getLong("week_registered"),
                        rs.getLong("deleting_courses"), rs.getLong("admin_deleted")))
                .single();
    }

    /**
     * 최근 등록순.
     *
     * @param status 이 상태만. {@code null}이면 전체
     * @param type   이 등록 방식만. {@code null}이면 전체
     */
    NumberedPage<AdminCourseRow> rows(CourseStatus status, CourseType type, int offset, int limit) {
        // 조건이 있을 때만 WHERE에 붙인다. "? IS NULL OR …"로 쓰면 PostgreSQL이 null 파라미터의 타입을 몰라 실패한다
        String sql = ROWS.formatted(", count(*) OVER () AS total") + "WHERE TRUE"
                + (status == null ? "" : " AND c.status = :status")
                + (type == null ? "" : " AND c.course_type = :type")
                + " ORDER BY c.created_at DESC, c.id DESC LIMIT :limit OFFSET :offset";
        JdbcClient.StatementSpec query = jdbc.sql(sql).param("limit", limit).param("offset", offset);
        if (status != null) {
            query = query.param("status", status.name());
        }
        if (type != null) {
            query = query.param("type", type.name());
        }
        long[] total = {0};
        List<AdminCourseRow> rows = query.query((rs, rowNum) -> {
            total[0] = rs.getLong("total");
            return row(rs);
        }).list();
        return new NumberedPage<>(rows, total[0]);
    }

    /** 상세. 없으면 {@code null} */
    AdminCourseDetail detail(UUID courseId) {
        return jdbc.sql(ROWS.formatted(", c.tags, ST_AsBinary(c.route) AS route, coalesce(s.view_count, 0) AS view_count, c.admin_memo")
                        + "WHERE c.id = :courseId")
                .param("courseId", courseId)
                .query((rs, rowNum) -> new AdminCourseDetail(row(rs),
                        Arrays.stream((String[]) rs.getArray("tags").getArray()).map(CourseTag::valueOf).sorted().toList(),
                        CourseGeometry.points(rs.getBytes("route")), rs.getLong("view_count"), rs.getString("admin_memo")))
                .optional()
                .orElse(null);
    }

    /** 등록자 닉네임 · 지역 이름은 서비스가 member · 공통 지역에서 한 번에 받아 {@link AdminCourseRow#with}로 채운다 */
    private static AdminCourseRow row(ResultSet rs) throws SQLException {
        CourseStatus status = CourseStatus.valueOf(rs.getString("status"));
        String reason = rs.getString("status_reason");
        OffsetDateTime hiddenAt = rs.getObject("hidden_at", OffsetDateTime.class);
        BigDecimal rating = rs.getBigDecimal("average_rating");
        return new AdminCourseRow(rs.getObject("id", UUID.class), rs.getString("name"),
                CourseType.valueOf(rs.getString("course_type")), Difficulty.valueOf(rs.getString("difficulty")),
                rs.getObject("creator_id", UUID.class), null, rs.getString("sigungu_code"), null,
                rs.getInt("distance_meters"), rs.getInt("completion_count"), rs.getInt("review_count"),
                rating == null ? null : rating.doubleValue(), status,
                reason == null ? null : CourseStatusReason.valueOf(reason),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                // 삭제 예정 시각은 숨긴 시각 + 24시간(내 코스 카드와 같다). 이미 삭제됐거나 공개 중이면 없음
                status == CourseStatus.HIDDEN ? hiddenAt.toInstant().plus(Retention.DELETE_AFTER) : null);
    }

    /** PostgreSQL 드라이버는 Instant를 바로 받지 못해서 UTC 시각으로 바꿔 넘긴다. */
    private static OffsetDateTime timestamp(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /**
     * 숫자 카드.
     *
     * @param deletingCourses 숨겨져 삭제를 기다리는 코스
     * @param adminDeleted    운영자가 삭제한 코스 누적(삭제 예정 · 삭제됨 모두)
     */
    record AdminCourseStats(long activeCourses, long weekRegistered, long deletingCourses, long adminDeleted) {
    }

    /**
     * 표 한 줄.
     *
     * @param creatorNickname 못 받으면 {@code null}(웹은 "알 수 없음")
     * @param regionCode      출발점의 시 · 군 · 구 법정동 코드
     * @param region          그 이름. 못 찾으면 {@code null}
     * @param averageRating   리뷰가 없으면 {@code null}
     * @param statusReason    공개 중이면 {@code null}
     * @param deleteAt        삭제 예정(HIDDEN)일 때만 삭제될 시각
     */
    record AdminCourseRow(UUID courseId, String name, CourseType courseType, Difficulty difficulty,
                          UUID creatorId, String creatorNickname, String regionCode, Region region,
                          int distanceMeters, int completionCount, int reviewCount, Double averageRating,
                          CourseStatus status, CourseStatusReason statusReason,
                          Instant createdAt, Instant expiresAt, Instant deleteAt) {

        AdminCourseRow with(Map<UUID, MemberProfile> profiles, Map<String, Region> regions) {
            MemberProfile profile = profiles.get(creatorId);
            return new AdminCourseRow(courseId, name, courseType, difficulty, creatorId,
                    profile == null ? null : profile.nickname(), regionCode, regions.get(regionCode),
                    distanceMeters, completionCount, reviewCount, averageRating, status, statusReason,
                    createdAt, expiresAt, deleteAt);
        }
    }

    /**
     * 상세 패널. 표 한 줄 값에 특징 · 경로(첫 점 출발) · 조회 수 · 운영자 삭제 사유를 더한다.
     *
     * @param adminMemo 운영자가 삭제할 때 남긴 사유. 없으면 {@code null}
     */
    record AdminCourseDetail(AdminCourseRow course, List<CourseTag> tags, List<GeoPoint> route, long viewCount,
                             String adminMemo) {
    }
}
