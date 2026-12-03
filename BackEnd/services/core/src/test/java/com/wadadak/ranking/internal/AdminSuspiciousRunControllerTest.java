package com.wadadak.ranking.internal;

import com.wadadak.TestcontainersConfiguration;
import com.wadadak.course.CourseApi;
import com.wadadak.member.MemberApi;
import com.wadadak.member.MemberProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

/** 운영자 이상 기록 목록. 다른 테스트의 기록도 같은 DB에 있어 이 테스트가 넣은 회원의 줄만 본다. */
@ApplicationModuleTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AdminSuspiciousRunControllerTest {

    private static final String URL = "/api/v1/admin/suspicious-runs";

    @Autowired
    MockMvcTester mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JsonMapper json;
    @MockitoBean
    MemberApi memberApi;
    @MockitoBean
    CourseApi courseApi;

    private UUID member;
    private UUID course;

    @BeforeEach
    void setUp() {
        member = UUID.randomUUID();
        course = UUID.randomUUID();
        given(memberApi.getProfiles(any())).willReturn(List.of(new MemberProfile(member, "천안야간런", null, false)));
        given(courseApi.getNames(any())).willReturn(Map.of(course, "천안천 산책로"));
    }

    @Test
    void onlyAdminAccountCanCall() {
        assertThat(mvc.get().uri(URL).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri(URL).header("Authorization", "Bearer member-token").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(admin("")).hasStatusOk();
    }

    @Test
    void listsOnlyFlaggedLiveRecordsNewestFirst() throws Exception {
        Instant now = Instant.now();
        UUID courseRun = record(now.minusSeconds(60), false, "PACE_TOO_FAST,STRIDE_IMPLAUSIBLE");
        jdbc.update("""
                INSERT INTO ranking.course_ranking_entries (run_record_id, course_id, member_id, course_elapsed_seconds,
                    course_distance_meters, completed_at, registered_at, created_at, updated_at)
                VALUES (?, ?, ?, 600, 5000, now(), now(), now(), now())""", courseRun, course, member);
        UUID freeRun = record(now, false, "NO_CADENCE");
        record(now, false, "");                // 의심 사유 없음
        record(now, true, "PACE_TOO_FAST");    // 삭제된 기록

        List<JsonNode> rows = mine("?size=100");

        assertThat(rows).extracting(r -> r.get("runRecordId").asString())
                .containsExactly(freeRun.toString(), courseRun.toString());
        assertThat(rows.get(0).get("courseId").isNull()).isTrue();
        assertThat(rows.get(0).get("courseElapsedSeconds").isNull()).isTrue();
        JsonNode row = rows.get(1);
        assertThat(row.get("nickname").asString()).isEqualTo("천안야간런");
        assertThat(row.get("courseName").asString()).isEqualTo("천안천 산책로");
        assertThat(row.get("courseElapsedSeconds").asInt()).isEqualTo(600);
        assertThat(row.get("courseDistanceMeters").asInt()).isEqualTo(5000);
        assertThat(row.get("reasons").valueStream().map(JsonNode::asString)).containsExactly("PACE_TOO_FAST", "STRIDE_IMPLAUSIBLE");
    }

    @Test
    void filtersByReasonAndDaysAndPages() throws Exception {
        Instant now = Instant.now();
        UUID stride = record(now, false, "STRIDE_IMPLAUSIBLE");
        UUID old = record(now.minus(Duration.ofDays(10)), false, "NO_CADENCE");

        assertThat(mine("?reason=STRIDE_IMPLAUSIBLE&size=100")).extracting(r -> r.get("runRecordId").asString())
                .containsExactly(stride.toString());
        assertThat(mine("?days=7&size=100")).extracting(r -> r.get("runRecordId").asString()).containsExactly(stride.toString());
        assertThat(mine("?size=100")).extracting(r -> r.get("runRecordId").asString()).contains(old.toString());
        JsonNode first = data(admin("?size=1"));
        assertThat(first.get("content").size()).isOne();
        assertThat(first.get("totalCount").asLong()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void namesAreEmptyWhenOtherModulesFail() throws Exception {
        record(Instant.now(), false, "NO_CADENCE");
        given(memberApi.getProfiles(any())).willThrow(new IllegalStateException("down"));
        given(courseApi.getNames(any())).willThrow(new IllegalStateException("down"));

        assertThat(mine("?size=100")).singleElement().satisfies(r -> assertThat(r.get("nickname").isNull()).isTrue());
    }

    @Test
    void rejectsInvalidRequest() {
        for (String query : List.of("?reason=SPAM", "?days=0", "?page=-1", "?size=101")) {
            assertThat(admin(query)).hasStatus(HttpStatus.BAD_REQUEST).bodyJson().extractingPath("$.code").isEqualTo("COMMON-001");
        }
    }

    private UUID record(Instant registeredAt, boolean deleted, String reasons) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ranking.distance_run_records (run_record_id, member_id, distance_meters, registered_at, deleted, suspicion_reasons)
                VALUES (?, ?, 5100, ?, ?, string_to_array(?, ',')::varchar(30)[])""",
                id, member, Timestamp.from(registeredAt), deleted, reasons);
        return id;
    }

    private MvcTestResult admin(String query) {
        return mvc.get().uri(URL + query).with(httpBasic("test-admin", "test-admin-password")).exchange();
    }

    private JsonNode data(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsString()).get("data");
    }

    private List<JsonNode> mine(String query) throws Exception {
        return data(admin(query)).get("content").valueStream()
                .filter(r -> r.get("memberId").asString().equals(member.toString())).toList();
    }
}
