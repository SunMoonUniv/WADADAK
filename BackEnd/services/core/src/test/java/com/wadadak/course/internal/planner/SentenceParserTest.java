package com.wadadak.course.internal.planner;

import com.wadadak.course.internal.planner.JevClient.Answer;
import com.wadadak.course.internal.planner.JevClient.JevAnswers;
import com.wadadak.course.internal.planner.PlanForm.PlaceSuggest;
import com.wadadak.course.internal.planner.PlanForm.Pref;
import com.wadadak.course.internal.planner.PlanForm.Shape;
import com.wadadak.course.internal.planner.PlanForm.Start;
import com.wadadak.course.internal.planner.PlanForm.StartKind;
import com.wadadak.course.internal.planner.SentenceRulesTest.Sentence;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 규칙 + Jev 합치기. Jev는 부르지 않고 시험 때 받은 응답({@code planner/jev-answers.json}, {@code jev-1.14.0},
 * {@code form_eval_jev_en_raw.json})을 쓴다. 채점은 {@code form_hybrid.py}와 같다.
 */
class SentenceParserTest {

    private static final Map<Integer, JevAnswers> RECORDED = SentenceRulesTest.read("planner/jev-answers.json",
                    new TypeReference<List<Recorded>>() {
                    }).stream()
            .collect(Collectors.toMap(Recorded::id, r -> new JevAnswers(r.answers())));

    private record Recorded(int id, Map<String, Answer> answers) {
    }

    private static Optional<JevAnswers> jev(Sentence s) {
        return Optional.of(RECORDED.get(s.id()));
    }

    /** 출발 · 모양 · 선호 모두 맞음. 시험 보고 0.87(58/67) */
    @Test
    void mostFormsAreRightWithJev() {
        List<Sentence> requests = SentenceRulesTest.courseRequests();
        long allOk = requests.stream().filter(s -> {
            PlanForm f = SentenceParser.form(s.text(), jev(s));
            return f.start().kind() == s.start() && f.shape() == s.shape() && f.prefer().equals(s.prefer());
        }).count();

        assertThat(allOk).as("%d/%d", allOk, requests.size()).isGreaterThanOrEqualTo(58);
    }

    /** 추천(Jev 0.8~0.9): 시험 문장에서 10개 중 4개가 정답. 켠 선호와 겹치지 않고 반영하는 선호만 */
    @Test
    void suggestsFewPrefsOftenRight() {
        int suggested = 0;
        int right = 0;
        for (Sentence s : SentenceRulesTest.courseRequests()) {
            PlanForm f = SentenceParser.form(s.text(), jev(s));
            assertThat(f.suggest()).as(s.id() + " " + s.text()).noneMatch(f.prefer()::contains);
            assertThat(Pref.SUPPORTED).containsAll(f.suggest());
            suggested += f.suggest().size();
            right += (int) f.suggest().stream().filter(s.prefer()::contains).count();
        }

        assertThat(suggested).isLessThanOrEqualTo(10);
        assertThat(right).isGreaterThanOrEqualTo(4);
    }

    /** 켠 선호의 반대는 추천하지 않는다. 평지 · 오르막이 둘 다 추천 구간이면 높은 쪽만. Jev가 없으면 추천도 없다 */
    @Test
    void suggestionsNeverContradict() {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        answers.put("pref_flat", new Answer(0.82, null, null));
        answers.put("pref_hilly", new Answer(0.86, null, null));
        answers.put("pref_store_on_route", new Answer(0.85, null, null));

        assertThat(SentenceParser.form("5km 코스", Optional.of(new JevAnswers(answers))).suggest())
                .containsExactlyInAnyOrder(Pref.HILLY, Pref.STORE_ON_ROUTE);
        assertThat(SentenceParser.form("평지로 5km", Optional.of(new JevAnswers(answers))).suggest())
                .containsExactly(Pref.STORE_ON_ROUTE);
        assertThat(SentenceParser.form("5km 코스", Optional.empty()).suggest()).isEmpty();
    }

    /** 무관 요청 구분. 시험 보고 0.99(74/75) */
    @Test
    void tellsOffTopicSentences() {
        long right = SentenceRulesTest.SENTENCES.stream()
                .filter(s -> SentenceParser.onTopic(s.text(), jev(s)) == s.on()).count();

        assertThat(right).isGreaterThanOrEqualTo(74);
    }

    /**
     * 틀린 값을 채운 칸: 무관 판정이 틀림, 출발 · 모양이 틀림, 없는 선호를 붙임, 거리 · 시간이 틀림.
     * 못 읽어 비워 둔 칸(선호 누락 등)은 사용자가 채우므로 세지 않는다.
     */
    @Test
    void fillsFewWrongValues() {
        List<String> wrong = new ArrayList<>();
        for (Sentence s : SentenceRulesTest.SENTENCES) {
            PlanForm f = SentenceParser.fill(s.text(), jev(s));
            if ((f.message() == null) != s.on()) {
                wrong.add(s.id() + " 무관 판정");
                continue;
            }
            if (!s.on()) {
                continue;
            }
            if (f.start().kind() != s.start()) {
                wrong.add(s.id() + " 출발");
            }
            if (f.shape() != s.shape()) {
                wrong.add(s.id() + " 모양 " + f.shape());
            }
            f.prefer().stream().filter(p -> !s.prefer().contains(p)).forEach(p -> wrong.add(s.id() + " 선호 " + p));
            if (f.distanceM() != null && !f.distanceM().equals(s.distanceM())) {
                wrong.add(s.id() + " 거리");
            }
            if (f.durationMin() != null && !f.durationMin().equals(s.durationMin())) {
                wrong.add(s.id() + " 시간");
            }
        }

        assertThat(wrong).as(wrong.toString()).hasSizeLessThanOrEqualTo(4);
    }

    @Test
    void figmaExampleWithoutJev() {
        PlanForm form = SentenceParser.fill("선문대에서 큰길 피해서 한 바퀴", Optional.empty());

        assertThat(form).isEqualTo(new PlanForm(new Start(StartKind.PLACE, "선문대"), Shape.LOOP, null, null, null, null,
                Set.of(Pref.AVOID_ARTERIAL), Set.of(), null, null));
    }

    @Test
    void placeNamesGoToTheirShape() {
        PlanForm oneWay = SentenceParser.fill("아산역에서 선문대까지 뛰어갈래", Optional.empty());
        assertThat(oneWay.shape()).isEqualTo(Shape.POINT_TO_POINT);
        assertThat(oneWay.endQuery()).isEqualTo("선문대");

        PlanForm via = SentenceParser.fill("광화문에서 출발해서 남산 찍고 돌아오는 코스", Optional.empty());
        assertThat(via.shape()).isEqualTo(Shape.VIA);
        assertThat(via.viaQuery()).isEqualTo("남산");
        assertThat(via.endQuery()).isNull();
    }

    @Test
    void offTopicWithoutJevUsesKeywords() {
        PlanForm form = SentenceParser.fill("주식 추천 좀 해줘", Optional.empty());

        assertThat(form.message()).isEqualTo(PlanForm.OFF_TOPIC);
        assertThat(form.start()).isNull();
        assertThat(form.shape()).isNull();
    }

    /** 규칙이 "오르막 아닌"을 평지로 읽으면 Jev가 오르막이라 해도 붙이지 않는다 */
    @Test
    void jevCannotAddHillyWhenRulesReadFlat() {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        answers.put("pref_hilly", new Answer(0.97, null, null));

        PlanForm form = SentenceParser.form("오르막아닌 5km 코스", Optional.of(new JevAnswers(answers)));

        assertThat(form.prefer()).contains(Pref.FLAT).doesNotContain(Pref.HILLY);
    }

    /** 규칙이 읽은 선호도 Jev가 아니라고 하면(0.2 미만) 뺀다. 묻지 않은 밝은 길은 빼지 않는다 */
    @Test
    void jevVetoesRulePrefs() {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        answers.put("pref_store_on_route", new Answer(0.05, null, null));
        answers.put("pref_toilet_on_route", new Answer(0.25, null, null));

        PlanForm form = SentenceParser.form("편의점은 패스, 화장실 있고 가로등 있는 5km", Optional.of(new JevAnswers(answers)));

        assertThat(form.prefer()).contains(Pref.TOILET_ON_ROUTE, Pref.LIT).doesNotContain(Pref.STORE_ON_ROUTE);
    }

    /** 규칙이 못 읽은 출발은 Jev가 후보 중 고른 것으로: 0.8 이상이면 채우고, 0.4~0.8이면 추천만 한다 */
    @Test
    void unreadStartIsFilledOrSuggestedFromJevPick() {
        String text = "일산 정발산 근처로 4km";
        assertThat(SentenceRulesTest.read("planner/sentences.json", new TypeReference<List<Sentence>>() {
        })).noneMatch(s -> s.text().equals(text));
        assertThat(SentenceRules.spans(text).start()).isNull();
        assertThat(SentenceRules.placeCandidates(text)).containsExactly("일산", "정발산");

        PlanForm sure = SentenceParser.form(text, Optional.of(withPlace("start_place", "c1", 0.85)));
        assertThat(sure.start()).isEqualTo(new Start(StartKind.PLACE, "정발산"));
        assertThat(sure.placeSuggest()).isNull();

        PlanForm unsure = SentenceParser.form(text, Optional.of(withPlace("start_place", "c1", 0.6)));
        assertThat(unsure.start().query()).isNull();
        assertThat(unsure.placeSuggest()).isEqualTo(new PlaceSuggest("정발산", null, null));

        // Jev가 없으면 규칙만: 못 읽었으면 비운다
        assertThat(SentenceParser.form(text, Optional.empty()).placeSuggest()).isNull();
    }

    /** 경유로 읽은 이름은 출발로 채우지 않는다. 도착은 편도일 때만 고른다 */
    @Test
    void placePicksRespectOtherFieldsAndShape() {
        JevAnswers viaAsStart = withPlace("start_place", "c0", 0.95);
        assertThat(SentenceParser.form("뚝섬유원지 찍고 다시 오는 6km", Optional.of(viaAsStart)).start().query()).isNull();

        JevAnswers endInLoop = withPlace("end_place", "c0", 0.95);
        PlanForm loop = SentenceParser.form("롯데월드타워 둘레 4km", Optional.of(endInLoop));
        assertThat(loop.shape()).isEqualTo(Shape.LOOP);
        assertThat(loop.endQuery()).isNull();
    }

    /** 첫 문장의 Jev 답에 장소 질문 하나를 더한다(나머지 장소 질문은 none) */
    private static JevAnswers withPlace(String question, String choice, double confidence) {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        for (String q : List.of("start_place", "end_place", "via_place")) {
            answers.put(q, new Answer(null, "none", Map.of("none", 0.9)));
        }
        answers.put(question, new Answer(null, choice, Map.of(choice, confidence, "none", 1 - confidence)));
        return new JevAnswers(answers);
    }

    /** 실기기에서 찾은 문장: 규칙이 부정한 화장실을 Jev가 0.89 · 0.95로 답해도 추천 · 켜기 하지 않는다 */
    @Test
    void jevCannotRevivePrefsTheSentenceRefused() {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        answers.put("pref_toilet_on_route", new Answer(0.89, null, null));
        answers.put("pref_store_on_route", new Answer(0.95, null, null));

        PlanForm form = SentenceParser.form("화장실 없어도 돼, 편의점도 필요 없고 5km", Optional.of(new JevAnswers(answers)));

        assertThat(form.prefer()).doesNotContain(Pref.TOILET_ON_ROUTE, Pref.STORE_ON_ROUTE);
        assertThat(form.suggest()).doesNotContain(Pref.TOILET_ON_ROUTE, Pref.STORE_ON_ROUTE);
        assertThat(SentenceRules.refusedPrefs("화장실 없어도 돼, 편의점도 필요 없고 5km"))
                .containsExactlyInAnyOrder(Pref.TOILET_ON_ROUTE, Pref.STORE_ON_ROUTE);
        assertThat(SentenceRules.refusedPrefs("화장실 없으면 안 돼 5km")).isEmpty();
    }

    /** 실기기에서 찾은 문장: Jev 출발이 반반이고 끝 단어가 원하는 길("편의점")이면 현재 위치에서 출발한다 */
    @Test
    void halfSureJevStartFallsBackToRules() {
        Map<String, Answer> answers = new HashMap<>(RECORDED.get(1).answers());
        answers.put("start", new Answer(null, "named_place", Map.of("named_place", 0.5, "current_location", 0.5)));

        PlanForm form = SentenceParser.form("5~7km 평지 편의점", Optional.of(new JevAnswers(answers)));

        assertThat(form.start()).isEqualTo(new Start(StartKind.CURRENT, null));
        assertThat(form.distanceM()).isEqualTo(6_000);
        assertThat(form.prefer()).contains(Pref.FLAT, Pref.STORE_ON_ROUTE);
    }

    /** Jev가 장소라는데 이름을 못 읽으면 장소 칸을 비운다(사용자가 채움) */
    @Test
    void jevPlaceWithoutNameLeavesTheNameEmpty() {
        JevAnswers named = RECORDED.get(1); // start: named_place
        PlanForm form = SentenceParser.form("코스 만들어줘", Optional.of(named));

        assertThat(form.start()).isEqualTo(new Start(StartKind.PLACE, null));
    }
}
