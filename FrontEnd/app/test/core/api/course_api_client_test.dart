import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:wadadak/core/api/course_api_client.dart';
import 'package:wadadak/core/map/geo_point.dart';

/// 받은 요청을 남기고 정해 둔 `data`로 답하는 서버.
class _FakeServer implements HttpClientAdapter {
  _FakeServer(this.data);

  final Object data;
  late RequestOptions request;

  @override
  Future<ResponseBody> fetch(RequestOptions options, Stream<Uint8List>? requestStream, Future<void>? cancelFuture) async {
    request = options;
    return ResponseBody.fromString(jsonEncode({'result': 'SUCCESS', 'data': data}), 200, headers: {
      Headers.contentTypeHeader: [Headers.jsonContentType],
    });
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  CourseApiClient client(_FakeServer server) =>
      CourseApiClient(Dio(BaseOptions(baseUrl: 'http://test'))..httpClientAdapter = server);

  const start = GeoPoint(37.5894, 127.0167);
  const end = GeoPoint(37.5826, 127.0286);

  test('registers with the idempotency key and the server enum names', () async {
    final server = _FakeServer({
      'courseId': '0b7e2d4a-6c1f-4e8a-9d3b-5f2a7c9e1b60',
      'name': '한강 러닝',
      'startPoint': start.toJson(),
      'distanceMeters': 1520,
      'expiresAt': '2026-11-11T14:59:59Z',
    });

    final course = await client(server).registerCustom(
      idempotencyKey: 'key-1',
      anchorPoints: const [start, end],
      name: '한강 러닝',
      difficulty: Difficulty.medium,
      tags: {CourseTag.nightLight, CourseTag.convenienceStore},
    );

    expect(server.request.method, 'POST');
    expect(server.request.path, '/api/v1/courses');
    expect(server.request.headers['Idempotency-Key'], 'key-1');
    expect(server.request.data, {
      'anchorPoints': [start.toJson(), end.toJson()],
      'name': '한강 러닝',
      'difficulty': 'MEDIUM',
      'tags': ['NIGHT_LIGHT', 'CONVENIENCE_STORE'],
    });
    expect(course.courseId, '0b7e2d4a-6c1f-4e8a-9d3b-5f2a7c9e1b60');
    expect(course.name, '한강 러닝');
    expect(course.startPoint, start);
  });

  test('fills plan conditions from a sentence, keeping unknown fields empty', () async {
    final server = _FakeServer({
      'start': {'kind': 'PLACE', 'query': '선문대'},
      'shape': 'LOOP',
      'endQuery': null,
      'viaQuery': null,
      'distanceM': null,
      'durationMin': 30,
      'prefer': ['AVOID_ARTERIAL', 'FLAT', 'SOMETHING_NEW'],
      'suggest': ['NO_RETRACE'],
      'message': null,
    });

    final form = await client(server).parsePlan('선문대에서 30분 큰길 피해서');

    expect(server.request.method, 'POST');
    expect(server.request.path, '/api/v1/courses/plans/parse');
    expect(server.request.data, {'text': '선문대에서 30분 큰길 피해서'});
    expect(form.start, PlanStart.place);
    expect(form.startQuery, '선문대');
    expect(form.shape, PlanShape.loop);
    expect(form.distanceM, isNull);
    expect(form.durationMin, 30);
    expect(form.prefer, {PlanPref.avoidArterial, PlanPref.flat}, reason: '모르는 값은 버린다');
    expect(form.suggest, {PlanPref.noRetrace});
    expect(form.message, isNull);
  });

  test('sends only the fields the shape uses and reads candidates', () async {
    final server = _FakeServer({
      'candidates': [
        {
          'anchorPoints': [start.toJson(), end.toJson()],
          'distanceMeters': 5140,
          'retraceRatio': 0.02,
          'arterialRatio': 0.24,
          'storeCount': 3,
          'toiletCount': 1,
          'ascentMeters': 32,
          'sidewalkRatio': 0.9,
          'riverRatio': 0.35,
          'litRatio': null,
        },
      ],
      'reason': null,
      'message': null,
      'startName': null,
      'notApplied': ['PARK'],
    });

    final result = await client(server).planCourse(
      const PlanForm(
        start: PlanStart.current,
        startQuery: '쓰지 않음',
        shape: PlanShape.pointToPoint,
        endQuery: '아산역',
        viaQuery: '쓰지 않음',
        distanceM: 5000,
        prefer: {PlanPref.noRetrace},
      ),
      currentLocation: start,
      paceSecPerKm: 360,
    );

    expect(server.request.path, '/api/v1/courses/plans');
    expect(server.request.data, {
      'form': {
        'start': {'kind': 'CURRENT'},
        'shape': 'POINT_TO_POINT',
        'endQuery': '아산역',
        'prefer': ['NO_RETRACE'],
      },
      'currentLocation': start.toJson(),
      'paceSecPerKm': 360,
    });
    final candidate = result.candidates.single;
    expect(candidate.anchorPoints, [start, end]);
    expect(candidate.distanceMeters, 5140);
    expect(candidate.arterialRatio, 0.24);
    expect(candidate.retraceRatio, 0.02);
    expect(candidate.storeCount, 3);
    expect(candidate.toiletCount, 1);
    expect(candidate.sidewalkRatio, 0.9);
    expect(candidate.riverRatio, 0.35);
    expect(candidate.litRatio, isNull, reason: '서버에 데이터가 없으면 null');
    expect(candidate.ascentMeters, 32);
    expect(result.notApplied, {PlanPref.park});
    expect(result.reason, isNull);
  });

  test('sends the target of a loop without a pace and reads a reason and the quota', () async {
    final plan = _FakeServer({
      'candidates': <Object>[],
      'reason': 'PLACE_TOO_FAR',
      'message': '한강은 선문대학교에서 약 80km 떨어져 있어요. 가까운 곳을 골라 주세요.',
      'startName': '선문대학교',
    });

    final result = await client(plan).planCourse(
      const PlanForm(start: PlanStart.place, startQuery: '선문대', shape: PlanShape.loop, durationMin: 30),
      currentLocation: start,
    );

    expect(plan.request.data, {
      'form': {
        'start': {'kind': 'PLACE', 'query': '선문대'},
        'shape': 'LOOP',
        'durationMin': 30,
        'prefer': <String>[],
      },
      'currentLocation': start.toJson(),
    });
    expect(result.candidates, isEmpty);
    expect(result.reason, PlanReason.placeTooFar);
    expect(result.startName, '선문대학교');

    final quota = _FakeServer({'limit': 20, 'remaining': 7});
    final left = await client(quota).planQuota();
    expect(quota.request.path, '/api/v1/courses/plans/quota');
    expect((left.limit, left.remaining), (20, 7));
  });

  test('checks a name', () async {
    final server = _FakeServer({'name': '한강 러닝', 'available': false});

    expect(await client(server).isNameAvailable('한강 러닝'), isFalse);
    expect(server.request.path, '/api/v1/courses/name-availability');
    expect(server.request.queryParameters, {'name': '한강 러닝'});
  });

  test('asks for the courses in a map area', () async {
    final server = _FakeServer({
      'totalCount': 24,
      'courses': [
        {
          'courseId': 'c1',
          'name': '성북천 벚꽃길 3K',
          'distanceMeters': 3412,
          'difficulty': 'EASY',
          'tags': ['SHADE', 'RIVERSIDE'],
          'courseType': 'GPS',
          'expiresAt': '2026-11-13T14:59:59Z',
          'activeRunners': 3,
          'route': [start.toJson(), end.toJson()],
        },
      ],
    });

    final map = await client(server).mapCourses(southWest: const GeoPoint(37.58, 127.01), northEast: const GeoPoint(37.60, 127.03));

    expect(server.request.method, 'GET');
    expect(server.request.path, '/api/v1/courses/map');
    expect(server.request.queryParameters, {'swLat': 37.58, 'swLng': 127.01, 'neLat': 37.60, 'neLng': 127.03});
    expect(map.totalCount, 24);
    expect(map.courses.single.name, '성북천 벚꽃길 3K');
    expect(map.courses.single.route, const [start, end]);
    // 목록 카드와 같은 값(A5 선택 카드).
    final course = map.courses.single;
    expect(course.distanceMeters, 3412);
    expect(course.difficulty, Difficulty.easy);
    expect(course.tags, [CourseTag.shade, CourseTag.riverside]);
    expect(course.courseType, CourseType.gps);
    expect(course.expiresAt, DateTime.utc(2026, 11, 13, 14, 59, 59));
    expect(course.activeRunners, 3);
  });

  test('reads the elevation profile of a GPS course detail, and none for a drawn one (B1-03)', () async {
    Map<String, Object?> detail(Object? elevationProfile) => {
          'courseId': 'c1',
          'name': '성북천 벚꽃길 3K',
          'courseType': 'GPS',
          'difficulty': 'EASY',
          'tags': ['RIVERSIDE'],
          'distanceMeters': 3412,
          'route': [start.toJson(), end.toJson()],
          'distanceMarkers': <Object?>[],
          'expiresAt': '2026-11-13T14:59:59Z',
          'activeRunners': 0,
          'elevationProfile': elevationProfile,
        };
    final server = _FakeServer(detail({
      'gainMeters': 86,
      'samplesMeters': [12, 18.5, ...List.filled(16, 20.0)],
    }));

    final profile = (await client(server).courseDetail('c1')).elevationProfile!;

    expect(server.request.path, '/api/v1/courses/c1');
    expect(profile.gainMeters, 86);
    expect(profile.samplesMeters, hasLength(18));
    expect(profile.samplesMeters.take(2), [12.0, 18.5]);
    expect((await client(_FakeServer(detail(null))).courseDetail('c1')).elevationProfile, isNull);
  });

  test('asks only for the current runners of the shown courses (home one-minute refresh)', () async {
    final server = _FakeServer([
      {'courseId': 'c1', 'activeRunners': 3},
      {'courseId': 'c2', 'activeRunners': 0},
    ]);

    final runners = await client(server).activeRunners(['c1', 'c2', 'hidden']);

    expect(server.request.method, 'GET');
    expect(server.request.path, '/api/v1/courses/active-runners');
    // 서버는 같은 이름을 여러 번 받는다(courseIds=c1&courseIds=c2 …).
    expect(server.request.uri.query, 'courseIds=c1&courseIds=c2&courseIds=hidden');
    // 비공개 · 없는 코스는 서버가 뺀다.
    expect(runners, {'c1': 3, 'c2': 0});
  });

  test('copies a card with only the current runners changed', () {
    final course = CourseListItem(
      courseId: 'c1',
      name: '성북천 벚꽃길 3K',
      distanceMeters: 3412,
      difficulty: Difficulty.easy,
      tags: const [CourseTag.shade],
      courseType: CourseType.gps,
      expiresAt: DateTime.utc(2026, 11, 13, 14, 59, 59),
      averageRating: 4.5,
      reviewCount: 2,
      route: const [start, end],
    );

    final latest = course.withActiveRunners(5);

    expect(latest.activeRunners, 5);
    expect(
      (latest.courseId, latest.name, latest.distanceMeters, latest.difficulty, latest.tags, latest.courseType),
      (course.courseId, course.name, course.distanceMeters, course.difficulty, course.tags, course.courseType),
    );
    expect((latest.expiresAt, latest.averageRating, latest.reviewCount, latest.route),
        (course.expiresAt, course.averageRating, course.reviewCount, course.route));
  });

  test('counts the courses in the map area by region', () async {
    final server = _FakeServer({
      'totalCount': 3,
      'regions': [
        {'code': '1129000000', 'name': '성북구', 'count': 2, 'center': start.toJson()},
        {'code': '1144000000', 'name': '마포구', 'count': 1, 'center': end.toJson()},
      ],
    });

    final counts = await client(server).regionCounts(
      southWest: const GeoPoint(37.58, 127.01),
      northEast: const GeoPoint(37.60, 127.03),
      level: RegionLevel.district,
    );

    expect(server.request.path, '/api/v1/courses/map/regions');
    expect(server.request.queryParameters,
        {'swLat': 37.58, 'swLng': 127.01, 'neLat': 37.60, 'neLng': 127.03, 'level': 'DISTRICT'});
    expect(counts.totalCount, 3);
    expect([for (final region in counts.regions) '${region.name} ${region.count}'], ['성북구 2', '마포구 1']);
    expect(counts.regions.first.code, '1129000000');
    expect(counts.regions.first.center, start);
  });

  test('sends the filter to the map, the region counts and the list the same way', () async {
    const filter = CourseFilter(
      minDistanceMeters: 3000,
      maxDistanceMeters: 8000,
      difficulties: {Difficulty.easy, Difficulty.hard},
      tags: {CourseTag.flat, CourseTag.nightLight},
      courseType: CourseType.custom,
    );
    const area = {'swLat': 37.58, 'swLng': 127.01, 'neLat': 37.60, 'neLng': 127.03};
    const filterQuery = {
      'minDistanceMeters': 3000,
      'maxDistanceMeters': 8000,
      'difficulties': ['EASY', 'HARD'],
      'tags': ['FLAT', 'NIGHT_LIGHT'],
      'courseType': 'CUSTOM',
    };
    const southWest = GeoPoint(37.58, 127.01), northEast = GeoPoint(37.60, 127.03);

    final map = _FakeServer({'totalCount': 0, 'courses': <Object>[]});
    await client(map).mapCourses(southWest: southWest, northEast: northEast, filter: filter);
    expect(map.request.queryParameters, {...area, ...filterQuery});
    // 서버(Spring)는 여러 값을 같은 이름으로 여러 번 받는다.
    expect(map.request.uri.query, contains('difficulties=EASY&difficulties=HARD'));

    final regions = _FakeServer({'totalCount': 0, 'regions': <Object>[]});
    await client(regions).regionCounts(southWest: southWest, northEast: northEast, level: RegionLevel.city, filter: filter);
    expect(regions.request.queryParameters, {...area, ...filterQuery, 'level': 'CITY'});

    final list = _FakeServer({'content': <Object>[], 'nextCursor': null});
    await client(list).listCourses(southWest: southWest, northEast: northEast, filter: filter);
    expect(list.request.path, '/api/v1/courses');
    expect(list.request.queryParameters, {...area, ...filterQuery, 'sort': 'POPULAR'});
  });

  test('sends the popular period with the map, the region counts and the list, moving days before the stats began to that day',
      () async {
    const southWest = GeoPoint(37.58, 127.01), northEast = GeoPoint(37.60, 127.03);
    const area = {'swLat': 37.58, 'swLng': 127.01, 'neLat': 37.60, 'neLng': 127.03};
    final period = CoursePeriod(start: DateTime.utc(2026, 11, 2), end: DateTime.utc(2026, 12, 1));
    const dates = {'startDate': '2026-11-02', 'endDate': '2026-12-01'};
    final list = _FakeServer({'content': <Object>[], 'nextCursor': null});

    await client(list).listCourses(southWest: southWest, northEast: northEast, period: period);
    expect(list.request.queryParameters, {...area, 'sort': 'POPULAR', ...dates});

    // `전체`(시작일 없음) ~ 1개월 전. 통계를 쌓기 전 날짜는 그 시작일(2026-10-19)로 보낸다.
    await client(list).listCourses(southWest: southWest, northEast: northEast, period: CoursePeriod(end: DateTime.utc(2026, 9, 19)));
    expect(list.request.queryParameters, {...area, 'sort': 'POPULAR', 'endDate': '2026-10-19'});

    // 기간마다 지도 · 지역별 코스 수에서도 빠지는 코스가 달라 같이 보낸다(FIL-09 · MAP-07).
    final map = _FakeServer({'totalCount': 0, 'courses': <Object>[]});
    await client(map).mapCourses(southWest: southWest, northEast: northEast, period: period);
    expect(map.request.queryParameters, {...area, ...dates});
    final regions = _FakeServer({'totalCount': 0, 'regions': <Object>[]});
    await client(regions).regionCounts(southWest: southWest, northEast: northEast, level: RegionLevel.district, period: period);
    expect(regions.request.queryParameters, {...area, ...dates, 'level': 'DISTRICT'});
  });

  test('sends no filter conditions when nothing is chosen', () async {
    final map = _FakeServer({'totalCount': 0, 'courses': <Object>[]});
    await client(map).mapCourses(southWest: start, northEast: end, filter: CourseFilter.none);
    expect(map.request.queryParameters.keys, ['swLat', 'swLng', 'neLat', 'neLng']);
    expect(CourseFilter.none.isNone, isTrue);
    expect(const CourseFilter(difficulties: {Difficulty.easy}).isNone, isFalse);
    expect(const CourseFilter(tags: {CourseTag.flat, CourseTag.shade}),
        const CourseFilter(tags: {CourseTag.shade, CourseTag.flat}), reason: '고른 순서와 상관없이 같은 조건');
  });

  test('lists the nearest courses from the current location, page after page', () async {
    final server = _FakeServer({
      'content': <Object>[],
      'nextCursor': null,
    });

    await client(server).listCourses(
      southWest: const GeoPoint(37.58, 127.01),
      northEast: const GeoPoint(37.60, 127.03),
      sort: CourseListSort.nearest,
      origin: start,
      cursor: 'next',
    );

    expect(server.request.queryParameters, {
      'swLat': 37.58,
      'swLng': 127.01,
      'neLat': 37.60,
      'neLng': 127.03,
      'sort': 'NEAREST',
      'lat': start.lat,
      'lng': start.lng,
      'cursor': 'next',
    });
  });

  test('searches courses by name with the sort, the current location and the cursor', () async {
    final server = _FakeServer({
      'totalCount': 12,
      'content': [
        {
          'courseId': 'c1',
          'name': '한강 야경 5K',
          'distanceMeters': 5210,
          'difficulty': 'MEDIUM',
          'tags': <String>[],
          'courseType': 'GPS',
          'expiresAt': '2026-11-13T14:59:59Z',
          'averageRating': 4.6,
          'reviewCount': 128,
          'route': [start.toJson(), end.toJson()],
        },
      ],
      'nextCursor': 'next-2',
    });

    final page = await client(server).searchCourses(
      query: '한강 야경',
      sort: CourseListSort.nearest,
      origin: start,
      cursor: 'next',
    );

    expect(server.request.method, 'GET');
    expect(server.request.path, '/api/v1/courses/search');
    expect(server.request.queryParameters, {
      'query': '한강 야경',
      'sort': 'NEAREST',
      'lat': start.lat,
      'lng': start.lng,
      'cursor': 'next',
    });
    expect(page.totalCount, 12);
    expect(page.courses.single.name, '한강 야경 5K');
    expect(page.courses.single.averageRating, 4.6);
    expect(page.courses.single.reviewCount, 128);
    expect(page.courses.single.activeRunners, 0, reason: '없으면 0명');
    expect(page.nextCursor, 'next-2');

    // 정렬을 고르지 않으면 인기순, 위치 · 커서는 빠진다.
    await client(server).searchCourses(query: '한강');
    expect(server.request.queryParameters, {'query': '한강', 'sort': 'POPULAR'});
  });

  test('searches only with two or more letters without spaces', () {
    expect(CourseApiClient.isSearchable('한강'), isTrue);
    expect(CourseApiClient.isSearchable('a b'), isTrue);
    expect(CourseApiClient.isSearchable('한'), isFalse);
    expect(CourseApiClient.isSearchable(' a  '), isFalse);
    expect(CourseApiClient.isSearchable(''), isFalse);
    // 이모지 하나는 한 글자다.
    expect(CourseApiClient.isSearchable('🏃'), isFalse);
  });

  test('keeps the anchor points a route was made from', () async {
    final server = _FakeServer({
      'route': [start.toJson(), end.toJson()],
      'distanceMeters': 1520,
      'distanceMarkers': [
        {'km': 1, 'point': end.toJson()},
      ],
    });

    final route = await client(server).generateRoute(const [start, end]);

    expect(route.anchorPoints, const [start, end]);
    expect(route.route, const [start, end]);
    expect(route.distanceMarkers.single.km, 1);
  });

  group('GPS course (D4)', () {
    const recordId = '01a17acc-0000-7000-8000-000000000001';
    const segments = [
      [GpsSourcePoint(37.5894, 127.0167, accuracyM: 5, altitudeM: 31.5, altitudeAccuracyM: 3)],
      [GpsSourcePoint(37.5826, 127.0286)],
    ];
    final sentSegments = [
      [
        {'lat': 37.5894, 'lng': 127.0167, 'accuracyM': 5.0, 'altitudeM': 31.5, 'altitudeAccuracyM': 3.0},
      ],
      [
        {'lat': 37.5826, 'lng': 127.0286, 'accuracyM': null, 'altitudeM': null, 'altitudeAccuracyM': null},
      ],
    ];

    test('previews the route of a run record, keeping what to send on registering', () async {
      final server = _FakeServer({
        'route': [start.toJson(), end.toJson()],
        'distanceMeters': 1520,
        'distanceMarkers': [
          {'km': 1, 'point': end.toJson()},
        ],
      });

      final route = await client(server).previewGpsRoute(recordId: recordId, segments: segments);

      expect(server.request.method, 'POST');
      expect(server.request.path, '/api/v1/courses/gps/route');
      expect(server.request.data, {'sourceRunRecordId': recordId, 'segments': sentSegments});
      expect(route.recordId, recordId);
      expect(route.segments, segments);
      expect(route.route, const [start, end]);
      expect(route.distanceMeters, 1520);
      expect(route.distanceMarkers.single.point, end);
    });

    test('registers with the idempotency key, the record and its segments', () async {
      final server = _FakeServer({
        'courseId': '0b7e2d4a-6c1f-4e8a-9d3b-5f2a7c9e1b61',
        'name': '성북천 달리기',
        'startPoint': start.toJson(),
        'distanceMeters': 1520,
        'expiresAt': '2026-11-25T14:59:59Z',
      });

      final course = await client(server).registerGps(
        idempotencyKey: 'key-2',
        recordId: recordId,
        segments: segments,
        name: '성북천 달리기',
        difficulty: Difficulty.hard,
        tags: {CourseTag.riverside},
      );

      expect(server.request.method, 'POST');
      expect(server.request.path, '/api/v1/courses/gps');
      expect(server.request.headers['Idempotency-Key'], 'key-2');
      expect(server.request.data, {
        'sourceRunRecordId': recordId,
        'segments': sentSegments,
        'name': '성북천 달리기',
        'difficulty': 'HARD',
        'tags': ['RIVERSIDE'],
      });
      expect(course.courseId, '0b7e2d4a-6c1f-4e8a-9d3b-5f2a7c9e1b61');
      expect(course.startPoint, start);
    });

    test('reads a source point the run server sends', () {
      final point = GpsSourcePoint.fromJson(
          {'lat': 37.5894, 'lng': 127, 'accuracyM': 4, 'altitudeM': null, 'altitudeAccuracyM': null});

      expect(point.lat, 37.5894);
      expect(point.lng, 127.0, reason: '정수로 와도 읽는다');
      expect(point.accuracyM, 4.0);
      expect(point.altitudeM, isNull);
    });
  });

  test('tells the run records already used for GPS courses with today\'s quota', () async {
    final server = _FakeServer({
      'custom': {'limit': 1, 'remaining': 0},
      'gps': {'limit': 3, 'remaining': 2},
      'usedRunRecordIds': ['record-1', 'record-2'],
    });

    final quota = await client(server).registrationQuota();

    expect(server.request.path, '/api/v1/courses/registration-quota');
    expect(quota.custom.remaining, 0);
    expect(quota.gps.remaining, 2);
    expect(quota.usedRunRecordIds, ['record-1', 'record-2']);
  });
}
