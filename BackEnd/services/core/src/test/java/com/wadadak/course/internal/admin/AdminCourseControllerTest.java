package com.wadadak.course.internal.admin;

import com.wadadak.TestcontainersConfiguration;
import com.wadadak.event.course.CourseStatus;
import com.wadadak.event.course.CourseStatusChangedEvent;
import com.wadadak.event.course.CourseStatusReason;
import com.wadadak.member.MemberApi;
import com.wadadak.member.MemberProfile;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.AssertablePublishedEvents;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

/**
 * 운영자 코스 관리 API. 운영자 계정은 application-test.yml의 test-admin이다(로그인 막기는 AdminReviewControllerTest가 본다).
 * 다른 테스트가 넣은 코스도 같은 DB에 있어서, 목록은 이 테스트가 넣은 코스만 골라 보고 숫자 카드는 늘어난 만큼만 본다.
 */
@ApplicationModuleTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AdminCourseControllerTest {

    // course만 띄워서 member 모듈이 없다. 닉네임은 가짜로 돌려준다
    @MockitoBean
    MemberApi memberApi;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper jsonMapper;

    @Test
    void listsCoursesWithCreatorAndRegionAndFilters() throws Exception {
        UUID creator = UUID.randomUUID();
        given(memberApi.getProfiles(any())).willReturn(List.of(new MemberProfile(creator, "천안야간런", null, false)));
        UUID active = course(creator, "ACTIVE", "GPS");
        UUID hidden = course(creator, "HIDDEN", "CUSTOM");
        jdbc.update("""
                INSERT INTO course.course_stats (course_id, completion_count, rating_sum, review_count, created_at, updated_at)
                VALUES (?, 3, 9, 2, now(), now())""", active);

        JsonNode row = row(admin(mvc.get().uri("/api/v1/admin/courses?status=ACTIVE&type=GPS&size=100")), active);
        assertThat(row.get("creatorNickname").asString()).isEqualTo("천안야간런");
        assertThat(row.get("region").get("code").asString()).isEqualTo("1171000000");
        assertThat(row.get("completionCount").asInt()).isEqualTo(3);
        assertThat(row.get("reviewCount").asInt()).isEqualTo(2);
        assertThat(row.get("averageRating").asDouble()).isEqualTo(4.5);
        assertThat(row.get("deleteAt").isNull()).isTrue();
        // 걸러지는 코스: 상태 · 등록 방식이 다르다
        assertThat(row(admin(mvc.get().uri("/api/v1/admin/courses?status=ACTIVE&size=100")), hidden)).isNull();
        assertThat(row(admin(mvc.get().uri("/api/v1/admin/courses?type=CUSTOM&size=100")), active)).isNull();
        JsonNode deleting = row(admin(mvc.get().uri("/api/v1/admin/courses?status=HIDDEN&size=100")), hidden);
        assertThat(deleting.get("statusReason").asString()).isEqualTo("USER_DELETED");
        assertThat(deleting.get("deleteAt").isNull()).isFalse();
    }

    @Test
    void showsDetailWithRoute() throws Exception {
        UUID id = course(UUID.randomUUID(), "ACTIVE", "CUSTOM");
        // 증감 순서가 꼬여 -1이 된 통계는 0으로 보인다
        jdbc.update("""
                INSERT INTO course.course_stats (course_id, completion_count, rating_sum, review_count, view_count, created_at, updated_at)
                VALUES (?, -1, 0, -1, 4, now(), now())""", id);

        JsonNode detail = data(admin(mvc.get().uri("/api/v1/admin/courses/{id}", id)));

        assertThat(detail.get("course").get("courseId").asString()).isEqualTo(id.toString());
        assertThat(detail.get("course").get("creatorNickname").isNull()).isTrue(); // 닉네임을 못 받으면 비운다
        assertThat(detail.get("tags").valueStream().map(JsonNode::asString).toList()).containsExactly("FLAT", "SHADE");
        assertThat(detail.get("route").get(0).get("lat").asDouble()).isEqualTo(37.30);
        assertThat(detail.get("route")).hasSize(2);
        assertThat(detail.get("adminMemo").isNull()).isTrue();
        assertThat(detail.get("course").get("completionCount").asInt()).isZero();
        assertThat(detail.get("course").get("reviewCount").asInt()).isZero();
        assertThat(detail.get("course").get("averageRating").isNull()).isTrue();
        assertThat(detail.get("viewCount").asLong()).isEqualTo(4);
        assertError(admin(mvc.get().uri("/api/v1/admin/courses/{id}", UUID.randomUUID())), HttpStatus.NOT_FOUND, "COURSE-001");
    }

    @Test
    void adminDeleteHidesCourseLikeCreatorDelete(AssertablePublishedEvents events) throws Exception {
        UUID id = course(UUID.randomUUID(), "ACTIVE", "CUSTOM");
        long before = data(admin(mvc.get().uri("/api/v1/admin/courses/stats"))).get("adminDeleted").asLong();

        assertThat(delete(id, "{\"memo\":\"  욕설이 들어간 코스 이름  \"}")).hasStatusOk();

        Map<String, Object> row = jdbc.queryForMap("SELECT status, status_reason, hidden_at, admin_memo, version FROM course.courses WHERE id = ?", id);
        assertThat(row).containsEntry("status", "HIDDEN").containsEntry("status_reason", "ADMIN_DELETED")
                .containsEntry("admin_memo", "욕설이 들어간 코스 이름").containsEntry("version", 1L);
        assertThat(row.get("hidden_at")).isNotNull();
        // 등록자 삭제와 같은 이벤트라 랭킹 · 리뷰 · 러닝이 똑같이 처리한다
        assertThat(events).contains(CourseStatusChangedEvent.class)
                .matching(e -> e.courseId().equals(id) && e.status() == CourseStatus.HIDDEN
                        && e.reason() == CourseStatusReason.ADMIN_DELETED && e.version() == 1);
        JsonNode detail = data(admin(mvc.get().uri("/api/v1/admin/courses/{id}", id)));
        assertThat(detail.get("adminMemo").asString()).isEqualTo("욕설이 들어간 코스 이름");
        assertThat(data(admin(mvc.get().uri("/api/v1/admin/courses/stats"))).get("adminDeleted").asLong()).isEqualTo(before + 1);
    }

    @Test
    void adminDeleteWithoutMemoAndRejectsCoursesNotPublic() {
        UUID id = course(UUID.randomUUID(), "ACTIVE", "CUSTOM");
        UUID hidden = course(UUID.randomUUID(), "HIDDEN", "CUSTOM");

        assertThat(delete(id, "{\"memo\":\" \"}")).hasStatusOk();
        assertThat(jdbc.queryForObject("SELECT admin_memo FROM course.courses WHERE id = ?", String.class, id)).isNull();

        assertError(delete(id, "{}"), HttpStatus.CONFLICT, "COURSE-002");
        assertError(delete(hidden, "{}"), HttpStatus.CONFLICT, "COURSE-002");
        assertThat(jdbc.queryForObject("SELECT status_reason FROM course.courses WHERE id = ?", String.class, hidden))
                .isEqualTo("USER_DELETED");
        assertError(delete(UUID.randomUUID(), "{}"), HttpStatus.NOT_FOUND, "COURSE-001");
        assertError(delete(id, "{\"memo\":\"" + "가".repeat(201) + "\"}"), HttpStatus.BAD_REQUEST, "COMMON-001");
    }

    private MvcTestResult delete(UUID courseId, String body) {
        return admin(mvc.post().uri("/api/v1/admin/courses/{id}/delete", courseId).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private MvcTestResult admin(MockMvcTester.MockMvcRequestBuilder request) {
        return request.with(httpBasic("test-admin", "test-admin-password")).exchange();
    }

    private JsonNode data(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk();
        return jsonMapper.readTree(result.getResponse().getContentAsString()).get("data");
    }

    /** 목록 응답에서 이 코스 줄. 없으면 {@code null} */
    private JsonNode row(MvcTestResult result, UUID courseId) throws Exception {
        return data(result).get("content").valueStream()
                .filter(r -> r.get("courseId").asString().equals(courseId.toString())).findFirst().orElse(null);
    }

    private static void assertError(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result).hasStatus(status).bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    /** 지금 등록한 코스(목록 맨 앞에 오게). 숨긴 코스는 등록자가 방금 지웠다 */
    private UUID course(UUID creatorId, String status, String type) {
        UUID id = UUID.randomUUID();
        boolean active = status.equals("ACTIVE");
        jdbc.update("""
                        INSERT INTO course.courses (id, creator_id, course_type, name, name_key, difficulty, tags, route,
                                                    distance_meters, start_point, emd_code, sigungu_code, sido_code, status,
                                                    status_reason, hidden_at, expires_at, version, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'EASY', '{SHADE,FLAT}'::varchar[],
                                ST_GeomFromText('LINESTRING(127.30 37.30, 127.30 37.31)', 4326), 1112,
                                ST_GeogFromText('SRID=4326;POINT(127.30 37.30)'), '1171010100', '1171000000', '1100000000',
                                ?, ?, ?, now() + interval '30 days', 0, now(), now())""",
                id, creatorId, type, "운영자 코스 " + id, "운영자코스" + id, status,
                active ? null : "USER_DELETED", active ? null : Timestamp.from(Instant.now()));
        return id;
    }
}
