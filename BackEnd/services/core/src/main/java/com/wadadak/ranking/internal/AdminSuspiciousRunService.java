package com.wadadak.ranking.internal;

import com.wadadak.common.paging.NumberedPage;
import com.wadadak.course.CourseApi;
import com.wadadak.member.MemberApi;
import com.wadadak.member.MemberProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 운영자 이상 기록 목록. run이 등록 이벤트에 실어 보낸 의심 사유의 복사본({@code distance_run_records})을 읽는다.
 * 이름은 트랜잭션 밖에서 course · member 모듈에 묻는다(개발 정책 4.4).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class AdminSuspiciousRunService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    /** 목록 필터로 받는 사유. run의 RunSuspicion.Reason과 같은 이름이다. 응답은 저장된 문자열을 그대로 준다 */
    enum Reason { PACE_TOO_FAST, STRIDE_IMPLAUSIBLE, NO_CADENCE, MOCK_LOCATION }

    /**
     * @param distanceMeters       러닝 전체 거리(m)
     * @param courseElapsedSeconds 코스 총 소요(초). 랭킹에 쓰는 값. 코스를 완주한 기록이 아니면 {@code null}
     */
    record SuspiciousRun(UUID runRecordId, UUID memberId, String nickname, UUID courseId, String courseName,
                         double distanceMeters, Integer courseElapsedSeconds, Integer courseDistanceMeters,
                         Instant registeredAt, List<String> reasons) {

        SuspiciousRun with(Map<UUID, String> courseNames, Map<UUID, MemberProfile> profiles) {
            MemberProfile profile = profiles.get(memberId);
            return new SuspiciousRun(runRecordId, memberId, profile == null ? null : profile.nickname(), courseId,
                    courseId == null ? null : courseNames.get(courseId), distanceMeters, courseElapsedSeconds,
                    courseDistanceMeters, registeredAt, reasons);
        }
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    // ranking만 띄우는 모듈 테스트에는 두 모듈이 없다. 없으면 이름만 비운다
    private final ObjectProvider<CourseApi> courseApi;
    private final ObjectProvider<MemberApi> memberApi;

    NumberedPage<SuspiciousRun> list(Reason reason, Integer days, int page, int size) {
        String sql = """
                SELECT d.run_record_id, d.member_id, d.distance_meters, d.registered_at, d.suspicion_reasons,
                       e.course_id, e.course_elapsed_seconds, e.course_distance_meters, count(*) OVER () AS total
                FROM ranking.distance_run_records d
                LEFT JOIN ranking.course_ranking_entries e ON e.run_record_id = d.run_record_id AND NOT e.deleted
                WHERE cardinality(d.suspicion_reasons) > 0 AND NOT d.deleted"""
                + (reason == null ? "" : " AND :reason = ANY (d.suspicion_reasons)")
                + (days == null ? "" : " AND d.registered_at >= :since")
                + " ORDER BY d.registered_at DESC, d.run_record_id DESC LIMIT :limit OFFSET :offset";
        JdbcClient.StatementSpec query = jdbc.sql(sql).param("limit", size).param("offset", (long) page * size);
        if (reason != null) {
            query = query.param("reason", reason.name());
        }
        if (days != null) {
            Instant since = LocalDate.now(clock.withZone(KST)).minusDays(days - 1L).atStartOfDay(KST).toInstant();
            query = query.param("since", OffsetDateTime.ofInstant(since, ZoneOffset.UTC));
        }
        long[] total = {0};
        List<SuspiciousRun> rows = query.query((rs, rowNum) -> {
            total[0] = rs.getLong("total");
            return new SuspiciousRun(rs.getObject("run_record_id", UUID.class), rs.getObject("member_id", UUID.class), null,
                    rs.getObject("course_id", UUID.class), null, rs.getDouble("distance_meters"),
                    rs.getObject("course_elapsed_seconds", Integer.class), rs.getObject("course_distance_meters", Integer.class),
                    rs.getObject("registered_at", OffsetDateTime.class).toInstant(),
                    List.of((String[]) rs.getArray("suspicion_reasons").getArray()));
        }).list();

        Map<UUID, String> courseNames = courseNames(rows.stream().map(SuspiciousRun::courseId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        MemberApi members = memberApi.getIfAvailable();
        Map<UUID, MemberProfile> profiles = members == null ? Map.of()
                : MemberProfiles.find(members, rows.stream().map(SuspiciousRun::memberId).collect(Collectors.toSet()));
        return new NumberedPage<>(rows.stream().map(row -> row.with(courseNames, profiles)).toList(), total[0]);
    }

    /** 표시용이라 못 받아도 표는 보인다. 코스 이름만 비운다(개발 정책 4.4). */
    private Map<UUID, String> courseNames(Set<UUID> courseIds) {
        CourseApi courses = courseApi.getIfAvailable();
        if (courses == null || courseIds.isEmpty()) {
            return Map.of();
        }
        try {
            return courses.getNames(courseIds);
        } catch (RuntimeException e) {
            log.warn("코스 이름 조회 실패. 이름 없이 이상 기록 목록을 돌려준다", e);
            return Map.of();
        }
    }
}
