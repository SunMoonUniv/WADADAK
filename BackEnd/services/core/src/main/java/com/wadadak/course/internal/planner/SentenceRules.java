package com.wadadak.course.internal.planner;

import com.wadadak.course.internal.planner.PlanForm.Pref;
import com.wadadak.course.internal.planner.PlanForm.Shape;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 문장 → 폼의 규칙 부분(B3 자동 생성 문장 입력). 숫자 · 장소 이름 · 분명한 단어만 읽고, 놓친 칸은 Jev가 보충한다({@link SentenceParser}).
 *
 * <p>시험 스크립트 {@code utilfile/_스크립트/course_planner/form_rules.py}를 옮겼다. 지명 사전 없이 패턴만 쓴다.
 * 시험에서 틀린 8개를 고쳤다: "선문대 정문"을 통째로, 문장 앞 · 가운데 지명, "공원 안에서"의 "에서"는 출발지가 아님,
 * "바퀴" · "거리"는 지명이 아님, "횡단보도"는 인도가 아님. "큰길 피해서"(Figma A7-1 예시)도 읽는다.
 */
final class SentenceRules {

    private SentenceRules() {
    }

    /** 못 읽은 칸은 null */
    record Numbers(Integer distanceM, Integer durationMin) {
    }

    /** 출발 · 도착 · 경유 장소 이름. 못 읽은 칸은 null */
    record Spans(String start, String end, String via) {
    }

    // ---- 숫자 ----

    private static final Map<Character, Integer> KO_DIGIT = Map.of(
            '일', 1, '이', 2, '삼', 3, '사', 4, '오', 5, '육', 6, '칠', 7, '팔', 8, '구', 9);
    private static final Pattern KM = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(km|키로|킬로|k)(?![a-z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern METER = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(m|미터)(?![a-z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern KO_KM = Pattern.compile("([일이삼사오육칠팔구십]+)\\s*(키로|킬로)");
    private static final Pattern FULL = Pattern.compile("풀\\s*코스|풀\\s*마라톤");
    private static final Pattern HOURS = Pattern.compile("(\\d+|한|두|세)\\s*시간(\\s*반)?");
    private static final Pattern MINUTES = Pattern.compile("(\\d+)\\s*분");
    /** 범위는 가운데 값: "5~7km" · "5km에서 7km 사이" · "5-7k" → 6km. 앞 숫자의 단위는 없어도 된다 */
    private static final Pattern KM_RANGE = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(?:km|키로|킬로|k)?\\s*(?:~|-|에서|부터)\\s*(\\d+(?:\\.\\d+)?)\\s*(?:km|키로|킬로|k)(?![a-z])",
            Pattern.CASE_INSENSITIVE);
    /** "30~40분" · "30분에서 40분" → 35분 */
    private static final Pattern MINUTES_RANGE = Pattern.compile("(\\d+)\\s*(?:분)?\\s*(?:~|-|에서|부터)\\s*(\\d+)\\s*분");

    static Numbers numbers(String text) {
        Integer distance = null;
        Matcher m;
        if ((m = KM_RANGE.matcher(text)).find()) {
            distance = toInt((Double.parseDouble(m.group(1)) + Double.parseDouble(m.group(2))) / 2 * 1000);
        } else if ((m = KM.matcher(text)).find()) {
            distance = toInt(Double.parseDouble(m.group(1)) * 1000);
        } else if ((m = METER.matcher(text)).find()) {
            distance = toInt(Double.parseDouble(m.group(1)));
        } else if ((m = KO_KM.matcher(text)).find() && koNumber(m.group(1)) != null) {
            distance = koNumber(m.group(1)) * 1000;
        } else if (text.contains("하프")) {
            distance = 21_097;
        } else if (FULL.matcher(text).find()) {
            distance = 42_195;
        }
        Integer duration = null;
        if ((m = MINUTES_RANGE.matcher(text)).find()) {
            duration = toInt((Double.parseDouble(m.group(1)) + Double.parseDouble(m.group(2))) / 2);
        } else if ((m = HOURS.matcher(text)).find()) {
            double hours = switch (m.group(1)) {
                case "한" -> 1;
                case "두" -> 2;
                case "세" -> 3;
                default -> Double.parseDouble(m.group(1));
            };
            duration = toInt(hours * 60 + (m.group(2) != null ? 30 : 0));
        } else if ((m = MINUTES.matcher(text)).find()) {
            duration = toInt(Double.parseDouble(m.group(1)));
        }
        return new Numbers(distance, duration);
    }

    /** "십오" 15, "이십" 20, "오" 5. 한글 숫자가 아니면 null */
    static Integer koNumber(String s) {
        if (s.isEmpty() || s.chars().anyMatch(ch -> ch != '십' && !KO_DIGIT.containsKey((char) ch))) {
            return null;
        }
        int ten = s.indexOf('십');
        if (ten < 0) {
            return s.length() == 1 ? KO_DIGIT.get(s.charAt(0)) : null;
        }
        return koDigit(s.substring(0, ten), 1) * 10 + koDigit(s.substring(ten + 1), 0);
    }

    private static int koDigit(String s, int otherwise) {
        return s.length() == 1 ? KO_DIGIT.getOrDefault(s.charAt(0), otherwise) : otherwise;
    }

    /** 아주 긴 숫자도 서버 오류 없이 받는다. 범위 검사는 생성 요청이 한다 */
    private static int toInt(double value) {
        return (int) Math.min(Integer.MAX_VALUE, Math.round(value));
    }

    // ---- 장소 이름 ----

    private static final String TOKEN = "[가-힣A-Za-z0-9]+";
    private static final Pattern TOKEN_P = Pattern.compile(TOKEN);
    private static final Set<String> NOT_PLACE = Set.of("여기", "집", "곳", "동네", "데", "안", "근처", "우리", "지금", "반환점", "중간",
            "길", "코스", "공원", "출발", "바퀴", "거리", "오늘", "내일", "아침", "저녁", "처음", "이제",
            // 어림말: "5km 정도" · "30분 쯤"
            "정도", "쯤", "사이", "이상", "이하", "내외", "가량", "남짓",
            "왕복", "편도", "순환", "위치");
    private static final Set<String> NEAR = Set.of("근처", "앞", "부근", "주변", "쪽", "근방", "언저리", "일대", "기준", "기점", "둘레", "안쪽");
    /** "공원 안에서"처럼 장소 안을 말할 때의 "에서"는 출발지가 아니다 */
    private static final Set<String> INSIDE = Set.of("안", "속");
    /** "선문대 정문에서" · "선문대 인문관부터"는 앞 단어와 붙여 "선문대 정문" · "선문대 인문관"으로 읽는다 */
    private static final Pattern PART_OF_PLACE = Pattern.compile("(정문|후문|입구|관|홀|센터|캠퍼스|광장|기숙사)$");
    /** 끝이 이러면 동사 · 조사가 붙은 말이라 장소가 아니다. "돌아오기" · "달리기"처럼 동사를 명사로 만든 말도 */
    private static final Pattern VERBISH = Pattern.compile(
            "(요|어|줘|자|해|돼|다|게|로|고|서|와|래|꼬|는|싶어|추천|부탁해요|코스|km|키로|킬로|오기|가기|하기|뛰기|리기|걷기|돌기)$");
    /** 문장 앞 · 가운데의 지명("수원 광교호수공원 둘레로", "광안대교 보면서"). 세 글자 이상만 본다(추천 · 하천 등 제외) */
    private static final Pattern PLACE_SUFFIX = Pattern.compile("(공원|호수|역|천|못|호|대교|산성|해수욕장|운동장|기념관|터미널)$");
    private static final Pattern DIGIT = Pattern.compile("\\d");
    private static final Pattern END = Pattern.compile("(" + TOKEN + ")까지");
    /** 경유를 말하는 단어. 경유지 이름({@link #spans})과 모양({@link #keywordShape})이 같이 본다 */
    private static final String VIA_WORDS = "찍고|들렀다|들러|거쳐";
    private static final Pattern VIA = Pattern.compile("(" + TOKEN + ")\\s*(" + VIA_WORDS + ")");
    private static final Pattern FROM = Pattern.compile("(" + TOKEN + ")\\s*(?:에서|부터)");
    private static final Pattern DEPART = Pattern.compile("(" + TOKEN + ")\\s*출발");
    private static final Pattern FROM_EN = Pattern.compile("(?:from|near)\\s+([^,]+?)(?:,|$)", Pattern.CASE_INSENSITIVE);

    static Spans spans(String text) {
        Matcher m;
        String end = (m = END.matcher(text)).find() ? clean(m.group(1)) : null;
        String via = (m = VIA.matcher(text)).find() ? clean(m.group(1)) : null;

        String start = null;
        boolean saidFrom = false; // "…에서" · "…부터"가 있었다. 있으면 아래 추측은 하지 않는다
        m = FROM.matcher(text);
        while (m.find()) {
            String token = m.group(1);
            if (INSIDE.contains(token)) {
                continue;
            }
            saidFrom = true;
            List<String> before = tokens(text.substring(0, m.start()));
            String prev = before.isEmpty() ? null : before.getLast();
            if (NEAR.contains(token)) { // "천안역 근처에서"는 앞 단어
                token = prev;
            } else if (PART_OF_PLACE.matcher(token).find() && clean(prev) != null && !verbish(prev)) {
                token = prev + " " + token;
            }
            if (clean(token) != null) {
                start = token;
                break;
            }
        }
        if (start != null || saidFrom) {
            return new Spans(start, end, via);
        }

        if ((m = DEPART.matcher(text)).find() || (m = FROM_EN.matcher(text)).find()) {
            start = clean(m.group(1).strip());
        }
        int comma = text.lastIndexOf(',');
        if (start == null && comma >= 0) { // "…, 천안 불당동"
            List<String> tail = words(text.substring(comma + 1)).stream().filter(w -> !NEAR.contains(w)).toList();
            if (!tail.isEmpty() && tail.size() <= 3 && tail.stream().noneMatch(w -> verbish(w) || hasDigit(w))) {
                start = clean(tail.getLast());
            }
        }
        if (start == null) { // 끝의 명사: "… 7km 일산 호수공원"
            List<String> words = words(text);
            List<String> tail = new ArrayList<>();
            for (String w : words.reversed()) {
                if (NEAR.contains(w)) {
                    continue;
                }
                // "5km 아산역까지"의 "아산역까지"는 도착이다. "5km 평지 편의점"의 "편의점"은 원하는 길이다
                if (verbish(w) || hasDigit(w) || NOT_PLACE.contains(w) || END.matcher(w).find() || prefWord(w)) {
                    break;
                }
                tail.add(w);
            }
            if (!tail.isEmpty() && tail.size() < words.size()) {
                start = tail.getFirst();
            } else if (text.contains("왕복")) {
                List<String> head = words(text.substring(0, text.indexOf("왕복")));
                start = head.isEmpty() || verbish(head.getLast()) ? null : clean(head.getLast());
            }
        }
        if (start == null) {
            // 도착 · 경유로 말한 이름("탕정역 들러서")은 출발이 아니다. 경유는 1곳만 쓰지만 둘째 경유지도 출발로 잡지 않는다
            Set<String> elsewhere = new HashSet<>();
            END.matcher(text).results().forEach(r -> elsewhere.add(r.group(1)));
            VIA.matcher(text).results().forEach(r -> elsewhere.add(r.group(1)));
            start = tokens(text).stream()
                    .filter(t -> t.length() >= 3 && PLACE_SUFFIX.matcher(t).find() && !verbish(t) && clean(t) != null
                            && !elsewhere.contains(t))
                    .findFirst().orElse(null);
        }
        return new Spans(start, end, via);
    }

    /** 장소 후보에서 떼는 조사(긴 것부터). 지명 끝에 흔한 "도"(여의도) · "로"(종로) · "이" · "가"는 떼지 않는다 */
    private static final List<String> PARTICLES = List.of("에서부터", "에서", "부터", "까지", "으로", "이랑", "하고", "랑", "에",
            "을", "를", "은", "는", "과", "와", "만");
    /** 꾸미는 말 끝: "많은" · "짧은" · "연습할" · "급하면" · "많이" · "계단이나" */
    private static final Pattern MODIFIER = Pattern.compile("(은|할|한|린|던|면|는데|은데|이나|만한|이|히)$");
    /** 장소가 아닌 흔한 말 */
    private static final Set<String> NOT_CANDIDATE = Set.of("한바퀴", "왕복", "편도", "순환", "경유", "러닝", "조깅", "마라톤", "하프",
            "풀코스", "루트", "초보", "초보자", "가볍게", "천천히", "빨리", "그냥", "아무", "동네", "대회", "훈련", "연습", "장거리", "산책",
            "산책로", "출근", "점심", "주말", "밤", "새벽", "땀", "다리", "근력", "숨", "넓게", "크게", "쭉", "다시", "같은", "반복", "갔던",
            "빙빙", "단지", "아파트", "사람", "차", "트럭", "보도블록", "횡단보도", "사거리", "큰길", "대로", "차도", "골목",
            "따라", "위주", "둘레", "대비", "거라", "옆", "데나", "시간", "그대", "쌩쌩", "잔뜩", "다니", "들를", "돌아오");

    /**
     * 출발 · 도착 · 경유 장소가 될 만한 말(Jev가 고른다, {@link SentenceParser}). 규칙이 읽은 이름({@link #spans})을 먼저 두고,
     * 나머지는 문장의 단어에서 조사를 떼고 동사 · 숫자 · 원하는 길 · 흔한 말을 뺀 것이다. "선문대 정문"처럼 건물 이름은 앞 단어와 붙인다.
     *
     * @return 겹치지 않게 최대 {@value #MAX_CANDIDATES}개
     */
    static List<String> placeCandidates(String text) {
        List<String> out = new ArrayList<>();
        Spans spans = spans(text);
        for (String s : new String[]{spans.start(), spans.end(), spans.via()}) {
            if (s != null && !out.contains(s)) {
                out.add(s);
            }
        }
        List<String> words = tokens(text);
        String prev = null;
        for (String w : words) {
            String word = stripParticle(w);
            boolean candidate = word.length() >= 2 && !NUMBER_WORD.matcher(word).find() && !NOT_PLACE.contains(word) && !NEAR.contains(word)
                    && !NOT_CANDIDATE.contains(word) && !verbish(word) && !prefWord(word) && !ON_TOPIC.matcher(word).find()
                    && !VIA_WORD.matcher(word).find() && !MODIFIER.matcher(w).find()
                    && (!Character.isLetter(word.charAt(0)) || word.charAt(0) >= '가' || Character.isUpperCase(word.charAt(0)));
            if (candidate) {
                String name = PART_OF_PLACE.matcher(word).find() && prev != null ? prev + " " + word : word;
                if (out.stream().noneMatch(o -> o.contains(name) || name.contains(o))) {
                    out.add(name);
                } else if (name.contains(" ")) { // "선문대"보다 "선문대 정문"
                    out.replaceAll(o -> name.contains(o) ? name : o);
                }
            }
            prev = candidate ? word : null;
        }
        return out.size() > MAX_CANDIDATES ? List.copyOf(out.subList(0, MAX_CANDIDATES)) : List.copyOf(out);
    }

    static final int MAX_CANDIDATES = 5;
    /** 숫자 · 단위 말("10km" · "30분" · "1시간"). "을지로3가역" · "518기념공원"처럼 숫자가 든 지명은 후보로 둔다 */
    private static final Pattern NUMBER_WORD = Pattern.compile(
            "^\\d+(?:\\.\\d+)?\\s*(?:km|k|m|키로|킬로|미터|분|시간|번|개|곳|바퀴)?$|^\\d+(?:km|k|m|키로|킬로|미터|분|시간)", Pattern.CASE_INSENSITIVE);

    private static String stripParticle(String word) {
        for (String p : PARTICLES) {
            if (word.endsWith(p) && word.length() - p.length() >= 2) {
                return word.substring(0, word.length() - p.length());
            }
        }
        return word;
    }

    /** 원하는 길을 말하는 단어(편의점 · 화장실 · 평지 · 언덕 · 인도 · 가로등 …). 장소 이름이 아니다 */
    private static boolean prefWord(String word) {
        return Stream.of(STORE, TOILET, FLAT, HILL, SIDEWALK, LIT, RIVER).anyMatch(p -> p.matcher(word).find());
    }

    private static String clean(String token) {
        return token != null && !token.isEmpty() && !NOT_PLACE.contains(token) && !hasDigit(token) ? token : null;
    }

    private static List<String> tokens(String text) {
        return TOKEN_P.matcher(text).results().map(MatchResult::group).toList();
    }

    private static List<String> words(String text) {
        String s = text.strip();
        return s.isEmpty() ? List.of() : List.of(s.split("\\s+"));
    }

    private static boolean verbish(String word) {
        return VERBISH.matcher(word).find();
    }

    private static boolean hasDigit(String s) {
        return DIGIT.matcher(s).find();
    }

    // ---- 분명한 단어 ----

    private static final Pattern ON_TOPIC = Pattern.compile(
            "코스|뛰|달리|달릴|러닝|조깅|한\\s*바퀴|왕복|편도|순환|루트|\\brun\\b|\\bloop\\b", Pattern.CASE_INSENSITIVE);

    /** 숫자나 달리기 단어가 있으면 코스 요청이다 */
    static boolean onTopicByKeyword(String text) {
        Numbers n = numbers(text);
        return n.distanceM() != null || n.durationMin() != null || ON_TOPIC.matcher(text).find();
    }

    /** "편의점 안 들러도 돼"는 경유가 아니다 */
    private static final Pattern VIA_WORD = Pattern.compile("(?<!안\\s?)(?:" + VIA_WORDS + ")");
    private static final Pattern END_WORD = Pattern.compile("까지|편도");

    /** 모양 단어가 없으면 LOOP */
    static Shape keywordShape(String text) {
        if (VIA_WORD.matcher(text).find()) {
            return Shape.VIA;
        }
        if (text.contains("왕복")) {
            return Shape.OUT_AND_BACK;
        }
        if (END_WORD.matcher(text).find()) {
            return Shape.POINT_TO_POINT;
        }
        return Shape.LOOP;
    }

    /**
     * 단어 바로 뒤의 부정: "큰길은 피하고", "오르막 아닌", "언덕은 별로", "편의점은 필요 없고", "화장실 없어도 돼", "강변 말고",
     * "물 사 먹을 필요 없어", "화장실은 상관없어". 사이에는 조사와 정해진 말(들를 · 필요 …)만 둔다.
     * 더 멀리 보면 "강변 따라 뛰고 언덕은 없게"의 "없"을 강변 부정으로 읽는다.
     */
    private static final Pattern NEGATED = Pattern.compile("\\s*[은는이가도]?\\s*(?:(?:꼭|굳이|들를|갈|살|먹을|있을|길)\\s*)?"
            + "(?:필요\\s*[는가도]?\\s*)?(?:없|말고|싫|피하|피해|빼|아니|아닌|별로|안\\s|상관\\s*없|신경\\s*안)");
    /** 없으면 곤란하다는 말은 원하는 것이다: "화장실 없으면 안 돼", "편의점 없는 길은 싫어" */
    private static final Pattern WANTED_ANYWAY = Pattern.compile(
            "\\s*[은는이가도]?\\s*없(?:으면|는\\s*(?:건|거|길은?|데는?|곳은?))\\s*(?:안\\s*(?:돼|되)|곤란|싫|불안|힘들)");
    private static final Pattern FLAT = Pattern.compile("평지|평탄|평평");
    private static final Pattern HILL = Pattern.compile("언덕|오르막|경사|\\bhill", Pattern.CASE_INSENSITIVE);
    private static final Pattern SIDEWALK = Pattern.compile("인도|(?<!횡단)보도|sidewalk", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARTERIAL = Pattern.compile("큰길|차도|대로|차\\s*다니는\\s*길|차\\s*다니는\\s*큰길");
    private static final Pattern ARTERIAL_EN = Pattern.compile("avoid big roads", Pattern.CASE_INSENSITIVE);
    private static final Pattern STORE = Pattern.compile("편의점|물\\s*사|마트|매점");
    private static final Pattern TOILET = Pattern.compile("화장실|toilet", Pattern.CASE_INSENSITIVE);
    private static final Pattern RIVER = Pattern.compile("(강|천|하천)\\s*(따라|변)|강변|river", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARK = Pattern.compile("공원\\s*(안|위주|속)");
    private static final Pattern NO_RETRACE = Pattern.compile("반복\\s*없|같은\\s*길|두\\s*번\\s*안");
    /** 밝은 길. "밤에"만으로는 붙이지 않는다(말한 것만 채운다) */
    private static final Pattern LIT = Pattern.compile("밝은|환한|가로등|조명");
    /** 어두운 길을 꺼리는 말. 그 자체가 부정이라 뒤의 부정을 보지 않는다 */
    private static final Pattern NOT_DARK = Pattern.compile("어둡지\\s*않|안\\s*어두|(어두운|깜깜한)\\s*(길|곳|데)");

    static Set<Pref> keywordPrefs(String text) {
        Set<Pref> p = EnumSet.noneOf(Pref.class);
        boolean hillNeg = refuses(HILL, text);
        if (wants(FLAT, text) || hillNeg) {
            p.add(Pref.FLAT);
        }
        if (wants(HILL, text) && !hillNeg) {
            p.add(Pref.HILLY);
        }
        if (wants(SIDEWALK, text)) {
            p.add(Pref.SIDEWALK);
        }
        if (refuses(ARTERIAL, text) || ARTERIAL_EN.matcher(text).find()) {
            p.add(Pref.AVOID_ARTERIAL);
        }
        if (wants(STORE, text)) {
            p.add(Pref.STORE_ON_ROUTE);
        }
        if (wants(TOILET, text)) {
            p.add(Pref.TOILET_ON_ROUTE);
        }
        if (wants(RIVER, text)) {
            p.add(Pref.RIVER);
        }
        if (wants(PARK, text)) {
            p.add(Pref.PARK);
        }
        if (NO_RETRACE.matcher(text).find()) {
            p.add(Pref.NO_RETRACE);
        }
        if (wants(LIT, text) || NOT_DARK.matcher(text).find()) {
            p.add(Pref.LIT);
        }
        return p;
    }

    /**
     * 부정하며만 말한 원하는 길("화장실 없어도 돼"의 화장실, "평지 말고"의 평지). Jev가 이것을 켜거나 추천하지 못하게 한다.
     * 오르막 부정은 평지로 읽어(keywordPrefs) 오르막은 반대 규칙으로 막힌다
     */
    static Set<Pref> refusedPrefs(String text) {
        Set<Pref> p = EnumSet.noneOf(Pref.class);
        Map.of(Pref.FLAT, FLAT, Pref.SIDEWALK, SIDEWALK, Pref.STORE_ON_ROUTE, STORE, Pref.TOILET_ON_ROUTE, TOILET,
                        Pref.RIVER, RIVER, Pref.PARK, PARK, Pref.LIT, LIT)
                .forEach((pref, word) -> {
                    if (refuses(word, text) && !wants(word, text)) {
                        p.add(pref);
                    }
                });
        return p;
    }

    /** word를 한 번이라도 부정 없이 말했다 */
    private static boolean wants(Pattern word, String text) {
        return said(word, text, false);
    }

    /** word를 한 번이라도 부정하며 말했다 */
    private static boolean refuses(Pattern word, String text) {
        return said(word, text, true);
    }

    private static boolean said(Pattern word, String text, boolean negated) {
        Matcher m = word.matcher(text);
        while (m.find()) {
            if (negatedAt(text, m.end()) == negated) {
                return true;
            }
        }
        return false;
    }

    private static boolean negatedAt(String text, int from) {
        return NEGATED.matcher(text).region(from, text.length()).lookingAt()
                && !WANTED_ANYWAY.matcher(text).region(from, text.length()).lookingAt();
    }
}
