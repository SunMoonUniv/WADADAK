package com.wadadak.course.internal.planner;

import com.wadadak.TestcontainersConfiguration;
import com.wadadak.common.geo.GeoPoint;
import com.wadadak.course.internal.planner.CandidateSelector.Fate;
import com.wadadak.course.internal.planner.CandidateSelector.PathLog;
import com.wadadak.course.internal.planner.JevClient.Answer;
import com.wadadak.course.internal.planner.JevClient.JevAnswers;
import com.wadadak.course.internal.planner.PlanForm.Pref;
import com.wadadak.course.internal.planner.PlanForm.Shape;
import com.wadadak.course.internal.planner.PlanForm.Start;
import com.wadadak.course.internal.planner.PlanForm.StartKind;
import com.wadadak.course.internal.planner.PlanResult.PlanCandidate;
import com.wadadak.member.MemberApi;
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

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;

/**
 * 운영자 코스 생성 로그 API. 로그는 {@link PlannerLogRepository}로 넣는다(실제 저장 길과 같다).
 * 다른 테스트가 넣은 로그도 같은 DB에 있어서, 목록은 이 테스트가 넣은 문장만 골라 보고 숫자 카드는 늘어난 만큼만 본다.
 */
@ApplicationModuleTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AdminPlannerLogControllerTest {

    private static final GeoPoint HERE = new GeoPoint(36.7983, 127.0746);

    // course만 띄워서 member 모듈이 없다. 코스 상세가 등록자 닉네임에 MemberApi를 쓰므로 가짜로 채운다
    @MockitoBean
    MemberApi memberApi;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    PlannerLogRepository logs;

    @Test
    void onlyAdminAccountCanCall() {
        assertThat(mvc.get().uri("/api/v1/admin/planner-logs").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/api/v1/admin/planner-logs/export").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(admin("/api/v1/admin/planner-logs")).hasStatusOk();
    }

    @Test
    void listShowsLastPlanAndWhetherFormWasEdited() throws Exception {
        String edited = unique("5km 한 바퀴");
        String kept = unique("평지 밝은 길 4km");
        String parsedOnly = unique("오늘 점심 뭐 먹지");
        // 거리를 고쳐 보냈다
        UUID a = UUID.randomUUID();
        logs.saveParse(a, edited, jev(), loop(5_000, EnumSet.noneOf(Pref.class)), 300);
        logs.savePlan(a, request(loop(6_000, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L);
        // 원하는 길 순서만 다르면 고친 것이 아니다
        UUID b = UUID.randomUUID();
        logs.saveParse(b, kept, null, loop(4_000, EnumSet.of(Pref.FLAT, Pref.LIT)), 20);
        logs.savePlan(b, request(loop(4_000, new LinkedHashSet<>(List.of(Pref.LIT, Pref.FLAT)))),
                PlanResult.noCandidates(true, null), 10, 1_000L, 5L);
        // 채우기만 했다
        logs.saveParse(UUID.randomUUID(), parsedOnly, jev(), PlanForm.offTopic(), 200);

        JsonNode all = data(admin("/api/v1/admin/planner-logs?days=1&size=100")).get("content");
        JsonNode editedRow = find(all, edited);
        assertThat(editedRow.get("jevUsed").asBoolean()).isTrue();
        assertThat(editedRow.get("user").asString()).hasSize(8);
        assertThat(editedRow.get("form").get("distanceM").asInt()).isEqualTo(5_000);
        assertThat(editedRow.get("plan").get("edited").asBoolean()).isTrue();
        assertThat(editedRow.get("plan").get("candidateCount").asInt()).isOne();
        assertThat(editedRow.get("plan").get("totalMs").asLong()).isEqualTo(3_060);
        assertThat(find(all, kept).get("plan").get("edited").asBoolean()).isFalse();
        assertThat(find(all, kept).get("plan").get("reason").asString()).isEqualTo("NO_CANDIDATES");
        assertThat(find(all, parsedOnly).get("plan").isNull()).isTrue();

        JsonNode found = data(admin("/api/v1/admin/planner-logs?result=FOUND&size=100")).get("content");
        assertThat(find(found, edited)).isNotNull();
        assertThat(find(found, kept)).isNull();
        JsonNode notPlanned = data(admin("/api/v1/admin/planner-logs?result=NOT_PLANNED&size=100")).get("content");
        assertThat(find(notPlanned, parsedOnly)).isNotNull();
        assertThat(find(notPlanned, edited)).isNull();
        JsonNode rulesOnly = data(admin("/api/v1/admin/planner-logs?jev=false&size=100")).get("content");
        assertThat(find(rulesOnly, kept)).isNotNull();
        assertThat(find(rulesOnly, edited)).isNull();
    }

    @Test
    void detailShowsJevAnswersAndEveryPlan() throws Exception {
        String sentence = unique("선문대에서 5km");
        UUID member = UUID.randomUUID();
        logs.saveParse(member, sentence, jev(), loop(5_000, EnumSet.noneOf(Pref.class)), 300);
        logs.savePlan(member, request(loop(5_000, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L);
        logs.savePlan(member, request(loop(7_000, EnumSet.noneOf(Pref.class))), found(), 10, 2_000L, 40L);
        UUID id = jdbcTemplate.queryForObject("SELECT id FROM course.planner_parse_logs WHERE sentence = ?", UUID.class, sentence);

        JsonNode detail = data(admin("/api/v1/admin/planner-logs/" + id));

        assertThat(detail.get("sentence").asString()).isEqualTo(sentence);
        assertThat(detail.get("jevAnswers").get("answers").get("shape").get("choice").asString()).isEqualTo("loop");
        assertThat(detail.get("plans")).hasSize(2);
        assertThat(detail.get("plans").get(0).get("edited").asBoolean()).isFalse();
        assertThat(detail.get("plans").get(1).get("edited").asBoolean()).isTrue();
        // 상세는 경로 점까지 준다
        assertThat(detail.get("plans").get(0).get("candidates").get(0).get("anchorPoints")).hasSize(2);
        assertThat(admin("/api/v1/admin/planner-logs/" + UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND)
                .bodyJson().extractingPath("$.code").isEqualTo("COMMON-004");
    }

    @Test
    void statsCountAndRates() throws Exception {
        JsonNode before = data(admin("/api/v1/admin/planner-logs/stats?days=1"));
        UUID member = UUID.randomUUID();
        logs.saveParse(member, unique("3km 한 바퀴"), jev(), loop(3_000, EnumSet.noneOf(Pref.class)), 300);
        logs.savePlan(member, request(loop(3_000, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L);

        JsonNode after = data(admin("/api/v1/admin/planner-logs/stats?days=1"));

        assertThat(after.get("parses").asLong() - before.get("parses").asLong()).isOne();
        assertThat(after.get("plans").asLong() - before.get("plans").asLong()).isOne();
        assertThat(after.get("jevRate").asDouble()).isBetween(0.0, 1.0);
        assertThat(after.get("editedRate").asDouble()).isBetween(0.0, 1.0);
        assertThat(after.get("planMs").asDouble()).isPositive();
    }

    @Test
    void csvSpreadsFormJevAndCandidatesIntoReadableColumns() throws Exception {
        String sentence = unique("한강, \"평지\" 5km");
        UUID member = UUID.randomUUID();
        logs.saveParse(member, sentence, jev(), loop(5_000, EnumSet.noneOf(Pref.class)), 300);
        logs.savePlan(member, request(loop(6_000, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L);
        // 문장 없이 직접 조건으로 찾은 요청도 들어간다
        logs.savePlan(UUID.randomUUID(), request(loop(8_123, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L);

        MvcTestResult result = admin("/api/v1/admin/planner-logs/export?days=1");

        assertThat(result).hasStatusOk();
        assertThat(result.getResponse().getHeader("Content-Disposition")).startsWith("attachment").contains("planner-logs-");
        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿찾기 ID,문장 시각,사용자,문장,Jev,Jev 코스 관련(%),");
        String line = csv.lines().filter(l -> l.contains(sentence.replace("\"", "\"\""))).findFirst().orElseThrow();
        // 쉼표 · 따옴표가 든 문장은 따옴표로 감싼다
        assertThat(line).contains("\"" + sentence.replace("\"", "\"\"") + "\"")
                // Jev: 사용 · 코스 관련 98% · 모양 한 바퀴 93%
                .contains(",사용,98,한 바퀴,93,")
                // 채운 폼과 보낸 폼은 칸별로, 바뀐 칸은 말로
                .contains(",현재 위치,한 바퀴,5,,,,,300,")
                // 추천이 없어 받아들인 추천은 빈칸. 경로 기록이 없는 로그라 만든 경로 수 · 조건 통과 수 · 결과별 개수 6칸은 빈칸
                .contains(",예,거리(km): 5 → 6,,6,후보 있음,1,아니오,,,,,,,,,,10,3000,50,3060,")
                // 후보1: 5.1km · 큰길 10% · 되돌아옴 0% · 오르막 없음 · 편의점 3 · 화장실 0
                .contains(",5.1,10,0,,3,0,");
        assertThat(csv).contains(",8.123,").doesNotContain("anchorPoints").doesNotContain("{");
    }

    @Test
    void keepsEveryGeneratedPathNotOnlyTheThreeSent() throws Exception {
        String sentence = unique("5km 한 바퀴 경로 전부");
        UUID member = UUID.randomUUID();
        logs.saveParse(member, sentence, null, loop(5_000, EnumSet.noneOf(Pref.class)), 30);
        List<PathLog> paths = List.of(
                new PathLog(1, Fate.OUT_OF_RANGE, null, 6_400, 0.01, 0.2, null, null, null, null, null, null, null, List.of(HERE, HERE)),
                new PathLog(2, Fate.PICKED, 1, 5_100, 0, 0.1, -1.5, 3, 0, 20, null, null, null, List.of(HERE, HERE)),
                new PathLog(3, Fate.SIMILAR_TO_PICKED, null, 5_050, 0.02, 0.3, -2.25, null, null, null, null, null, null, List.of(HERE)));
        logs.savePlan(member, request(loop(5_000, EnumSet.noneOf(Pref.class))), found(), 10, 3_000L, 50L, paths);
        UUID id = jdbcTemplate.queryForObject("SELECT id FROM course.planner_parse_logs WHERE sentence = ?", UUID.class, sentence);

        JsonNode plan = data(admin("/api/v1/admin/planner-logs/" + id)).get("plans").get(0);
        assertThat(plan.get("generatedCount").asInt()).isEqualTo(3);
        assertThat(plan.get("passedCount").asInt()).isEqualTo(2);
        assertThat(plan.get("paths")).hasSize(3);
        assertThat(plan.get("paths").get(2).get("fate").asString()).isEqualTo("SIMILAR_TO_PICKED");

        // 메인 CSV에는 수와 결과별 개수(뽑힘 1 · 거리 벗어남 1 · 되돌아옴 0 · 기존 겹침 0 · 뽑힌 후보 겹침 1 · 순위 밖 0)
        String main = new String(admin("/api/v1/admin/planner-logs/export?days=1").getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
        assertThat(main).contains("만든 경로 수,조건 통과 수,뽑힘(개),거리 벗어남(개),되돌아옴 많음(개),기존 코스와 겹침(개),뽑힌 후보와 겹침(개),점수 순위 밖(개),");
        String mainLine = main.lines().filter(l -> l.contains(sentence)).findFirst().orElseThrow();
        assertThat(mainLine).contains(",후보 있음,1,아니오,,3,2,1,1,0,0,1,0,");
        // 경로 CSV에는 경로 하나에 한 줄. 찾기 ID 칸으로 메인 CSV와 잇는다
        UUID planId = jdbcTemplate.queryForObject("SELECT id FROM course.planner_plan_logs WHERE parse_log_id = ?", UUID.class, id);
        String searchId = AdminPlannerLogQueries.searchId(planId);
        assertThat(searchId).matches("S[0-9a-f]{8}");
        assertThat(mainLine).startsWith(searchId + ",");
        MvcTestResult result = admin("/api/v1/admin/planner-logs/export/paths?days=1");
        assertThat(result.getResponse().getHeader("Content-Disposition")).contains("planner-paths-");
        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿찾기 ID,코스 찾기 시각,사용자,문장,모양,목표 거리(km),원하는 길,경로 번호,결과,뽑힌 순위,점수,");
        List<String> lines = csv.lines().filter(l -> l.contains(sentence)).toList();
        assertThat(lines).hasSize(3).allSatisfy(l -> assertThat(l).startsWith(searchId + ","));
        assertThat(lines.get(0)).contains(",한 바퀴,5,,1,거리 벗어남,,,6.4,");
        assertThat(lines.get(1)).contains(",2,뽑힘,1,-1.5,5.1,10,0,20,3,0,");
        assertThat(lines.get(2)).contains(",3,뽑힌 후보와 겹침,,-2.25,").endsWith(",1");

        // 코스 찾기 하나만 받으면 반복되는 찾기 칸 없이 경로 칸만, 파일 이름에 찾기 ID
        MvcTestResult one = admin("/api/v1/admin/planner-logs/export/paths?planId=" + planId);
        assertThat(one.getResponse().getHeader("Content-Disposition")).contains("planner-paths-" + searchId + ".csv");
        List<String> oneLines = new String(one.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8).lines().toList();
        assertThat(oneLines.getFirst()).isEqualTo("﻿경로 번호,결과,뽑힌 순위,점수,거리(km),큰길(%),되돌아옴(%),오르막(m),편의점,화장실,인도(%),강변(%),밝은 길(%),경로 점 수");
        assertThat(oneLines).hasSize(4);
        assertThat(oneLines.get(1)).startsWith("1,거리 벗어남,,,6.4,");
        // 1위 후보로 등록하면 메인 CSV는 "예,1", 경로 CSV는 "뽑힘(등록)", 목록 필터 · 상세 · 등록률에도 들어간다
        logs.markRegistered(planId, UUID.randomUUID(), 1);
        String mainAfter = new String(admin("/api/v1/admin/planner-logs/export?days=1").getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
        assertThat(mainAfter.lines().filter(l -> l.contains(sentence)).findFirst().orElseThrow()).contains(",후보 있음,1,예,1,3,2,");
        String oneAfter = new String(admin("/api/v1/admin/planner-logs/export/paths?planId=" + planId).getResponse()
                .getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(oneAfter.lines()).anySatisfy(l -> assertThat(l).startsWith("2,뽑힘(등록),1,"));
        JsonNode registered = data(admin("/api/v1/admin/planner-logs?result=REGISTERED&size=100")).get("content");
        assertThat(find(registered, sentence).get("registeredRank").asInt()).isOne();
        assertThat(data(admin("/api/v1/admin/planner-logs/" + id)).get("plans").get(0).get("registeredRank").asInt()).isOne();
        assertThat(data(admin("/api/v1/admin/planner-logs/stats?days=1")).get("registeredRate").asDouble()).isPositive();
    }

    /** 추천은 폼 수정으로 세지 않고, 받아들인 추천을 따로 적는다 */
    @Test
    void suggestionsAreNotEditsAndAcceptanceIsCounted() throws Exception {
        String untouched = unique("5km 추천 그대로");
        UUID first = UUID.randomUUID();
        logs.saveParse(first, untouched, jev(), suggesting(Set.of()), 30);
        logs.savePlan(first, request(loop(5_000, Set.of())), found(), 10, 3_000L, 50L);
        String accepted = unique("5km 추천 받아들임");
        UUID second = UUID.randomUUID();
        logs.saveParse(second, accepted, jev(), suggesting(Set.of()), 30);
        logs.savePlan(second, request(loop(5_000, Set.of(Pref.NO_RETRACE))), found(), 10, 3_000L, 50L);

        JsonNode rows = data(admin("/api/v1/admin/planner-logs?size=100")).get("content");
        assertThat(find(rows, untouched).get("plan").get("edited").asBoolean()).isFalse();
        String csv = new String(admin("/api/v1/admin/planner-logs/export?days=1").getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
        // 채운 폼 추천(이름순) · 받아들인 추천
        assertThat(csv.lines().filter(l -> l.contains(untouched)).findFirst().orElseThrow())
                .contains(",같은 길 반복 없이 · 편의점 들르기,30,").contains(",아니오,,없음,");
        assertThat(csv.lines().filter(l -> l.contains(accepted)).findFirst().orElseThrow())
                .contains(",예,원하는 길: 없음 → 같은 길 반복 없이,같은 길 반복 없이,");
    }

    private MvcTestResult admin(String uri) {
        return mvc.get().uri(uri).with(httpBasic("test-admin", "test-admin-password")).exchange();
    }

    private JsonNode data(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk();
        return jsonMapper.readTree(result.getResponse().getContentAsString()).get("data");
    }

    /** 목록에서 이 문장 줄. 없으면 {@code null} */
    private static JsonNode find(JsonNode rows, String sentence) {
        return rows.valueStream().filter(r -> r.get("sentence").asString().equals(sentence)).findFirst().orElse(null);
    }

    /** 같은 DB를 쓰는 다른 테스트와 겹치지 않는 문장 */
    private static String unique(String sentence) {
        return sentence + " #" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static PlanForm loop(int meters, Set<Pref> prefer) {
        return new PlanForm(new Start(StartKind.CURRENT, null), Shape.LOOP, null, null, meters, null, prefer, null, null, null);
    }

    /** 같은 길 반복 없이 · 편의점 들르기를 추천한 5km 한 바퀴 채우기 */
    private static PlanForm suggesting(Set<Pref> prefer) {
        return new PlanForm(new Start(StartKind.CURRENT, null), Shape.LOOP, null, null, 5_000, null, prefer,
                Set.of(Pref.STORE_ON_ROUTE, Pref.NO_RETRACE), null, null);
    }

    private static PlanRequest request(PlanForm form) {
        return new PlanRequest(form, HERE, null);
    }

    private static PlanResult found() {
        return PlanResult.found(List.of(new PlanCandidate(List.of(HERE, HERE), 5_100, 0, 0.1, 3, 0, null, null, null, null)),
                null, Set.of());
    }

    private static JevAnswers jev() {
        return new JevAnswers(Map.of("shape", new Answer(null, "loop", Map.of("loop", 0.93)), "on_topic", new Answer(0.98, null, null)));
    }
}
