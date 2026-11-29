package com.wadadak.course.internal.planner;

import com.wadadak.course.internal.planner.JevClient.JevAnswers;
import com.wadadak.course.internal.planner.JevClient.PlacePick;
import com.wadadak.course.internal.planner.PlanForm.PlaceSuggest;
import com.wadadak.course.internal.planner.PlanForm.Pref;
import com.wadadak.course.internal.planner.PlanForm.Shape;
import com.wadadak.course.internal.planner.PlanForm.Start;
import com.wadadak.course.internal.planner.PlanForm.StartKind;
import com.wadadak.course.internal.planner.SentenceRules.Numbers;
import com.wadadak.course.internal.planner.SentenceRules.Spans;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 문장으로 폼을 채운다(B3 자동 생성 문장 입력). 규칙({@link SentenceRules})이 먼저 읽고 Jev({@link JevClient})가 놓친 칸을 보충한다.
 * Jev는 규칙이 잘못 켠 선호를 끌 수도 있다.
 * 사용자가 폼에서 확인 · 수정하므로 못 읽은 거리 · 시간은 비워 두고, 출발 · 모양은 기본값(현재 위치 · 한 바퀴)으로 채운다.
 *
 * <p>합치는 규칙(시험 문장 75개에서 출발 · 모양 · 선호 모두 맞음 0.87, {@code form_hybrid.py}):
 * <ul>
 *     <li>거리 · 시간: 규칙만</li>
 *     <li>장소 이름: 규칙이 먼저. 규칙이 못 읽은 출발 · 도착(편도) · 경유(경유) 칸은 규칙이 뽑은 후보({@link SentenceRules#placeCandidates}) 중
 *     Jev가 고른 것으로, 확신 {@value #PLACE_FILL} 이상이면 채우고 {@value #PLACE_SUGGEST} 이상이면 placeSuggest로 추천한다.
 *     규칙이 본 적 없는 문장 30개에서 못 채운 칸이 11개 → 2개, 추천 5개는 모두 맞았다({@code form_places_holdout.py})</li>
 *     <li>출발: Jev 확신 {@value #JEV_START} 이상이면 Jev 선택. Jev가 없거나 반반이면 장소 이름을 읽었을 때 PLACE</li>
 *     <li>모양: 규칙 단어가 있으면 그것, 없으면 Jev 확신 0.8 이상일 때 Jev, 아니면 LOOP</li>
 *     <li>선호: 규칙 ∪ Jev 0.9 이상. Jev만 쓰면 장소 이름만 보고 선호를 붙이는 일이 많아 문턱을 높였다.
 *     규칙이 읽은 선호도 Jev가 {@value #JEV_VETO} 미만이면 뺀다. 시험 문장에서 Jev 0.3 미만 330칸은 모두 정답이 아니었고,
 *     정답 선호의 Jev 값은 최소 0.41이었다</li>
 *     <li>추천: 켜지 않은 선호 중 Jev {@value #JEV_SUGGEST} 이상 {@value #JEV_ADD} 미만은 꺼진 채로 추천한다(suggest).
 *     시험 문장에서 10개를 추천해 4개가 정답이었고, 규칙 · Jev가 놓친 정답(반영하는 선호) 5개 중 4개였다.
 *     0.5까지 넓히면 맞는 비율이 7%로 떨어져 넓히지 않았다</li>
 *     <li>무관 요청: 숫자가 있으면 코스 요청. 없으면 Jev 0.5 미만일 때만 무관, Jev가 없으면 규칙 단어로</li>
 * </ul>
 */
@Component
class SentenceParser {

    private static final Map<String, Shape> JEV_SHAPE = Map.of(
            "loop", Shape.LOOP, "out_and_back", Shape.OUT_AND_BACK, "point_to_point", Shape.POINT_TO_POINT, "via_landmark", Shape.VIA);

    /** Jev가 이 값 이상이면 선호를 켠다 */
    static final double JEV_ADD = 0.9;
    /** Jev가 이 값 이상 {@link #JEV_ADD} 미만이면 켜지 않고 추천만 한다 */
    static final double JEV_SUGGEST = 0.8;
    /** 출발: Jev 확신이 이 값 이상일 때만 Jev 선택, 아니면 규칙 */
    static final double JEV_START = 0.6;
    /** 장소: 규칙이 못 읽은 칸을 Jev가 고른 후보로 채우는 확신 */
    static final double PLACE_FILL = 0.8;
    /** 장소: 이 값 이상 {@link #PLACE_FILL} 미만이면 채우지 않고 칩으로 추천한다 */
    static final double PLACE_SUGGEST = 0.4;
    /** 규칙이 읽은 선호를 Jev가 이 값 미만으로 답하면 뺀다 */
    static final double JEV_VETO = 0.2;

    private final JevClient jev;

    SentenceParser(JevClient jev) {
        this.jev = jev;
    }

    /** 폼과 함께 Jev 답도 돌려준다. 답은 분석 로그({@link PlannerLogRepository})에만 쓴다 */
    Parsed parse(String text) {
        Optional<JevAnswers> answers = jev.ask(text, SentenceRules.placeCandidates(text));
        return new Parsed(fill(text, answers), answers.orElse(null));
    }

    /** @param jev Jev를 못 썼으면(실패 · 키 없음) null. 이때 폼은 규칙만으로 채웠다 */
    record Parsed(PlanForm form, JevAnswers jev) {
    }

    static PlanForm fill(String text, Optional<JevAnswers> jev) {
        return onTopic(text, jev) ? form(text, jev) : PlanForm.offTopic();
    }

    static boolean onTopic(String text, Optional<JevAnswers> jev) {
        Numbers numbers = SentenceRules.numbers(text);
        return numbers.distanceM() != null || numbers.durationMin() != null
                || jev.map(a -> a.noul("on_topic") >= 0.5).orElseGet(() -> SentenceRules.onTopicByKeyword(text));
    }

    /** 코스 요청이라고 보고 칸을 채운다 */
    static PlanForm form(String text, Optional<JevAnswers> jev) {
        Numbers numbers = SentenceRules.numbers(text);
        Spans spans = SentenceRules.spans(text);
        // Jev가 반반(예: "5km 평지 편의점" 0.5 · 0.5)이면 규칙이 장소 이름을 읽었는지로 정한다
        boolean fromPlace = jev.filter(a -> a.confidence("start") >= JEV_START)
                .map(a -> a.choice("start").equals("named_place")).orElse(spans.start() != null);
        Shape shape = SentenceRules.keywordShape(text);
        if (shape == Shape.LOOP) {
            shape = jev.filter(a -> a.confidence("shape") >= 0.8).map(a -> JEV_SHAPE.get(a.choice("shape"))).orElse(Shape.LOOP);
        }

        // 장소 칸: 규칙이 읽은 이름이 먼저다. 못 읽은 칸만 Jev가 후보 중에서 고른 것으로 채우거나(확신 높음) 추천한다(중간)
        List<String> places = SentenceRules.placeCandidates(text);
        String endName = shape == Shape.POINT_TO_POINT ? spans.end() : null;
        String viaName = shape == Shape.VIA ? spans.via() : null;
        String endSuggest = null;
        String viaSuggest = null;
        if (shape == Shape.POINT_TO_POINT && endName == null) {
            Optional<PlacePick> pick = pick(jev, "end_place", places, spans.start());
            endName = filled(pick);
            endSuggest = suggested(pick);
        }
        if (shape == Shape.VIA && viaName == null) {
            Optional<PlacePick> pick = pick(jev, "via_place", places, spans.start());
            viaName = filled(pick);
            viaSuggest = suggested(pick);
        }
        Start start;
        String startSuggest = null;
        if (spans.start() != null) {
            start = fromPlace ? new Start(StartKind.PLACE, spans.start()) : new Start(StartKind.CURRENT, null);
        } else {
            // 도착 · 경유로 읽은 이름은 출발이 아니다("뚝섬유원지 찍고")
            Optional<PlacePick> pick = pick(jev, "start_place", places, endName, viaName, spans.end(), spans.via());
            String name = filled(pick);
            // Jev는 장소라는데 이름을 못 읽었으면 장소 칸을 비워 사용자가 채우게 한다
            start = name != null ? new Start(StartKind.PLACE, name)
                    : fromPlace ? new Start(StartKind.PLACE, null) : new Start(StartKind.CURRENT, null);
            startSuggest = suggested(pick);
        }
        PlaceSuggest placeSuggest = startSuggest == null && endSuggest == null && viaSuggest == null
                ? null : new PlaceSuggest(startSuggest, endSuggest, viaSuggest);

        Set<Pref> prefer = SentenceRules.keywordPrefs(text);
        Set<Pref> suggest = EnumSet.noneOf(Pref.class);
        // "화장실 없어도 돼"처럼 부정하며만 말한 것은 Jev가 켜거나 추천하지 못한다(실기기: 화장실 Jev 0.89가 추천으로 떴다)
        Set<Pref> refused = SentenceRules.refusedPrefs(text);
        jev.ifPresent(a -> {
            // 규칙이 읽었어도 Jev가 아니라고 하면 뺀다. 규칙이 못 잡은 부정 대비
            prefer.removeIf(p -> a.asked(question(p)) && a.noul(question(p)) < JEV_VETO);
            Set<Pref> rules = EnumSet.copyOf(prefer);
            for (Pref p : Pref.values()) {
                // 규칙이 평지(예: "오르막 아닌")를 읽었으면 Jev가 오르막을 붙이지 못한다. 반대도 같다
                if (a.noul(question(p)) >= JEV_ADD && !rules.contains(opposite(p)) && !refused.contains(p)) {
                    prefer.add(p);
                }
            }
            suggest.addAll(suggestions(a, prefer));
            suggest.removeAll(refused);
        });

        return new PlanForm(start, shape, endName, viaName, numbers.distanceM(), numbers.durationMin(), prefer, suggest, placeSuggest, null);
    }

    /** Jev가 고른 장소 후보. not에 든 이름(다른 칸에 쓴 것)이면 고르지 않은 것으로 본다 */
    private static Optional<PlacePick> pick(Optional<JevAnswers> jev, String question, List<String> places, String... not) {
        List<String> taken = Arrays.stream(not).filter(Objects::nonNull).toList();
        return jev.flatMap(a -> a.place(question, places)).filter(p -> !taken.contains(p.name()));
    }

    private static String filled(Optional<PlacePick> pick) {
        return pick.filter(p -> p.confidence() >= PLACE_FILL).map(PlacePick::name).orElse(null);
    }

    private static String suggested(Optional<PlacePick> pick) {
        return pick.filter(p -> p.confidence() >= PLACE_SUGGEST && p.confidence() < PLACE_FILL).map(PlacePick::name).orElse(null);
    }

    /** 켜지 않은 선호 중 Jev가 {@value #JEV_SUGGEST} 이상 {@value #JEV_ADD} 미만인 것. 켜진 선호의 반대와 반영하지 않는 선호는 빼고, 평지 · 오르막은 더 높은 쪽만 */
    private static Set<Pref> suggestions(JevAnswers a, Set<Pref> prefer) {
        Set<Pref> suggest = EnumSet.noneOf(Pref.class);
        for (Pref p : Pref.SUPPORTED) {
            double v = a.noul(question(p));
            if (a.asked(question(p)) && v >= JEV_SUGGEST && v < JEV_ADD && !prefer.contains(p) && !prefer.contains(opposite(p))) {
                suggest.add(p);
            }
        }
        if (suggest.contains(Pref.FLAT) && suggest.contains(Pref.HILLY)) {
            suggest.remove(a.noul(question(Pref.FLAT)) >= a.noul(question(Pref.HILLY)) ? Pref.HILLY : Pref.FLAT);
        }
        return suggest;
    }

    private static String question(Pref p) {
        return "pref_" + p.name().toLowerCase(Locale.ROOT);
    }

    private static Pref opposite(Pref p) {
        return switch (p) {
            case FLAT -> Pref.HILLY;
            case HILLY -> Pref.FLAT;
            default -> null;
        };
    }
}
