package com.wadadak.course.internal.planner;

import com.wadadak.TestcontainersConfiguration;
import com.wadadak.common.geo.GeoPoint;
import com.wadadak.course.internal.course.Course;
import com.wadadak.course.internal.course.CourseGeometry;
import com.wadadak.course.internal.course.CourseRepository;
import com.wadadak.course.internal.course.Difficulty;
import com.wadadak.course.internal.planner.CandidateSelector.Fate;
import com.wadadak.course.internal.planner.CandidateSelector.PathLog;
import com.wadadak.course.internal.planner.CandidateSelector.Selection;
import com.wadadak.course.internal.planner.PlanForm.Pref;
import com.wadadak.course.internal.planner.PlanForm.Shape;
import com.wadadak.course.internal.planner.PlanResult.PlanCandidate;
import com.wadadak.course.internal.planner.PlannerRepository.PoiCounts;
import com.wadadak.course.internal.planner.RoadLayers.Layer;
import com.wadadak.course.internal.planner.RoutedPath.RoadClassSpan;
import com.wadadak.course.internal.route.RouteService;
import com.wadadak.member.MemberApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.LineString;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.IntStream;

import static com.wadadak.course.internal.planner.CandidateGenerator.destination;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 거르기 · 순위 · 겹침(PostGIS 유사도)을 실제 DB로 확인한다. 테스트마다 다른 동네(위도)를 써서 서로 저장한 코스가 겹치지 않는다.
 * 경로는 한 변 1,250m 정사각형(5km 한 바퀴)이다.
 */
@ApplicationModuleTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class CandidateSelectorTest {

    // course만 띄워서 member 모듈이 없다. 코스 상세가 등록자 닉네임에 MemberApi를 쓰므로 가짜로 채운다
    @MockitoBean
    MemberApi memberApi;

    // 기본은 표고점 파일이 없을 때(오르막 null). 평지 · 오르막 시험만 값을 준다
    @MockitoBean
    SpotHeights spotHeights;

    // 기본은 칸 집합 파일이 없을 때(비율 null). 인도 · 강변 · 밝은 길 시험만 값을 준다
    @MockitoBean
    RoadLayers layers;

    @Autowired
    CandidateSelector selector;

    @Autowired
    CourseRepository courseRepository;

    @BeforeEach
    void noHeights() {
        when(spotHeights.ascentMeters(any())).thenReturn(null);
        when(layers.ratio(any(), any())).thenReturn(null);
    }

    @Test
    void dropsCandidateOverlappingExistingCourse() {
        GeoPoint base = new GeoPoint(35.10, 128.10);
        List<GeoPoint> existing = square(base, 0);
        saveCourse(existing);
        List<GeoPoint> other = square(destination(base, 3_000, 90), 0);

        Selection result = select(Shape.LOOP, 5_000, List.of(path(existing), path(other)), Set.of());

        // 입력점은 EPSG:5179를 오가며 줄여 좌표 끝자리가 조금 다를 수 있다
        assertThat(result.candidates()).singleElement()
                .satisfies(c -> assertThat(c.anchorPoints().getFirst().distanceMeters(other.getFirst())).isLessThan(0.01));
        assertThat(result.allSimilarToExisting()).isFalse();
        assertThat(result.paths()).extracting(PathLog::fate).containsExactly(Fate.SIMILAR_TO_EXISTING, Fate.PICKED);
    }

    @Test
    void reportsWhenEveryPassingCandidateOverlapsExistingCourse() {
        List<GeoPoint> existing = square(new GeoPoint(35.20, 128.10), 0);
        saveCourse(existing);

        Selection result = select(Shape.LOOP, 5_000, List.of(path(existing)), Set.of());

        assertThat(result.candidates()).isEmpty();
        assertThat(result.allSimilarToExisting()).isTrue();
    }

    @Test
    void skipsCandidatesOverlappingEachOther() {
        GeoPoint base = new GeoPoint(35.30, 128.10);
        List<GeoPoint> first = square(base, 0);
        // 5m 옆으로 밀린 같은 길(20m 안이라 겹침)
        List<GeoPoint> shifted = first.stream().map(p -> destination(p, 5, 90)).toList();
        List<GeoPoint> other = square(destination(base, 3_000, 90), 0);

        Selection result = select(Shape.LOOP, 5_000, List.of(path(first), path(shifted), path(other)), Set.of());

        assertThat(result.candidates()).hasSize(2);
        assertThat(result.paths()).extracting(PathLog::fate).containsExactly(Fate.PICKED, Fate.SIMILAR_TO_PICKED, Fate.PICKED);
    }

    @Test
    void keepsOutAndBackWithinTenPercent() {
        GeoPoint base = new GeoPoint(35.40, 128.10);
        RoutedPath plus8 = outAndBack(base, 0, 2_700);   // 5.4km
        RoutedPath plus12 = outAndBack(destination(base, 3_000, 90), 0, 2_800);   // 5.6km
        RoutedPath oneKmOff = outAndBack(destination(base, 6_000, 90), 0, 400);   // 0.8km — 1km 미만

        Selection result = select(Shape.OUT_AND_BACK, 5_000, List.of(plus8, plus12, oneKmOff), Set.of());

        assertThat(result.candidates()).singleElement().satisfies(c -> assertThat(c.distanceMeters()).isEqualTo(5_400));
        assertThat(result.paths()).extracting(PathLog::fate).containsExactly(Fate.PICKED, Fate.OUT_OF_RANGE, Fate.OUT_OF_RANGE);
    }

    @Test
    void loopNeedsTargetWithinFivePercentAndLittleRetrace() {
        GeoPoint base = new GeoPoint(35.50, 128.10);
        RoutedPath tooLong = new RoutedPath(square(base, 0), 5_300, List.of());
        RoutedPath retrace = outAndBack(destination(base, 3_000, 90), 0, 2_500);

        Selection result = select(Shape.LOOP, 5_000, List.of(tooLong, retrace), Set.of());
        assertThat(result.candidates()).isEmpty();
        // 거리가 맞는데 걸렸으면 되돌아감 때문이다. 걸린 경로는 점수가 없다
        assertThat(result.paths()).extracting(PathLog::fate).containsExactly(Fate.OUT_OF_RANGE, Fate.TOO_MUCH_RETRACE);
        assertThat(result.paths()).extracting(PathLog::score).containsOnlyNulls();
    }

    @Test
    void appliesPreferenceWeights() {
        GeoPoint base = new GeoPoint(35.60, 128.10);
        List<GeoPoint> bigRoad = square(base, 0);
        List<GeoPoint> quiet = square(destination(base, 3_000, 90), 0);
        RoutedPath bigRoadPath = new RoutedPath(bigRoad, 5_000, List.of(new RoadClassSpan(0, bigRoad.size() - 1, "primary")));
        RoutedPath quietPath = new RoutedPath(quiet, 5_000, List.of(new RoadClassSpan(0, quiet.size() - 1, "footway")));

        List<PlanCandidate> avoid = select(Shape.LOOP, 5_000, List.of(bigRoadPath, quietPath), Set.of(Pref.AVOID_ARTERIAL)).candidates();
        assertThat(avoid).extracting(PlanCandidate::arterialRatio).containsExactly(0.0, 1.0);

        // 편의점은 큰길 쪽에만, 화장실은 조용한 길 쪽에만 있다
        Function<LineString, PoiCounts> pois = line -> line.getCoordinates()[0].y == bigRoad.getFirst().lat()
                ? new PoiCounts(2, 0) : new PoiCounts(0, 1);
        List<PlanCandidate> store = selector.select(Shape.LOOP, 5_000, List.of(quietPath, bigRoadPath), Set.of(Pref.STORE_ON_ROUTE), pois)
                .candidates();
        assertThat(store).extracting(PlanCandidate::storeCount).containsExactly(2, 0);

        List<PlanCandidate> toilet = selector.select(Shape.LOOP, 5_000, List.of(bigRoadPath, quietPath), Set.of(Pref.TOILET_ON_ROUTE), pois)
                .candidates();
        assertThat(toilet).extracting(PlanCandidate::toiletCount).containsExactly(1, 0);
    }

    @Test
    void ranksByClimbForFlatAndHilly() {
        GeoPoint base = new GeoPoint(35.65, 128.10);
        List<GeoPoint> hill = square(base, 0);
        List<GeoPoint> flat = square(destination(base, 3_000, 90), 0);
        when(spotHeights.available()).thenReturn(true);
        when(spotHeights.ascentMeters(hill)).thenReturn(120);
        when(spotHeights.ascentMeters(flat)).thenReturn(10);

        // 오르막 1km당 24m · 2m: 평지는 덜 오르는 쪽이 1, 오르막은 많이 오르는 쪽이 1
        assertThat(select(Shape.LOOP, 5_000, List.of(path(hill), path(flat)), Set.of(Pref.FLAT)).candidates())
                .extracting(PlanCandidate::ascentMeters).containsExactly(10, 120);
        Selection hilly = select(Shape.LOOP, 5_000, List.of(path(flat), path(hill)), Set.of(Pref.HILLY));
        assertThat(hilly.candidates().getFirst().ascentMeters()).isEqualTo(120);
        assertThat(hilly.notApplied()).isEmpty();
    }

    /**
     * 원하는 길은 모두 같은 비중이다. 평지 · 편의점 · 강변을 원하면 둘을 채운 후보가 편의점 하나만 채운 후보보다 앞이다.
     * 고정 가중치(편의점 없음 −50)였을 때는 편의점 있는 언덕길이 앞이었다
     */
    @Test
    void everyWantedConditionWeighsTheSame() {
        GeoPoint base = new GeoPoint(35.90, 128.10);
        List<GeoPoint> flatRiver = square(base, 0);
        List<GeoPoint> hillStore = square(destination(base, 3_000, 90), 0);
        when(spotHeights.available()).thenReturn(true);
        when(spotHeights.ascentMeters(flatRiver)).thenReturn(10);
        when(spotHeights.ascentMeters(hillStore)).thenReturn(50);
        when(layers.available(any())).thenReturn(true);
        when(layers.ratio(Layer.RIVER, flatRiver)).thenReturn(0.8);
        when(layers.ratio(Layer.RIVER, hillStore)).thenReturn(0.1);
        when(layers.ratio(eq(Layer.SIDEWALK), any())).thenReturn(0.5);
        when(layers.ratio(eq(Layer.LAMPS), any())).thenReturn(0.3);
        Function<LineString, PoiCounts> pois = line -> line.getCoordinates()[0].y == hillStore.getFirst().lat()
                ? new PoiCounts(2, 0) : new PoiCounts(0, 0);

        Selection result = selector.select(Shape.LOOP, 5_000, List.of(path(hillStore), path(flatRiver)),
                Set.of(Pref.FLAT, Pref.STORE_ON_ROUTE, Pref.RIVER), pois);

        assertThat(result.candidates()).extracting(PlanCandidate::riverRatio).containsExactly(0.8, 0.1);
        // 점수: 되돌아감(같음) 1 + 평지 1 + 편의점 0 + 강변 1 = 3, 언덕길 1 + 0 + 1 + 0 = 2
        assertThat(result.paths()).extracting(PathLog::score).containsExactly(2.0, 3.0);
    }

    @Test
    void fillsNotAppliedPreferences() {
        List<GeoPoint> loop = square(new GeoPoint(35.70, 128.10), 0);

        // 표고점 파일이 없으면 평지도 반영하지 않는다
        Selection result = select(Shape.LOOP, 5_000, List.of(path(loop)),
                Set.of(Pref.FLAT, Pref.AVOID_ARTERIAL, Pref.TOILET_ON_ROUTE, Pref.PARK));

        assertThat(result.notApplied()).containsExactlyInAnyOrder(Pref.FLAT, Pref.PARK);
        assertThat(result.candidates().getFirst().ascentMeters()).isNull();
    }

    @Test
    void ranksByRiverSidewalkAndLampRatios() {
        GeoPoint base = new GeoPoint(35.80, 128.10);
        List<GeoPoint> riverside = square(base, 0);
        List<GeoPoint> inland = square(destination(base, 3_000, 90), 0);
        when(layers.available(any())).thenReturn(true);
        when(layers.ratio(Layer.RIVER, riverside)).thenReturn(0.8);
        when(layers.ratio(Layer.RIVER, inland)).thenReturn(0.1);
        when(layers.ratio(eq(Layer.SIDEWALK), any())).thenReturn(0.5);
        when(layers.ratio(eq(Layer.LAMPS), any())).thenReturn(0.0);

        // 강변 0.8 쪽이 1 · 0.1 쪽이 0. 인도는 둘이 같아 순위를 바꾸지 않는다
        Selection result = select(Shape.LOOP, 5_000, List.of(path(inland), path(riverside)), Set.of(Pref.RIVER, Pref.SIDEWALK, Pref.LIT));

        assertThat(result.candidates()).extracting(PlanCandidate::riverRatio).containsExactly(0.8, 0.1);
        assertThat(result.candidates().getFirst().sidewalkRatio()).isEqualTo(0.5);
        // 통과한 후보 어디에도 등이 없으면 밝은 길은 반영하지 못한 것으로 알린다
        assertThat(result.notApplied()).containsExactly(Pref.LIT);
    }

    @Test
    void layerPreferencesAreNotAppliedWithoutFiles() {
        List<GeoPoint> loop = square(new GeoPoint(35.85, 128.10), 0);

        Selection result = select(Shape.LOOP, 5_000, List.of(path(loop)), Set.of(Pref.RIVER, Pref.SIDEWALK, Pref.LIT, Pref.NO_RETRACE));

        assertThat(result.notApplied()).containsExactlyInAnyOrder(Pref.RIVER, Pref.SIDEWALK, Pref.LIT);
        assertThat(result.candidates().getFirst().riverRatio()).isNull();
    }

    @Test
    void countsPoisOnlyForPickedCandidatesUnlessScored() {
        GeoPoint base = new GeoPoint(35.75, 128.10);
        List<RoutedPath> four = IntStream.range(0, 4).mapToObj(i -> path(square(destination(base, 3_000.0 * i, 90), 0))).toList();
        AtomicInteger calls = new AtomicInteger();
        Function<LineString, PoiCounts> pois = line -> {
            calls.incrementAndGet();
            return new PoiCounts(1, 2);
        };

        // 편의점 · 화장실을 점수에 쓰지 않으면 고른 3개만 센다
        Selection selection = selector.select(Shape.LOOP, 5_000, four, Set.of(), pois);
        List<PlanCandidate> plain = selection.candidates();
        // 분석 로그: 3개를 고른 뒤의 경로는 겹침을 재지 않고 "점수 순위 밖"이다
        assertThat(selection.paths()).extracting(PathLog::fate)
                .containsExactly(Fate.PICKED, Fate.PICKED, Fate.PICKED, Fate.NOT_EXAMINED);
        assertThat(selection.paths()).extracting(PathLog::rank).containsExactly(1, 2, 3, null);
        // 뽑힌 경로는 앱에 보낸 입력점, 아닌 경로는 줄인 경로 점을 남긴다
        assertThat(selection.paths().getFirst().points()).isEqualTo(plain.getFirst().anchorPoints());
        assertThat(selection.paths().getLast().points()).isNotEmpty();
        assertThat(plain).hasSize(3).allSatisfy(c -> {
            assertThat(c.storeCount()).isEqualTo(1);
            assertThat(c.toiletCount()).isEqualTo(2);
        });
        assertThat(calls).hasValue(3);

        // 점수에 쓰면 통과한 후보를 모두 센다
        calls.set(0);
        selector.select(Shape.LOOP, 5_000, four, Set.of(Pref.STORE_ON_ROUTE), pois);
        assertThat(calls).hasValue(4);
    }

    @Test
    void reducesLongZigzagToAtMost500Anchors() {
        // 60km 북쪽으로, 10m마다 좌우 5m씩 흔들린다(6,000점). 2m · 4m로는 흔들림이 남아 8m에서 500개 이하가 된다
        GeoPoint base = new GeoPoint(35.80, 128.10);
        List<GeoPoint> zigzag = new ArrayList<>();
        for (int i = 0; i < 6_000; i++) {
            zigzag.add(destination(destination(base, i * 10.0, 0), 5, i % 2 == 0 ? 90 : 270));
        }

        PlanCandidate candidate = select(Shape.POINT_TO_POINT, null, List.of(new RoutedPath(zigzag, 60_000, List.of())), Set.of())
                .candidates().getFirst();

        assertThat(candidate.anchorPoints()).hasSizeLessThanOrEqualTo(RouteService.MAX_ANCHOR_POINTS);
        assertThat(candidate.anchorPoints().getFirst().distanceMeters(zigzag.getFirst())).isLessThan(0.01);
    }

    private Selection select(Shape shape, Integer target, List<RoutedPath> paths, Set<Pref> prefer) {
        return selector.select(shape, target, paths, prefer, line -> new PoiCounts(0, 0));
    }

    /** 한 변 1,250m 정사각형. 변마다 50m 간격 점 */
    private static List<GeoPoint> square(GeoPoint start, int heading) {
        List<GeoPoint> points = new ArrayList<>(List.of(start));
        GeoPoint corner = start;
        for (int side = 0; side < 4; side++) {
            for (int i = 1; i <= 25; i++) {
                points.add(destination(corner, 50.0 * i, heading + 90 * side));
            }
            corner = points.getLast();
        }
        points.set(points.size() - 1, start);
        return points;
    }

    /** heading 쪽으로 meters 갔다가 같은 길로 돌아온다 */
    private static RoutedPath outAndBack(GeoPoint start, int heading, int meters) {
        List<GeoPoint> points = new ArrayList<>();
        for (int i = 0; i <= meters / 50; i++) {
            points.add(destination(start, 50.0 * i, heading));
        }
        for (int i = meters / 50 - 1; i >= 0; i--) {
            points.add(points.get(i));
        }
        return new RoutedPath(points, meters * 2, List.of());
    }

    private static RoutedPath path(List<GeoPoint> points) {
        return new RoutedPath(points, 5_000, List.of());
    }

    private void saveCourse(List<GeoPoint> route) {
        courseRepository.saveAndFlush(Course.registerCustom(UUID.randomUUID(), "기존 " + UUID.randomUUID().toString().substring(0, 8),
                Difficulty.MEDIUM, Set.of(), CourseGeometry.lineString(route), 5_000, "4420033000", Instant.parse("2027-11-10T14:59:59Z")));
    }
}
