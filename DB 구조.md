# 와다닥 DB 구조

지금 구현된 DB를 정리한 문서다. 기준은 마이그레이션 파일(각 서브프로젝트의 `src/main/resources/db/migration/`. common은 `BackEnd/libs/common-*`, run은 `BackEnd/modules/run`, 나머지는 `BackEnd/services/core`)이고, 이 문서는 그 결과를 설명한다.

> **마이그레이션을 추가하는 PR에서 이 문서도 같이 고친다.** ERD, 스키마 목록, 테이블 설명을 마이그레이션 결과와 맞춘다([개발 정책 v3](개발%20정책%20v3.md) 6.5·10.5).

## 1. 개요

- PostgreSQL 17 + PostGIS 3.5.
  - 로컬: `BackEnd/compose.yaml`(포트 5433)
  - 팀 공용 서버: core PC의 `deploy/core/compose.yaml`. 서버 PC의 Docker에 따로 뜨고 포트를 열지 않는다. 접속·초기화는 [deploy/README.md](deploy/README.md)의 운영 표를 따른다.
  - `run` 스키마만은 run 서버 PC의 run 전용 DB(`deploy/run/compose.yaml`, PostgreSQL 17, PostGIS 없음)에 있다. run 전용 DB는 아웃박스 · 스케줄 잠금 · 마이그레이션 이력도 run 스키마에 따로 둔다(3.6). 로컬은 한 DB에 모든 스키마가 있다.
  - 서버가 뜰 때 Flyway가 마이그레이션을 적용한다. 공용 서버 DB에는 머지된 마이그레이션이 이미 적용돼 있어서, 머지된 파일을 고치면 체크섬이 어긋나 서버가 뜨지 않는다(개발 정책 6.5).
- 모듈마다 스키마 하나를 쓴다. 다른 모듈의 스키마는 조회·JOIN·FK 모두 하지 않는다(개발 정책 2장·6.1).

| 스키마 | 모듈 | 테이블 |
| --- | --- | --- |
| `member` | member | `members`, `agreements`, `refresh_tokens`, `region_event_backfill` |
| `course` | course | `courses`, `daily_registration_counts`, `registration_requests`, `gps_course_sources`, `completion_elevation_profiles`, `gps_source_completion_receipts`, `course_stats`, `course_daily_stats`, `course_completions`, `course_active_runners`, `course_bookmarks`, `daily_plan_counts`, `planner_pois`, `planner_parse_logs`, `planner_plan_logs`, `processed_events` |
| `ranking` | ranking | `course_ranking_entries`, `distance_run_records`, `course_status_copies`, `member_visibility_copies`, `member_region_history`, `withdrawn_members` |
| `review` | review | `reviews`, `review_photos`, `review_reports`, `course_run_records`, `course_status_copies`, `withdrawn_members` |
| `run` | run | `sessions`, `inputs`, `records`, `deleted_records`, `withdrawn_members`, `course_attempts`, `course_runner_counts`, `ghost_starts`, `ghost_start_playbacks`, `ghost_results`, `free_ghost_starts`, `free_ghost_results`, `ghost_comparisons`, `member_visibility_copies`, `gps_source_links`, `gps_course_status_copies`, `event_publication`, `shedlock`, `flyway_schema_history` |
| `notification` | notification | `device_tokens`, `notification_settings`, `notifications`, `deliveries`, `withdrawn_members` |
| `common` | common | `region`, `event_publication`, `shedlock`, `photo_uploads`, `flyway_schema_history` |

### 공통 규칙 (개발 정책 6장)

- **PK**: 애플리케이션이 만든 UUID v7(`UuidV7.create()`). 예외는 `region`(법정동 코드), `planner_pois`(원본 식별자), `shedlock`(작업 이름), `photo_uploads`(사진 키), `event_publication`(Modulith가 만듦), `flyway_schema_history`(Flyway가 관리)다.
  - 다른 모듈의 행 하나에 정확히 한 행이 대응하는 테이블은 그 모듈의 ID를 PK로 쓴다. 이벤트를 다시 받아도 PK로 한 번만 저장된다(개발 정책 5.4). 예: `course_ranking_entries`·`review.course_run_records`(run 기록 ID), 복사본 테이블(코스·회원 ID)
- **시각**: `TIMESTAMPTZ`에 UTC로 저장한다. 엔티티 테이블은 모두 `created_at`·`updated_at`을 가진다(`BaseEntity`).
- **enum**: Java enum 이름을 `VARCHAR`로 저장하고 `CHECK`로 값을 제한한다.
- **낙관적 락**: 상태 변경 이벤트를 발행하는 테이블(`members`, `courses`)은 `version` 컬럼을 가진다.
- **FK**: 같은 스키마 안에서만 건다. 다른 모듈 ID는 값만 저장하고 인덱스를 만든다.
- **공간**: SRID 4326. 반경 검색은 `geography`, 경로 계산은 `geometry`(개발 정책 6.4).

## 2. ERD

- 실선: 같은 스키마 안의 FK
- 점선: 다른 모듈(스키마)의 ID를 값으로만 저장한 참조. FK 없음
- 모든 엔티티 테이블에 있는 `created_at`·`updated_at`은 생략했다. `common`의 인프라 테이블(`event_publication`, `shedlock`, `photo_uploads`, `flyway_schema_history`)은 다른 테이블과 관계가 없어 3.5에서만 설명한다. run의 같은 인프라 테이블(`run.event_publication`, `run.shedlock`, `run.flyway_schema_history`)은 3.6, 이벤트 처리 기록 `course.processed_events`는 3.2에서만 설명한다.
- `course_ranking_entries.run_record_id`, `course_run_records.run_record_id`, `reviews.source_run_record_id`, `gps_course_sources.run_record_id`, `gps_source_completion_receipts.run_record_id`, `course_completions.run_record_id`는 run 모듈의 러닝 기록 ID다. 아래 `run_records`에 점선으로 연결했다. 다른 스키마이므로 FK는 없다.
- `course_status_copies`·`withdrawn_members`는 ranking과 review에 같은 이름으로 있다. ERD에서는 review 쪽을 `review_` 접두사로 구분했다. notification의 `withdrawn_members`는 `notification_` 접두사로 구분했다. run 스키마 테이블은 모두 `run_` 접두사를 붙였다(예: `run_member_visibility_copies`).

```mermaid
erDiagram
    members ||--o{ agreements : "member_id"
    members ||--o{ refresh_tokens : "member_id"
    members ||--o| region_event_backfill : "member_id"
    courses ||--o{ registration_requests : "course_id"
    courses ||--o| gps_course_sources : "course_id"
    courses ||--o| completion_elevation_profiles : "course_id"
    courses ||--o| course_stats : "course_id"
    courses ||--o{ course_daily_stats : "course_id"
    courses ||--o{ course_completions : "course_id"
    courses ||--o| course_active_runners : "course_id"
    courses ||--o{ course_bookmarks : "course_id"
    members ||..o{ course_bookmarks : "member_id"
    members ||..o{ courses : "creator_id"
    members ||..o{ daily_registration_counts : "member_id"
    members ||..o{ daily_plan_counts : "member_id"
    members ||..o{ registration_requests : "member_id"
    members ||..o{ gps_course_sources : "member_id"
    region ||..o{ members : "region_code"
    region ||..o{ courses : "emd_code, sigungu_code, sido_code"
    courses ||..o{ course_ranking_entries : "course_id"
    members ||..o{ course_ranking_entries : "member_id"
    courses ||..o| course_status_copies : "course_id"
    members ||..o| member_visibility_copies : "member_id"
    members ||..o{ member_region_history : "member_id"
    region ||..o{ member_region_history : "region_code"
    members ||..o| withdrawn_members : "member_id"
    reviews ||--o{ review_photos : "review_id"
    reviews ||..o{ review_reports : "review_id"
    members ||..o{ review_reports : "reporter_member_id"
    courses ||..o{ reviews : "course_id"
    members ||..o{ reviews : "member_id"
    course_run_records ||..o{ reviews : "source_run_record_id"
    courses ||..o{ course_run_records : "course_id"
    members ||..o{ course_run_records : "member_id"
    courses ||..o| review_course_status_copies : "course_id"
    members ||..o| review_withdrawn_members : "member_id"
    members ||..o{ device_tokens : "member_id"
    members ||..o| notification_settings : "member_id"
    members ||..o{ notifications : "member_id"
    notifications ||--o{ deliveries : "notification_id"
    device_tokens ||--o{ deliveries : "device_token_id"
    members ||..o| notification_withdrawn_members : "member_id"

    members {
        uuid id PK
        varchar(20) status "ACTIVE, WITHDRAWN"
        varchar(10) social_provider "KAKAO, APPLE, GOOGLE"
        varchar(255) social_id "소셜 회원번호"
        varchar(10) nickname UK "대소문자 무시 유일"
        varchar(50) bio
        varchar(10) region_code "활동 지역(시·군·구)"
        varchar(30) affiliation
        varchar(100) profile_image_key UK "member/..."
        varchar(20) running_experience
        smallint birth_year "출생연도"
        smallint height_cm
        smallint weight_kg
        varchar(10) gender "MALE, FEMALE"
        boolean info_public
        boolean profile_searchable
        timestamptz withdrawn_at
        timestamptz nickname_changed_at "닉네임 마지막 변경"
        bigint version
    }
    agreements {
        uuid id PK
        uuid member_id FK
        varchar(30) type "약관 항목"
        varchar(20) version "약관 버전"
        boolean agreed
    }
    refresh_tokens {
        uuid id PK
        varchar(64) token_hash UK "SHA-256"
        uuid member_id FK
        timestamptz expires_at
    }
    region_event_backfill {
        uuid member_id PK,FK
    }
    courses {
        uuid id PK
        uuid creator_id "member ID"
        varchar(10) course_type "CUSTOM, GPS"
        varchar(50) name
        varchar(50) name_key "활성 코스끼리 유일"
        varchar(10) difficulty "EASY, MEDIUM, HARD"
        varchar(20)[] tags
        geometry route "LineString"
        integer distance_meters
        geography start_point "Point"
        varchar(10) emd_code
        varchar(10) sigungu_code
        varchar(10) sido_code
        varchar(10) status "ACTIVE, HIDDEN, DELETED"
        varchar(20) status_reason "EXPIRED, USER_DELETED"
        timestamptz hidden_at
        timestamptz expires_at
        bigint version
    }
    daily_registration_counts {
        uuid id PK
        uuid member_id "member ID"
        date registration_date "Asia/Seoul"
        varchar(10) course_type
        integer registered_count
    }
    daily_plan_counts {
        uuid id PK
        uuid member_id "member ID"
        date plan_date "Asia/Seoul"
        varchar(10) kind "PLAN, PARSE"
        integer plan_count
    }
    registration_requests {
        uuid id PK
        uuid member_id "member ID"
        uuid idempotency_key
        uuid course_id FK
    }
    gps_course_sources {
        uuid course_id PK "FK"
        uuid run_record_id UK "run 기록 ID"
        uuid member_id "member ID"
        text source_segments_json "원본 경로 조각"
        text completion_snapshot_json "GpsCourseRegisteredEvent 자료"
        text elevation_profile_json "고도 프로필"
    }
    completion_elevation_profiles {
        uuid course_id PK "FK"
        text profile_json "완주로 만든 고도 프로필"
    }
    course_stats {
        uuid course_id PK "FK"
        integer challenge_count "도전 수"
        integer completion_count
        bigint completion_seconds "완주 소요시간 합"
        bigint view_count
        integer rating_sum
        integer review_count
    }
    course_daily_stats {
        uuid id PK
        uuid course_id FK
        date stat_date "Asia/Seoul"
        integer challenge_count "시작한 날"
        integer view_count
        integer rating_sum "리뷰 작성일"
        integer review_count "리뷰 작성일"
    }
    course_completions {
        uuid run_record_id PK "run 기록 ID"
        uuid course_id FK
        timestamptz completed_at "완주 시각"
        timestamptz deleted_at "기록 삭제"
    }
    course_active_runners {
        uuid course_id PK "FK"
        integer active_count
        bigint source_version "run version"
    }
    course_bookmarks {
        uuid member_id PK "member ID"
        uuid course_id PK "FK"
        timestamptz created_at "저장 시각"
    }
    planner_pois {
        varchar(40) source_id PK "sbiz: 또는 toilet: + 원본 번호"
        varchar(20) kind "CONVENIENCE, TOILET"
        geography location "Point"
        varchar(7) base_month "원본 기준 월"
    }
    planner_parse_logs {
        uuid id PK
        varchar(64) member_hash "sha256(회원 ID)"
        text sentence "문장 원문"
        jsonb jev_answers "Jev 답, 못 썼으면 null"
        jsonb form "돌려준 폼"
        integer elapsed_ms "채우기 시간"
    }
    planner_plan_logs {
        uuid id PK
        varchar(64) member_hash "sha256(회원 ID)"
        uuid parse_log_id FK "10분 안 마지막 채우기"
        jsonb form "보낸 폼"
        integer target_meters "목표 거리"
        integer candidate_count "후보 수 0~3"
        varchar(20) reason "후보가 없을 때 사유"
        jsonb candidates "후보 경로 점과 지표 전부"
        integer place_ms
        integer route_ms
        integer select_ms
        integer generated_count "만든 경로 수"
        integer passed_count "조건 통과 경로 수"
        jsonb paths "만든 경로 전부"
        uuid registered_course_id "후보로 등록한 코스"
        integer registered_rank
        timestamptz registered_at
    }
    planner_parse_logs ||..o{ planner_plan_logs : "parse_log_id"
    course_ranking_entries {
        uuid run_record_id PK "run 기록 ID"
        uuid course_id "course ID"
        uuid member_id "member ID"
        integer course_elapsed_seconds "정수 초"
        integer course_distance_meters
        timestamptz completed_at
        timestamptz registered_at "기간 기준"
        boolean deleted
    }
    course_status_copies {
        uuid course_id PK "course ID"
        varchar(10) status "HIDDEN, DELETED"
        bigint source_version
    }
    member_visibility_copies {
        uuid member_id PK "member ID"
        boolean visible
        bigint source_version
    }
    member_region_history {
        uuid member_id PK "member ID"
        bigint source_version PK
        varchar(10) region_code "활동 지역(시·군·구)"
        timestamptz effective_from "들어가는 첫 주 월요일"
    }
    withdrawn_members {
        uuid member_id PK "member ID"
        timestamptz withdrawn_at
    }
    reviews {
        uuid id PK
        uuid course_id "course ID"
        uuid member_id "member ID"
        uuid source_run_record_id "run 기록 ID"
        integer rating "1~5"
        integer safety_rating "1~5"
        integer road_rating "1~5"
        integer lighting_rating "1~5"
        integer amenity_rating "1~5"
        varchar(200) content "선택"
        varchar_array tags "NIGHT_VIEW, FEW_SIGNALS, GOOD_SURFACE, CROWDED"
        integer best_progress_percent "0~100"
    }
    review_photos {
        uuid id PK
        uuid review_id FK
        varchar(100) photo_key UK "review/..."
        integer display_order "0~4"
    }
    review_reports {
        uuid id PK
        uuid review_id "FK 없음(지워져도 남김)"
        uuid reporter_member_id "member ID"
        varchar(20) reason "ADVERTISING, ABUSE, PRIVACY, IRRELEVANT, OTHER"
        varchar(100) detail "선택"
        uuid course_id "신고 때 리뷰 복사본"
        uuid review_member_id "신고 때 리뷰 복사본"
        integer review_rating "신고 때 리뷰 복사본"
        varchar(200) review_content "신고 때 리뷰 복사본"
        timestamptz review_created_at "신고 때 리뷰 복사본"
        varchar(10) status "PENDING, DELETED, DISMISSED"
        varchar(200) memo "처리 메모, 선택"
        timestamptz handled_at "처리 시각"
    }
    course_run_records {
        uuid run_record_id PK "run 기록 ID"
        uuid course_id "course ID"
        uuid member_id "member ID"
        boolean review_eligible
        boolean completed
        integer progress_percent "0~100"
        integer course_distance_meters
        integer course_elapsed_seconds
        timestamptz ended_at
        boolean deleted
    }
    review_course_status_copies {
        uuid course_id PK "course ID"
        varchar(10) status "HIDDEN, DELETED"
        bigint source_version
    }
    review_withdrawn_members {
        uuid member_id PK "member ID"
        timestamptz withdrawn_at
    }
    region {
        varchar(10) code PK "법정동 코드"
        varchar(15) level "SIDO, SIGUNGU, EUPMYEONDONG"
        varchar(40) name
        varchar(100) full_name
        geometry boundary "MultiPolygon"
    }
    members ||..o{ run_sessions : "member_id"
    run_sessions ||--o{ run_inputs : "session_id"
    run_sessions ||--o| run_records : "id"
    members ||..o{ run_deleted_records : "member_id"
    members ||..o| run_withdrawn_members : "member_id"
    members ||..o{ run_course_attempts : "member_id"
    courses ||..o{ run_course_attempts : "course_id"
    courses ||..o| run_course_runner_counts : "course_id"
    run_records ||..o| course_ranking_entries : "run_record_id"
    run_records ||..o| course_run_records : "run_record_id"
    run_records ||..o| distance_run_records : "run_record_id"
    run_records ||..o| gps_course_sources : "run_record_id"
    run_records ||..o| course_completions : "run_record_id"
    members ||..o{ distance_run_records : "member_id"
    run_course_attempts ||--o| run_ghost_starts : "session_id"
    run_ghost_starts ||--o| run_ghost_start_playbacks : "session_id"
    run_ghost_starts ||--o| run_ghost_results : "session_id"
    run_sessions ||--o| run_free_ghost_starts : "session_id"
    run_free_ghost_starts ||--o| run_free_ghost_results : "session_id"
    run_ghost_starts ||--o| run_ghost_comparisons : "registered_session_id"
    run_free_ghost_starts ||--o| run_ghost_comparisons : "free_session_id"
    members ||..o{ run_free_ghost_starts : "member_id"
    members ||..o{ run_ghost_comparisons : "member_id"
    members ||..o| run_member_visibility_copies : "member_id"
    courses ||..o| run_gps_source_links : "course_id"
    members ||..o{ run_gps_source_links : "member_id"
    courses ||..o| run_gps_course_status_copies : "course_id"
    run_records ||..o| gps_source_completion_receipts : "run_record_id"
    members ||..o{ gps_source_completion_receipts : "member_id"
    run_sessions {
        UUID id PK
        UUID member_id
        TIMESTAMPTZ started_at
        BIGINT final_seq
        VARCHAR processing
        VARCHAR failure
    }
    run_inputs {
        UUID session_id PK,FK
        BIGINT stream_seq PK
        TEXT payload
    }
    run_records {
        UUID id PK,FK
        TIMESTAMPTZ registered_at
        TEXT result_json
        TEXT summary_json
        BOOLEAN registration_published
    }
    run_deleted_records {
        UUID id PK
        UUID member_id
        TIMESTAMPTZ deleted_at
    }
    run_withdrawn_members {
        UUID member_id PK
        TIMESTAMPTZ withdrawn_at
    }
    run_course_attempts {
        UUID session_id PK "세션 ID (sessions FK 없음)"
        UUID member_id
        UUID course_id
        VARCHAR course_name
        BIGINT course_version
        TEXT route_json
        INTEGER total_distance_meters
        TIMESTAMPTZ started_at
        TIMESTAMPTZ started_event_at
        TIMESTAMPTZ released_at
        VARCHAR release_reason
        BOOLEAN has_elevation_profile
    }
    run_course_runner_counts {
        UUID course_id PK
        BIGINT version
    }
    run_ghost_starts {
        UUID session_id PK,FK
        UUID source_record_id "상대 기록 ID (FK 없음)"
        TIMESTAMPTZ started_at
        TIMESTAMPTZ approved_at
        TIMESTAMPTZ course_validated_at
        VARCHAR approval_version
        VARCHAR playback_version
        VARCHAR source_policy_version
        VARCHAR source_calculation_version
        BIGINT source_elapsed_seconds
        BIGINT source_duration_ms
        VARCHAR public_period "null=내 기록, ALL/MONTH/WEEK=공개"
        BIGINT source_course_version
    }
    run_ghost_start_playbacks {
        UUID session_id PK,FK
        TEXT playback_json
    }
    run_ghost_results {
        UUID session_id PK,FK
        TIMESTAMPTZ finalized_at
        TEXT result_json
    }
    run_free_ghost_starts {
        UUID session_id PK,FK
        UUID member_id
        VARCHAR reference_hash
        TEXT approval_json
    }
    run_free_ghost_results {
        UUID session_id PK,FK
        TIMESTAMPTZ finalized_at
        TEXT result_json
    }
    run_ghost_comparisons {
        UUID session_id PK
        UUID registered_session_id FK,UK
        UUID free_session_id FK,UK
        UUID member_id
        TEXT context_json
        TEXT result_json
    }
    run_member_visibility_copies {
        UUID member_id PK
        BOOLEAN visible
        BIGINT source_version
    }
    run_gps_source_links {
        UUID source_record_id PK "원본 기록 ID (FK 없음)"
        UUID course_id UK
        UUID member_id
        UUID registration_event_id
        TEXT snapshot_json
        VARCHAR status "PENDING, LINKED, REJECTED, REMOVED"
        VARCHAR failure
        TEXT performance_json
        TIMESTAMPTZ registered_at
        TIMESTAMPTZ completed_at
        BIGINT course_elapsed_seconds
        BIGINT elapsed_ms
        TIMESTAMPTZ linked_at
    }
    run_gps_course_status_copies {
        UUID course_id PK
        VARCHAR status
        BIGINT source_version
    }
    gps_source_completion_receipts {
        uuid run_record_id PK "run 기록 ID"
        uuid course_id
        uuid member_id
        bigint course_elapsed_seconds
        boolean applied
        boolean removed
    }
    distance_run_records {
        UUID run_record_id PK
        UUID member_id
        DOUBLE distance_meters
        TIMESTAMPTZ registered_at
        BOOLEAN deleted
    }
    device_tokens {
        uuid id PK
        uuid member_id
        varchar(1024) token UK "FCM 등록 토큰"
        varchar(10) platform "ANDROID, IOS"
    }
    notification_settings {
        uuid member_id PK
        boolean course_expiring_soon
    }
    notifications {
        uuid id PK
        uuid member_id
        varchar(40) kind "COURSE_EXPIRING_SOON"
        varchar(200) dedupe_key "kind와 함께 UK"
        varchar(100) title
        varchar(300) body
        jsonb data "FCM data"
        timestamptz send_until
        timestamptz read_at "알림함 읽음"
    }
    deliveries {
        uuid notification_id PK,FK
        uuid device_token_id PK,FK
        varchar(10) status "PENDING, SENT, FAILED, EXPIRED"
        smallint attempts
        timestamptz next_attempt_at
        varchar(200) last_error
        timestamptz sent_at
    }
    notification_withdrawn_members {
        uuid member_id PK
        timestamptz withdrawn_at
    }
```

## 3. 테이블

표의 NULL 칸에 O가 있으면 NULL을 허용한다. 비어 있으면 `NOT NULL`이다.

### 3.1 member

#### `member.members` — 회원

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `status` | `VARCHAR(20)` | | `ACTIVE`, `WITHDRAWN` |
| `social_provider` | `VARCHAR(10)` | | `KAKAO`, `APPLE`, `GOOGLE` |
| `social_id` | `VARCHAR(255)` | O | 소셜 회원번호. 카카오는 회원번호, Apple·Google은 ID 토큰의 `sub`. 탈퇴하면 비운다 |
| `nickname` | `VARCHAR(10)` | O | 2~10자 한글·영문·숫자. 탈퇴하면 비운다 |
| `bio` | `VARCHAR(50)` | O | 한 줄 소개 |
| `region_code` | `VARCHAR(10)` | | 활동 지역(시·군·구) 법정동 코드. FK가 없어 가입할 때 `common.region`의 시·군·구인지 확인한다 |
| `affiliation` | `VARCHAR(30)` | O | 소속(학교·회사·크루) |
| `profile_image_key` | `VARCHAR(100)` | O | 프로필 사진의 저장소 키. `member/`로 시작한다(개발 정책 7장 사진 업로드). 사진이 없으면 NULL. 탈퇴하면 비우고 파일도 지운다 |
| `running_experience` | `VARCHAR(20)` | | `BEGINNER`, `MONTHS_6`, `YEAR_1`, `YEAR_3` |
| `birth_year` | `SMALLINT` | O | 출생연도. 서버가 올해(Asia/Seoul) − 100 ~ 올해 − 15만 받는다(정책 공통 9, MEMBER-009) |
| `height_cm` | `SMALLINT` | O | 키(cm). 100~250 |
| `weight_kg` | `SMALLINT` | O | 체중(kg). 20~300 |
| `gender` | `VARCHAR(10)` | O | `MALE`, `FEMALE` |
| `info_public` | `BOOLEAN` | | 정보 공개. 기본 `true` |
| `profile_searchable` | `BOOLEAN` | | 프로필 검색 허용. 기본 `true` |
| `nickname_changed_at` | `TIMESTAMPTZ` | O | 닉네임을 마지막으로 바꾼 시각. 바꾼 날(Asia/Seoul)부터 30일 뒤 00:00에 다시 바꿀 수 있다(MEMBER-010). 가입 때 정한 닉네임은 바꾼 것으로 치지 않아 NULL이다 |
| `withdrawn_at` | `TIMESTAMPTZ` | O | 탈퇴 시각 |
| `version` | `BIGINT` | | 낙관적 락 |

- `members_social_uk`: `UNIQUE (social_provider, social_id)`. 로그인할 때 소셜 계정으로 회원을 찾는다.
- `members_nickname_uk`: `UNIQUE (lower(nickname))`. 대소문자만 다른 닉네임도 중복으로 본다.
- `members_profile_image_key_uk`: `UNIQUE (profile_image_key)`. 사진 주소에 키가 보이므로, 남의 키를 가져다 쓰면 그 회원이 사진을 바꾸거나 탈퇴할 때 원래 파일이 지워진다. 그래서 키 하나는 회원 하나만 쓴다(MEMBER-008).
- `members_body_info_ck`: 신체 정보(`birth_year`·`height_cm`·`weight_kg`·`gender`)는 네 값이 모두 있거나 모두 NULL이다. 신체 정보 동의(`BODY_INFO`)를 끄거나 탈퇴하면 모두 비운다.
- `info_public`·`profile_searchable`은 MY 설정(F4) `PUT /api/v1/members/me/settings`로 바꾼다. `info_public`이 바뀌면 그때의 `version`을 실어 `MemberVisibilityChangedEvent`를 발행한다. 바꾸는 동안 회원 행을 잠가(`SELECT … FOR UPDATE`) 버전 순서대로 이벤트가 나간다.
- 프로필(닉네임·소개·활동 지역·소속·러닝 경력·사진·신체 정보)은 MY 프로필 편집(F6) `PUT /api/v1/members/me`로 바꾼다. 활동 지역이 바뀌면 `MemberRegionChangedEvent`(이전 지역·`version` 포함)를 발행하고, 바꾸거나 지운 예전 사진 파일은 커밋 뒤 지운다. 신체 정보 동의를 켜거나 끄면 `agreements`에 `BODY_INFO` 행을 한 줄 더 쌓는다.
- 탈퇴 처리는 아직 없다.

#### `member.agreements` — 약관 동의 이력

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | FK → `members.id` |
| `type` | `VARCHAR(30)` | | `OVER_14`(만 14세 이상), `SERVICE_TERMS`(서비스 이용약관), `PRIVACY_POLICY`(개인정보 수집·이용), `LOCATION_TERMS`(위치기반서비스 이용약관), `PROFILE_INFO`(프로필 정보), `BODY_INFO`(신체 정보 수집 및 이용, 선택) |
| `version` | `VARCHAR(20)` | | 동의한 약관 버전. 현재 버전은 `AgreementType`에 있다 |
| `agreed` | `BOOLEAN` | | 동의 여부 |
| `created_at` | `TIMESTAMPTZ` | | 동의 시각 |

- 행을 쌓기만 하고 고치지 않는다. 회원·항목별 현재 상태는 그 회원·항목의 마지막 행이다.
- 가입하면 필수 5개 항목이 현재 버전, `agreed = true`로 한 줄씩 생긴다. 선택 항목 `BODY_INFO`는 가입할 때 고른 값으로 한 줄 생기고, 프로필 편집에서 바꿀 때마다 한 줄 더 쌓인다. 이 항목이 생기기 전에 가입한 회원은 `BODY_INFO` 행이 없고, 없으면 동의하지 않은 것이다.
- 약관 내용을 바꾸면 `AgreementType`의 버전을 올린다. 앱의 약관 본문(`TermsDoc`) 버전도 함께 올린다.
- 탈퇴하면 그 회원의 행을 모두 지운다(2026-11-02 사용자 결정).
- `agreements_member_id_idx`: `(member_id)`

#### `member.refresh_tokens` — 리프레시 토큰

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `token_hash` | `VARCHAR(64)` | | 토큰 원문의 SHA-256(hex). 원문은 저장하지 않는다 |
| `member_id` | `UUID` | | FK → `members.id` |
| `expires_at` | `TIMESTAMPTZ` | | 발급 후 7일 |

- `refresh_tokens_uk`: `UNIQUE (token_hash)`. 갱신·로그아웃 때 해시로 찾는다.
- `refresh_tokens_member_id_idx`: `(member_id)`
- 토큰은 한 번만 쓴다. 갱신하면 그 행을 지우고 새 행을 만들고, 로그아웃하면 지운다.
- 만료된 행을 지우는 배치는 아직 없다.

#### `member.region_event_backfill` — 활동 지역 이벤트 다시 보내기

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK, FK → `members.id` |

- ranking이 회원 지역 이력(`ranking.member_region_history`)을 받기 전에 가입한 회원이다. 이 표를 만든 마이그레이션이 그때의 활동 회원을 모두 넣었다.
- 서버가 뜰 때 회원마다 가입 때 지역으로 `MemberRegionChangedEvent`를 보내고(이전 지역 없음, 시각은 가입 시각) 행을 지운다(`RegionEventBackfill`). 새로 가입하는 회원은 가입할 때 이벤트를 보내므로 여기에 들어가지 않는다.

### 3.2 course

#### `course.courses` — 코스

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `creator_id` | `UUID` | | 등록한 회원 ID(member 모듈, FK 없음) |
| `course_type` | `VARCHAR(10)` | | `CUSTOM`(지도에 입력점을 찍어 만든 코스), `GPS`(달린 기록으로 만든 코스) |
| `name` | `VARCHAR(50)` | | 표시용 이름. NFC 정규화, 앞뒤 공백 제거, 연속 공백은 한 칸 |
| `name_key` | `VARCHAR(50)` | | 중복 비교용 이름. NFC 정규화, 공백 전부 제거, 소문자. `한강 러닝`과 `한강러닝`은 같은 키 |
| `difficulty` | `VARCHAR(10)` | | `EASY`, `MEDIUM`, `HARD` |
| `tags` | `VARCHAR(20)[]` | | 코스 특징. 기본 `{}`. `FLAT`, `UPHILL`, `SHADE`, `RIVERSIDE`, `NIGHT_LIGHT`, `RESTROOM`, `CONVENIENCE_STORE`, `TRACK` |
| `route` | `geometry(LineString, 4326)` | | 기준 경로. 좌표 순서가 코스 방향이다(첫 점 출발, 마지막 점 도착) |
| `distance_meters` | `INTEGER` | | 경로 길이(m). 0보다 크다 |
| `start_point` | `geography(Point, 4326)` | | 출발점(`route`의 첫 점). 반경 검색용 |
| `emd_code` | `VARCHAR(10)` | | 출발점의 읍·면·동 법정동 코드 |
| `sigungu_code` | `VARCHAR(10)` | | 출발점의 시·군·구 코드 |
| `sido_code` | `VARCHAR(10)` | | 출발점의 시·도 코드 |
| `status` | `VARCHAR(10)` | | `ACTIVE` → `HIDDEN` → `DELETED`. 한 방향으로만 바뀐다 |
| `status_reason` | `VARCHAR(20)` | O | `EXPIRED`, `USER_DELETED` |
| `hidden_at` | `TIMESTAMPTZ` | O | 숨긴 시각 |
| `expires_at` | `TIMESTAMPTZ` | | 만료 시각. 등록일 포함 30일째 23:59:59(Asia/Seoul) |
| `version` | `BIGINT` | | 낙관적 락 |

- `courses_status_reason_ck`: `ACTIVE`면 `status_reason`·`hidden_at`이 모두 NULL이고, 그 밖의 상태면 둘 다 값이 있다.
- 지역 코드 3개는 시·도, 시·군·구 단위로 집계할 때 `common.region`을 JOIN하지 않으려고 모두 저장한다.
- 코스 검색(G1)은 검색어를 `name_key`와 같은 방식으로 바꿔 `strpos(name_key, 검색어 키) > 0`인 활성 코스를 찾는다. 부분 문자열이라 인덱스를 쓰지 않고 활성 코스를 모두 본다. 활성 코스가 많아져 느려지면 `pg_trgm` GIN 인덱스를 검토한다.
- 인덱스. `creator_id`를 빼면 모두 활성 코스만 대상으로 하는 부분 인덱스다(개발 정책 6.2).

| 인덱스 | 대상 | 조건 | 용도 |
| --- | --- | --- | --- |
| `courses_creator_id_idx` | `creator_id` | | 회원이 등록한 코스 |
| `courses_name_key_uk` | `name_key` (UNIQUE) | `ACTIVE` | 이름 중복 검사 |
| `courses_start_point_gix` | `start_point` (GiST) | `ACTIVE` | 반경 검색, 지도 범위 안 코스(A2·A5)·지역별 코스 수(A4)·코스 목록(A2·A6) |
| `courses_created_at_idx` | `created_at DESC, id DESC` | `ACTIVE` | 코스 목록 최신순(A2·A6), 지도 범위 안 코스 순서(A5) |
| `courses_route_gix` | `route` (GiST) | `ACTIVE` | 유사 코스 후보 찾기 |
| `courses_tags_gin` | `tags` (GIN) | `ACTIVE` | 태그를 모두 가진 코스 조회 |
| `courses_emd_code_idx`, `courses_sigungu_code_idx`, `courses_sido_code_idx` | 지역 코드 | `ACTIVE` | 지역별 조회 |
| `courses_expires_at_idx` | `expires_at` | `ACTIVE` | 만료 배치 |
| `courses_hidden_at_idx` | `hidden_at` | `HIDDEN` | 숨긴 지 24시간 지난 코스 삭제 배치 |

- 사용자 지정(`CUSTOM`)과 GPS 주행 등록(`GPS`)이 행을 만든다. GPS 코스의 `route`는 러닝 기록 경로 조각을 잇고 점을 줄인 경로이고, 원본은 `gps_course_sources`에 있다. 만료 배치는 1분마다 만료된 코스를 `HIDDEN`(`EXPIRED`)으로, 숨긴 지 24시간 지난 코스를 `DELETED`로 바꾼다. 등록자 삭제(B7)는 바로 `HIDDEN`(`USER_DELETED`)으로 바꾸고, `DELETED`는 같은 배치가 바꾼다.

#### `course.daily_registration_counts` — 일일 등록 수

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `registration_date` | `DATE` | | 등록 날짜(Asia/Seoul) |
| `course_type` | `VARCHAR(10)` | | `CUSTOM`, `GPS` |
| `registered_count` | `INTEGER` | | 그날 성공한 등록 수. 0 이상 |

- `daily_registration_counts_uk`: `UNIQUE (member_id, registration_date, course_type)`
- 하루 한도는 `CUSTOM` 1개, `GPS` 3개다. 성공한 등록만 센다.
- 그날 첫 등록이면 0건 행을 `INSERT … ON CONFLICT DO NOTHING`으로 만들고, 행을 잠근 뒤 1을 더한다. 같은 회원의 동시 등록이 함께 한도를 넘지 않는다.

#### `course.daily_plan_counts` — 자동 생성 요청 수

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `plan_date` | `DATE` | | 요청 날짜(Asia/Seoul) |
| `kind` | `VARCHAR(10)` | | `PLAN`(코스 자동 생성), `PARSE`(조건 자동 채우기) |
| `plan_count` | `INTEGER` | | 그날 센 요청 수. 0 이상 |

- `daily_plan_counts_uk`: `UNIQUE (member_id, plan_date, kind)`
- 하루 한도는 `PLAN` 500회, `PARSE` 500회다(정책 문서 B3 `자동 생성` B3-A05). 날짜가 바뀌면 새 행이라 Asia/Seoul 00:00에 다시 센다.
- 요청 전에 `INSERT … ON CONFLICT DO UPDATE SET plan_count = plan_count + 1 WHERE plan_count < 한도 RETURNING plan_count` 한 문장으로 1을 더한다. 행이 나오지 않으면 한도에 닿은 것이다. 한 문장이라 같은 회원의 동시 요청도 한도를 넘지 않는다.
- 세지 않는 요청(장소를 못 찾았거나 너무 멀거나 출발지 지역을 확인하지 못해 길을 찾지 않은 요청, 서버 장애)은 끝난 뒤 1을 뺀다. 0 아래로 내려가지 않는다.

#### `course.registration_requests` — 등록 멱등 키

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `idempotency_key` | `UUID` | | 앱이 등록 시도마다 만드는 키(`Idempotency-Key` 헤더) |
| `course_id` | `UUID` | | FK → `courses.id`. 그 키로 만든 코스 |

- `registration_requests_uk`: `UNIQUE (member_id, idempotency_key)`. 같은 키로 다시 요청하면 새로 만들지 않고 이 코스를 돌려준다.
- `registration_requests_created_at_idx`: `(created_at)`. 24시간 지난 행을 지우는 데 쓴다.
- 24시간 지난 행을 지우는 배치는 아직 없다.

#### `course.gps_course_sources` — GPS 코스 출처

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `course_id` | `UUID` | | PK, FK → `courses.id`. GPS 주행 등록 코스 |
| `run_record_id` | `UUID` | | 코스로 만든 러닝 기록 ID(run 모듈, FK 없음) |
| `member_id` | `UUID` | | 등록한 회원 ID(member 모듈, FK 없음) |
| `source_segments_json` | `TEXT` | | 앱이 보낸 원본 경로 조각(course-source `segments`) JSON. 점마다 위도·경도·정확도·고도·고도 정확도 |
| `elevation_profile_json` | `TEXT` | O | 고도 프로필(B1-03) JSON. 누적 상승 `gainMeters`와 코스를 거리로 18칸 나눈 칸마다의 평균 고도 `samplesMeters`. 등록 때 `source_segments_json`으로 한 번 만들고, 고도가 부족하면 JSON `null`이다. 이 열을 넣기 전(2026-11-04)에 등록한 코스는 NULL이고 서버가 켜질 때 채운다. JSON `null`인 코스는 완주로 만든 프로필을 `completion_elevation_profiles`에 둔다 |

- `gps_course_sources_run_record_uk`: `UNIQUE (run_record_id)`. 같은 러닝 기록은 한 번만 코스로 만든다(`COURSE-010`). 코스 행은 지워져도 `DELETED`로 남으므로 이 행도 지우지 않아, 코스가 지워지거나 만료돼도 그 기록은 다시 쓰지 않는다.
- `gps_course_sources_member_id_idx`: `(member_id)`. 등록 한도 API의 `usedRunRecordIds`(B6·결과 화면 `이미 등록됨`)
- `courses.route`는 점을 줄인 경로라 고도를 다시 만들 수 없다. 원본은 고도 프로필을 만들 때 쓰고 화면에는 쓰지 않는다. 크기가 커서 `courses`와 따로 둔다. 기준은 정책 문서 제4부 4.1 `B1-03 고도 프로필`이다.

#### `course.completion_elevation_profiles` — 완주로 만든 고도 프로필

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `course_id` | `UUID` | | PK, FK → `courses.id` |
| `profile_json` | `TEXT` | | 고도 프로필(B1-03) JSON. `gps_course_sources.elevation_profile_json`과 같은 모양(`gainMeters`, `samplesMeters` 18개) |
| `created_at` | `TIMESTAMPTZ` | | 만든 시각 |

- 사용자 지정 코스와 등록 기록에 고도가 부족했던 GPS 코스(`elevation_profile_json`이 JSON `null`)는 run이 보낸 완주 경로(`CourseRunTrackEvent`) 중 고도가 충분한 첫 완주로 한 번 만든다(2026-11-10). 공개 중인 코스만 만들고, 코스 하나에 한 줄이라 늦게 온 완주는 버린다(`ON CONFLICT DO NOTHING`). 행을 고치지 않아 `updated_at`이 없다.
- 경로는 저장하지 않는다. 코스 상세(B1)는 `gps_course_sources`의 프로필을 먼저 보고, 없으면 이 표를 본다. 둘 중 하나라도 있으면 `CourseApi.getRouteForRun`의 `hasElevationProfile`이 true라 run이 완주 경로를 더 보내지 않는다.
- 코스가 `DELETED`가 돼도 `gps_course_sources`처럼 지우지 않는다. 기준은 정책 문서 제4부 4.1 `B1-03 고도 프로필`이다.

#### `course.course_stats` — 코스 누적 통계

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `course_id` | `UUID` | | PK, FK → `courses.id` |
| `challenge_count` | `INTEGER` | | 도전 수(코스 러닝을 실제로 시작한 세션 수). 인기순 1차 기준(FIL-01). 기본 0 |
| `completion_count` | `INTEGER` | | 서버가 확정한 완주 수. 기본 0 |
| `completion_seconds` | `BIGINT` | | 그 완주들의 코스 총 소요시간 합(초). 기본 0 |
| `view_count` | `BIGINT` | | 코스 상세(B1) 조회 수. 인기순 2차 기준(FIL-01). 기본 0 |
| `rating_sum` | `INTEGER` | | 리뷰 전체 별점 합. 기본 0 |
| `review_count` | `INTEGER` | | 리뷰 수. 기본 0 |

- 행은 첫 증감 때 `INSERT … ON CONFLICT DO UPDATE SET x = x + EXCLUDED.x`로 만든다. 행이 없는 코스는 모두 0이다.
- 평균 페이스 = `completion_seconds ÷ completion_count ÷ 코스 거리(km)`, 초/km 정수로 반올림. 정책 용어의 코스 완주 페이스(`코스 총 소요시간 ÷ 코스 전체 거리`)의 평균과 같다. 경로는 바꿀 수 없어(정책 B7) 거리 합계는 두지 않는다.
- 평점 = `rating_sum ÷ review_count`, 소수 첫째 자리 반올림(리뷰 API와 같은 계산). 리뷰가 없으면 NULL. 목록 · 지도가 `LEFT JOIN`해 평점순 · 최소 평점에 쓴다.
- 받는 이벤트(개발 정책 5.6): `CourseRunStartedEvent`(도전 수 +1), `RunSessionEndedEvent`(코스 완주 +1), `RunRecordDeletedEvent`(코스 기록이면 도전 수 −1, 완주 기록이면 완주 −1), `ReviewCreatedEvent` · `ReviewUpdatedEvent` · `ReviewDeletedEvent`(평점 합 · 리뷰 수). 조회 수는 상세 API가 센다.
- 공개 중(`ACTIVE`)인 코스만 바뀐다. 증감 전에 코스 행을 `FOR SHARE`로 잠가 상태를 본다. 코스가 `DELETED`가 되면 같은 트랜잭션에서 행을 지운다(개발 정책 6.2).
- 인기순은 `challenge_count` → `view_count` → `review_count` 내림차순, 그다음 최신순(`courses.created_at DESC, id DESC`)이다(정책 문서 4.1 `FIL-01 인기순 · 실시간순`). 행이 없거나 0 아래인 값은 0으로 읽는다.
- 도전 수 열은 2026-10-20에 더했다. 그 전에 시작한 코스 기록(시작 이벤트를 세지 않은 기록)을 지우면 0 아래로 내려갈 수 있다.
- 이 테이블을 만든 때(2026-10-19) 전에 쓴 리뷰는 들어 있지 않다(정책 문서 4.1 `F11 코스 통계`). 그 리뷰를 지우면 `rating_sum` · `review_count`가 0 아래로 내려갈 수 있고, 리뷰 수가 0 이하면 평점은 NULL이다.

#### `course.course_daily_stats` — 코스 일별 통계

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `course_id` | `UUID` | | FK → `courses.id` |
| `stat_date` | `DATE` | | 날짜(Asia/Seoul) |
| `challenge_count` | `INTEGER` | | 그날 시작한 코스 러닝 수. 기록을 지우면 시작한 날(`RunRecordDeletedEvent.startedAt`) 행에서 뺀다. 기본 0 |
| `view_count` | `INTEGER` | | 그날 조회 수. 기본 0 |
| `rating_sum` | `INTEGER` | | 그날 작성된 리뷰의 별점 합. 기본 0 |
| `review_count` | `INTEGER` | | 그날 작성된 리뷰 수. 기본 0 |

- `course_daily_stats_uk`: `UNIQUE (course_id, stat_date)`.
- 기간 인기순(FIL-09)이 고른 기간(두 날짜 포함)의 `challenge_count` · `view_count` · `review_count` 합으로 정렬한다. 코스마다 `course_daily_stats_uk`로 그 기간 행만 더한다. 그 기간에 세 수가 모두 0인 코스(행이 없거나 더하고 빼서 0)는 지도 · 지역별 코스 수 · 목록에서 뺀다(2026-11-03). 다만 그 기간에 등록한 코스(`courses.created_at`의 Asia/Seoul 날짜)는 0이어도 남는다(2026-11-04). 리뷰 수정 · 삭제도 작성일(`createdAt`) 행을 바꾼다(개발 정책 5.6).
- 평점순에는 기간을 쓰지 않아(정책 문서 4.1) `rating_sum`은 지금 읽는 곳이 없지만 계속 쌓는다.
- 증감 · 삭제 규칙은 `course_stats`와 같다.

#### `course.course_completions` — 코스 완주

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `run_record_id` | `UUID` | | PK. run 모듈의 러닝 기록 ID(FK 없음) |
| `course_id` | `UUID` | | FK → `courses.id` |
| `completed_at` | `TIMESTAMPTZ` | ✓ | 서버가 확정한 완주 시각. 기록 삭제를 먼저 받은 줄은 비어 있다 |
| `deleted_at` | `TIMESTAMPTZ` | ✓ | 기록을 지운 시각. 지운 줄은 남긴다 |

- 완주 한 건마다 한 줄. G4 카드의 `최근 주행`(지운 표시가 없는 줄의 가장 늦은 완주 날, Asia/Seoul)에 쓴다(정책 문서 4.1 `G4 · B7 누적 주행 · 최근 주행`).
- `course_stats.completion_count`와 같은 리스너 · 같은 처리 기록으로 넣고 지운다. 공개 중(`ACTIVE`)인 코스만 바뀌고, 코스가 `DELETED`가 되면 같은 트랜잭션에서 그 코스의 줄을 지운다.
- 기록 삭제(`RunRecordDeletedEvent`)는 줄을 지우지 않고 `deleted_at`을 남긴다. 삭제가 완주보다 먼저 와도 줄을 만들어 둬, 늦게 온 완주(`ON CONFLICT DO NOTHING`)가 다시 살리지 않는다(개발 정책 5.4).
- `course_completions_course_id_idx`: `(course_id, completed_at DESC) WHERE deleted_at IS NULL`.
- 이 테이블을 만든 때(2026-10-30) 전 완주는 줄이 없다. 다른 스키마(run)를 읽어 채우지 않는다.

#### `course.course_active_runners` — 현재 러너 수 복사본

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `course_id` | `UUID` | | PK, FK → `courses.id` |
| `active_count` | `INTEGER` | | 지금 그 코스를 달리는 러너 수. 0 아래 값은 0으로 둔다 |
| `source_version` | `BIGINT` | | 마지막으로 반영한 `CourseActiveRunnersChangedEvent.version`(run `course_runner_counts.version`) |

- 상태 복사형(개발 정책 5.4)이라 `processed_events`에 적지 않는다. `INSERT … ON CONFLICT DO UPDATE … WHERE source_version < EXCLUDED.source_version`으로 더 큰 version만 반영해, 늦게 온 예전 값은 버린다.
- 행이 없는 코스는 0명이다. 실시간순(현재 러너 수 내림차순, 같으면 인기순)과 카드 · B1의 `지금 N명 달리는 중`, 홈 카드의 1분 갱신(`GET /api/v1/courses/active-runners`, 공통 7 · HCR-05)에 쓴다.
- 공개 중(`ACTIVE`)인 코스만 바뀐다(`course_stats`처럼 코스 행을 잠가 본다). 코스가 `DELETED`가 되면 같은 트랜잭션에서 행을 지운다.

#### `course.course_bookmarks` — 저장한 코스

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK. member 모듈의 회원 ID(FK 없음) |
| `course_id` | `UUID` | | PK, FK → `courses.id` |
| `created_at` | `TIMESTAMPTZ` | | 저장한 시각(최근 저장순). 이미 저장한 코스를 다시 저장해도 바꾸지 않는다 |

- 회원이 코스를 저장하면 한 줄이다(B1-09 · G5 · C8, 정책 문서 4.1 `저장한 코스 API`). PK `(member_id, course_id)`라 같은 코스를 두 번 저장해도 한 줄이다(`ON CONFLICT DO NOTHING`). 저장 수 제한은 없다.
- 새로 저장할 때만 코스가 공개 중(`ACTIVE`)이고 만료 시각 전인지 본다. 코스 행을 공유 잠금(`FOR SHARE`)해 확인과 저장 사이에 삭제로 바뀌지 않는다. 이미 저장한 코스는 비공개(삭제 예정)가 돼도 남는다.
- 코스가 `DELETED`가 되면(`CourseStatusChangedEvent`) 그 코스의 줄을, 회원이 탈퇴하면(`MemberWithdrawnEvent`) 그 회원의 줄을 지운다. 지우기만 해서 다시 받아도 결과가 같아 `processed_events`에 적지 않는다.
- `course_bookmarks_course_id_idx`: `(course_id)`. 코스 삭제 때 그 코스의 줄을 찾는다. 내 목록 · 합계는 PK 앞쪽(`member_id`)으로 찾는다.

#### `course.planner_pois` — 자동 생성 후보 지표용 공공 POI

읽기 전용 참조 데이터다. 시드 마이그레이션이 데이터를 넣는다. 시드 파일은 `utilfile/_스크립트/course_planner/build_pois_seed.py`(편의점) · `build_toilets_seed.py`(화장실)로 만들고 직접 고치지 않는다.

- 편의점: 소상공인시장진흥공단 상가(상권)정보 2026-09(`20260930` 배포) 상권업종소분류 `G20405`. 57,516곳.
- 화장실: 행정안전부 공중화장실 표준데이터(데이터기준일자 2026-10까지). 주소를 VWorld 주소 API로 바꾼 좌표 50,643곳. 주소로 못 찾거나 시군구가 맞지 않는 2,243곳은 뺐다.
- 좌표는 소수 5자리(약 1m)로 줄였다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `source_id` | `VARCHAR(40)` | | PK. 원본 식별자. 상가정보는 `sbiz:` + 상가업소번호, 공중화장실은 `toilet:` + 관리번호 |
| `kind` | `VARCHAR(20)` | | `CONVENIENCE`(편의점), `TOILET`(화장실) |
| `location` | `geography(Point, 4326)` | | 위치 |
| `base_month` | `VARCHAR(7)` | | 원본 기준 월. 예: `2026-09` |

- `planner_pois_location_idx`: `location` GiST. 자동 생성 후보 경로 50m 안의 편의점 수와 100m 안의 화장실 수(원하는 길 `편의점 들르기` · `화장실 들르기`, 후보 요약)를 `ST_DWithin`으로 센다. 화장실은 주소 좌표라 건물 · 공원 가운데에 찍혀 더 넓게 본다.

#### `course.planner_parse_logs` — 자동 생성 분석 로그(문장 → 폼)

내부 테스트 · 논문 분석용(2026-11-13). 조건 자동 채우기 요청 하나당 한 줄. 회원 ID는 남기지 않는다. 분석이 끝나면 비운다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_hash` | `VARCHAR(64)` | | `sha256(회원 ID)` 16진수. 같은 사람끼리만 묶는다 |
| `sentence` | `TEXT` | | 사용자가 쓴 문장 원문 |
| `jev_answers` | `JSONB` | O | Jev 답(질문별 `noul` 또는 `choice` + `probabilities`). Jev 실패 · 키 없음이면 null(규칙만으로 채움) |
| `form` | `JSONB` | | 앱에 돌려준 폼. 무관한 문장이면 `message`만 있다 |
| `elapsed_ms` | `INTEGER` | | 채우기에 걸린 시간 |
| `created_at` | `TIMESTAMPTZ` | | |

- `planner_parse_logs_member_idx`: `(member_hash, created_at DESC)`. 코스 찾기 로그를 저장할 때 같은 사람의 마지막 채우기를 찾는다.

#### `course.planner_plan_logs` — 자동 생성 분석 로그(폼 → 코스)

코스 찾기 요청 하나당 한 줄. 길찾기 서버 장애로 오류가 난 요청은 남지 않는다. 사용자의 현재 위치는 남기지 않는다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_hash` | `VARCHAR(64)` | | `sha256(회원 ID)` |
| `parse_log_id` | `UUID` | O | FK → `planner_parse_logs`(`ON DELETE SET NULL`). 저장할 때 같은 `member_hash`가 10분 안에 남긴 마지막 채우기. 없으면 null |
| `form` | `JSONB` | | 사용자가 확인 · 수정해서 보낸 폼 |
| `target_meters` | `INTEGER` | O | 목표 거리. 시간이면 페이스로 환산, 편도 · 경유에서 비우면 null |
| `candidate_count` | `INTEGER` | | 후보 수 0~3 |
| `reason` | `VARCHAR(20)` | O | 후보가 없을 때 사유(`PLACE_NOT_FOUND` · `PLACE_TOO_FAR` · `NO_CANDIDATES` · `SIMILAR_EXISTS`) |
| `candidates` | `JSONB` | | 앱에 돌려준 후보 전부. 경로 점(`anchorPoints`)과 지표(거리 · 큰길 · 되돌아옴 비율 · 편의점 · 화장실 수 · 오르막 등) |
| `place_ms` | `INTEGER` | | 장소 찾기 시간 |
| `route_ms` | `INTEGER` | O | 길찾기 시간. 장소에서 끝났으면 null |
| `select_ms` | `INTEGER` | O | 후보 고르기 시간. 장소에서 끝났으면 null |
| `generated_count` | `INTEGER` | O | 길찾기로 만든 경로 수(2026-11-16부터). 장소에서 끝났으면 null |
| `passed_count` | `INTEGER` | O | 거리 · 되돌아감 조건을 통과한 경로 수 |
| `paths` | `JSONB` | O | 만든 경로 전부(만든 순서). 경로마다 `fate`(`PICKED` 뽑힘 · `OUT_OF_RANGE` 거리 벗어남 · `TOO_MUCH_RETRACE` 되돌아옴 많음 · `SIMILAR_TO_EXISTING` 기존 코스와 겹침 · `SIMILAR_TO_PICKED` 뽑힌 후보와 겹침 · `NOT_EXAMINED` 점수 순위 밖), `rank`, 거리 · 되돌아감 · 큰길 · 점수 · 편의점 · 오르막 · 길 비율, `points`(2m로 줄인 경로 점, 뽑힌 경로는 입력점) |
| `registered_course_id` | `UUID` | O | 이 찾기의 후보로 등록한 코스(2026-11-20부터). 1시간 안 등록 경로와 85% 이상 겹치는 후보를 찾아 남긴다. 코스가 지워져도 남긴다(FK 없음) |
| `registered_rank` | `INTEGER` | O | 등록에 쓴 후보 순위(1~3) |
| `registered_at` | `TIMESTAMPTZ` | O | 등록 표시 시각 |
| `created_at` | `TIMESTAMPTZ` | | |

#### `course.processed_events` — 이벤트 처리 기록

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `event_id` | `UUID` | | 받은 이벤트 ID |
| `listener` | `VARCHAR(100)` | | 처리한 곳의 이름(예: `course.stats.review-created`). 코드 상수이고 바꾸지 않는다 |
| `processed_at` | `TIMESTAMPTZ` | | 처리 시각 |

- PK `(event_id, listener)`. 증감형 이벤트는 트랜잭션 첫 단계에서 `INSERT … ON CONFLICT DO NOTHING`하고 0행이면 끝낸다. 같은 이벤트를 다시 받아도 한 번만 더한다(개발 정책 5.4).
- 자유 러닝 · 미완주처럼 통계와 관계없는 이벤트는 적지 않는다.

### 3.3 ranking

순위는 저장하지 않고 조회할 때 계산한다(정책 공통 6).

- 코스 랭킹: 기간·공개 여부로 거른 뒤 회원마다 가장 짧은 기록 1건을 대표로 고르고, `RANK()`로 공동순위(1·2·2·4)를 매긴다. 같은 순위 안에서는 먼저 등록된 기록이 앞이다.
- 누적 거리 랭킹: 오늘 00:00(Asia/Seoul) 전에 등록된 `distance_run_records`를 회원마다 더해 거리(m 정수) 순으로 공동순위를 매긴다. 같은 순위 안에서는 회원 ID순이다. 지역 주간 랭킹은 `member_region_history`로 그 주 월요일의 지역을 골라 회원을 묶는다.

2026-10-30 공개 고스트 전체 목록은 기존 ranking 대표 기록·상태 복사본과 공개 프로필 조회를 재사용한다. 새 스키마·테이블·컬럼·마이그레이션은 없으며 원본 GPS·개인 센서 정보는 목록에 제공하지 않는다. [조회·정렬 계약](<run/공개 고스트 다중 선택과 준비 지도 개선 - 2026-10-30.md>) 참조.

#### `ranking.course_ranking_entries` — 코스 랭킹 엔트리

서버가 확정한 완주 기록 1건이 1행이다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `run_record_id` | `UUID` | | PK. run 모듈의 러닝 기록 ID. 같은 완주 이벤트가 다시 와도 한 번만 저장된다 |
| `course_id` | `UUID` | | 코스 ID(course 모듈, FK 없음) |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `course_elapsed_seconds` | `INTEGER` | | 코스 총 소요시간(정수 초). 순위는 이 값으로만 매긴다 |
| `course_distance_meters` | `INTEGER` | | 코스 전체 거리(m). 페이스 계산용 |
| `completed_at` | `TIMESTAMPTZ` | | 완주 시각. 화면에 보이는 날짜 |
| `registered_at` | `TIMESTAMPTZ` | | 기록 등록 시각. 이번 주·이번 달을 이 값으로 나눈다(Asia/Seoul) |
| `deleted` | `BOOLEAN` | | 기록이 삭제됐다. 기본 `false` |

- `course_ranking_entries_course_id_idx`: `(course_id)`, 삭제되지 않은 행만
- `course_ranking_entries_member_id_idx`: `(member_id)`
- `RunSessionEndedEvent` 중 코스 완주 기록만 넣는다(`ON CONFLICT DO NOTHING`). 숨김·삭제된 코스(`course_status_copies`에 행이 있음)와 탈퇴 회원의 완주는 넣지 않는다.
- 기록을 지우면(`RunRecordDeletedEvent`) 행을 지우지 않고 `deleted`만 켠다. 삭제 이벤트에는 코스 거리·완주 시각이 없어 삭제 표시 행을 먼저 만들 수 없으므로, 같은 트랜잭션에서 쓰는 `distance_run_records`의 삭제 표시를 쓴다. 삭제가 완주보다 먼저 처리됐으면 완주를 `deleted`가 켜진 채로 넣어 되살아나지 않는다.
- 코스가 삭제되면 그 코스의 행을 모두 지운다.

#### `ranking.course_status_copies` — 코스 상태 복사본

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `course_id` | `UUID` | | PK. 코스 ID(course 모듈) |
| `status` | `VARCHAR(10)` | | `HIDDEN`, `DELETED` |
| `source_version` | `BIGINT` | | course가 보낸 버전. 더 큰 버전만 반영한다 |

- `CourseStatusChangedEvent`로 채운다. 숨김·삭제된 코스만 행이 있고, 행이 없으면 `ACTIVE`다.
- 행이 있는 코스는 랭킹을 비워서 돌려준다. 삭제된 코스도 행을 남겨 늦게 온 완주 기록을 받지 않는다.

#### `ranking.member_visibility_copies` — 회원 공개 복사본

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK. 회원 ID(member 모듈) |
| `visible` | `BOOLEAN` | | 내 정보 공개 |
| `source_version` | `BIGINT` | | member가 보낸 버전. 더 큰 버전만 반영한다 |

- `MemberVisibilityChangedEvent`로 채운다. 행이 없으면 공개다.
- 비공개 회원은 순위 계산·참여 수·평균·고스트 후보에서 빠진다. 엔트리는 남아 있어서 다시 공개하면 그대로 보인다.

#### `ranking.member_region_history` — 회원 지역 이력

지역 주간 랭킹은 그 주 월요일 00:00(Asia/Seoul)에 회원이 있던 활동 지역으로 회원을 묶는다(정책 공통 6). `MemberRegionChangedEvent` 하나가 한 행이다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK. 회원 ID(member 모듈) |
| `source_version` | `BIGINT` | | PK. member가 보낸 버전 |
| `region_code` | `VARCHAR(10)` | | 활동 지역(시·군·구) 법정동 코드 |
| `effective_from` | `TIMESTAMPTZ` | | 이 지역 랭킹에 들어가는 첫 주의 월요일 00:00. 가입 때 지역은 가입한 주, 바꾼 지역은 바꾼 다음 주 |

- 어느 주의 지역은 `effective_from`이 그 주 월요일 이하인 행 중 가장 늦은 행이다(같으면 버전이 큰 행). 이벤트가 다시 오거나 순서가 바뀌어 와도 결과가 같고, 지난주 순위도 같은 표로 지난주 지역을 고른다.
- 이 표가 생기기 전에 가입한 회원은 member가 서버를 띄울 때 다시 보낸다(`member.region_event_backfill`).
- 탈퇴하면 그 회원의 행을 지운다.

#### `ranking.withdrawn_members` — 탈퇴 회원

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK. 회원 ID(member 모듈) |
| `withdrawn_at` | `TIMESTAMPTZ` | | 탈퇴 시각 |

- `MemberWithdrawnEvent`를 받으면 그 회원의 랭킹 엔트리·누적 거리 기록·공개 복사본·지역 이력을 바로 지우고 이 행을 남긴다.
- 탈퇴 뒤에 도착한 그 회원의 기록과 지역 변경은 받지 않는다.

#### `ranking.distance_run_records` — 기록별 누적 거리 집계 원천 복사본

`RunSessionEndedEvent`·`RunRecordDeletedEvent`를 받아 자기 스키마에 보관한다. 자유 러닝도 포함한다. 누적 거리 랭킹(F12)이 이 표를 회원마다 더해 순위를 매긴다. 코스 랭킹 엔트리도 이 표의 `deleted`를 삭제 표시로 쓴다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| `run_record_id` | UUID PK | 원천 run 기록 ID. 다른 스키마이므로 FK 없음 |
| `member_id` | UUID | 회원 ID, 인덱스 있음 |
| `distance_meters` | DOUBLE PRECISION | 서버 확정 거리 원본. 집계 전 임의 정수 반올림하지 않음 |
| `registered_at` | TIMESTAMPTZ | 원래 기록 등록 시각. 재전송 때 바꾸지 않음 |
| `deleted` | BOOLEAN | 삭제가 먼저 도착해도 유지하는 삭제 표시 |
| `created_at`, `updated_at` | TIMESTAMPTZ | 복사본 생성·변경 시각 |

- 기록 ID PK와 `deleted OR EXCLUDED.deleted`로 중복·역순 전달을 처리한다. 증감 UPDATE가 아니라 기록별 삽입 복사본이므로 별도 `processed_event` 증감 원장은 필요하지 않다.
- 회원 탈퇴 시 이 회원의 행을 실제 삭제한다. 기존 `ranking.withdrawn_members`를 확인해 늦은 이벤트는 받지 않는다. 탈퇴와 기록 이벤트는 같은 회원 잠금으로 직렬화한다.
- `distance_run_records_registered_idx`: `(registered_at)`, 삭제되지 않은 행만. 기간(이번 주·이번 달)과 자정 기준을 이 값으로 자른다.

### 3.4 review

평점 요약(전체 평균·분포·항목 평균)은 저장하지 않고 조회할 때 `reviews`에서 계산한다(B8·G2). 코스 목록 정렬·필터용 평점 합계는 course가 리뷰 이벤트로 따로 가진다(개발 정책 5.6).

#### `review.reviews` — 리뷰

회원당 코스별 1개다(`reviews_member_course_uk`). 다시 달린 뒤에는 기존 리뷰를 수정한다(정책 공통 5).

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `course_id` | `UUID` | | 코스 ID(course 모듈, FK 없음) |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `source_run_record_id` | `UUID` | | 근거 기록 ID(run 모듈). 기록이 삭제돼도 남긴다. `course_run_records.deleted`로 B10-1 "근거 기록이 삭제됐어요"를 알린다 |
| `rating` | `INTEGER` | | 전체 별점 1~5 |
| `safety_rating` · `road_rating` · `lighting_rating` · `amenity_rating` | `INTEGER` | | 항목별 평가 1~5: 안전성·도로 상태·야간 조명·편의시설. 모두 필수 |
| `content` | `VARCHAR(200)` | ✓ | 한줄 후기. 선택 입력 |
| `tags` | `VARCHAR(20)[]` | | 태그. `NIGHT_VIEW`(야경 좋음), `FEW_SIGNALS`(신호 적음), `GOOD_SURFACE`(노면 좋음), `CROWDED`(붐빔) 중 여러 개(B2). 기본 빈 배열. course 태그와 같은 배열 컬럼이다(`V20261013_2000`에서 `review_tags` 테이블을 옮김) |
| `best_progress_percent` | `INTEGER` | | 리뷰에 표시하는 그 회원의 이 코스 최고 진행도(%). 근거 기록이 삭제돼도 다시 계산하지 않는다 |
| `created_at` | `TIMESTAMPTZ` | | 작성 시각. 수정해도 바뀌지 않는다. 리뷰 이벤트의 `createdAt`이고 course 일별 평점이 이 날짜에 쌓인다 |

- `reviews_course_id_created_at_idx`: `(course_id, created_at DESC)`. 최신순
- `reviews_course_id_rating_idx`: `(course_id, rating, created_at DESC)`. 높은·낮은 평점순
- `member_id`는 유니크 제약 `(member_id, course_id)`의 앞 컬럼이라 따로 인덱스를 두지 않는다. `source_run_record_id`는 같은 스키마 `course_run_records`의 PK로 찾기만 해서 인덱스가 없다.
- `source_run_record_id`는 같은 스키마지만 FK를 걸지 않는다.
- 리뷰 카드의 완주 횟수는 저장하지 않고 `course_run_records`에서 센다(정책 제4부 4.1 D-09).

#### `review.review_photos` — 리뷰 사진

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `review_id` | `UUID` | | FK `reviews.id`. 리뷰를 지우면 함께 지운다(`ON DELETE CASCADE`) |
| `photo_key` | `VARCHAR(100)` | | S3 키. `review/`로 시작한다(개발 정책 7장 사진 업로드) |
| `display_order` | `INTEGER` | | 표시 순서 0~4. 리뷰당 5장까지 |

- `review_photos_review_order_uk`: `(review_id, display_order)`. B8·G2 "사진만" 조건도 이 인덱스로 찾는다.
- `review_photos_key_uk`: `UNIQUE (photo_key)`. 사진 주소에 키가 보이므로, 남의 리뷰 사진 키를 가져다 붙이면 그 리뷰를 지울 때 원래 리뷰의 파일까지 지워진다. 그래서 키 하나는 리뷰 하나만 쓴다(REVIEW-007).
- 리뷰를 수정하면 사진 행을 모두 지우고 보낸 순서대로 다시 넣는다(`ReviewPhotos`). 빠진 사진과 지운 리뷰의 사진 파일은 커밋한 뒤 저장소에서 지운다. 회원 탈퇴 때 지우는 처리는 탈퇴 이벤트를 받을 때 붙인다.

#### `review.review_reports` — 리뷰 신고

다른 러너의 리뷰를 사유와 함께 신고한다(G2-1~G2-4, 2026-11-10). 운영자는 운영자 웹(ADM-2-1 · ADM-2-2)에서 리뷰 하나에 달린 대기 신고를 한꺼번에 처리한다(2026-11-12). 리뷰를 지운 뒤에도 무엇을 지웠는지 보이게, 신고할 때의 리뷰 내용을 함께 저장한다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `review_id` | `UUID` | | 신고한 리뷰 ID. 운영자가 리뷰를 지워도 신고 기록이 남도록 FK를 걸지 않는다 |
| `reporter_member_id` | `UUID` | | 신고한 회원 ID(member 모듈, FK 없음) |
| `reason` | `VARCHAR(20)` | | 사유. `ADVERTISING`(광고·홍보), `ABUSE`(욕설·비하), `PRIVACY`(개인정보 노출), `IRRELEVANT`(관계없는 내용), `OTHER`(기타) |
| `detail` | `VARCHAR(100)` | ✓ | 자세한 내용. 선택 입력, 공백만 있으면 NULL |
| `course_id` | `UUID` | | 신고할 때의 리뷰 복사본: 코스 ID(course 모듈) |
| `review_member_id` | `UUID` | | 신고할 때의 리뷰 복사본: 작성자 ID(member 모듈) |
| `review_rating` | `INTEGER` | | 신고할 때의 리뷰 복사본: 전체 별점 |
| `review_content` | `VARCHAR(200)` | ✓ | 신고할 때의 리뷰 복사본: 한줄 후기 |
| `review_created_at` | `TIMESTAMPTZ` | | 신고할 때의 리뷰 복사본: 작성 시각 |
| `status` | `VARCHAR(10)` | | 처리 상태. `PENDING`(대기, 기본값), `DELETED`(운영자가 리뷰 삭제), `DISMISSED`(문제 없음) |
| `memo` | `VARCHAR(200)` | ✓ | 처리 메모. 선택 입력 |
| `handled_at` | `TIMESTAMPTZ` | ✓ | 처리 시각. 대기일 때만 NULL이다(`review_reports_handled_ck`) |
| `created_at` | `TIMESTAMPTZ` | | 신고 시각 |

- `review_reports_review_reporter_uk`: `UNIQUE (review_id, reporter_member_id)`. 한 회원은 한 리뷰를 한 번만 신고한다. 미리 확인을 통과한 동시 신고도 이 제약이 막는다(`REVIEW-009`). 리뷰 목록의 `reportedByMe`도 이 인덱스로 찾는다.
- `review_reports_reporter_member_id_idx`: `(reporter_member_id)`, `review_reports_review_member_id_idx`: `(review_member_id)`. 회원 탈퇴 때 그 회원이 한 신고와 그 회원 리뷰에 달린 신고(리뷰 내용 복사본)를 모두 지운다.
- `review_reports_course_id_idx`: `(course_id)`. 코스가 삭제되면 그 코스의 대기 신고를 지운다.
- 작성자가 리뷰를 직접 지우면 대기 신고만 지운다. 처리한 신고(`DELETED` · `DISMISSED`)는 운영자 기록으로 남는다.
- 문제 없음으로 닫은 리뷰에 새 신고가 오면 그 리뷰는 다시 대기로 보인다(새 신고 행이 `PENDING`).
- 내 리뷰는 신고할 수 없다(`REVIEW-008`). 신고한 사실은 작성자에게 알리지 않는다.

#### `review.course_run_records` — 코스 주행 기록 복사본

run이 확정한 코스 주행 기록 1건이 1행이다(`RunSessionEndedEvent`, 자유 러닝은 받지 않는다). 리뷰 작성 자격과 리뷰 카드의 완주 횟수에 쓴다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `run_record_id` | `UUID` | | PK. run 모듈의 러닝 기록 ID. 같은 이벤트가 다시 와도 한 번만 저장된다 |
| `course_id` | `UUID` | | 코스 ID(course 모듈) |
| `member_id` | `UUID` | | 회원 ID(member 모듈) |
| `review_eligible` | `BOOLEAN` | ✓ | 리뷰 자격(정책 5.1: 한 세션 인정 거리 ≥ max(1km, 전체 × 20%)). run이 판정한 값을 그대로 저장한다 |
| `completed` | `BOOLEAN` | | 서버 완주 판정. 리뷰 자격과 따로 저장한다. 완주해도 자격이 없을 수 있다(1km 코스를 0.95km 인정으로 완주 등) |
| `progress_percent` | `INTEGER` | ✓ | 코스 진행도(%) 0~100. 이벤트의 `progress`(인정 거리 ÷ 전체 × 100)를 내림한다 |
| `course_distance_meters` · `course_elapsed_seconds` · `ended_at` | | `course_distance_meters`만 ✓ | B2 상단 근거 기록 표시("5.2km · 2026.09.08 완주 100% · 27:14") |
| `deleted` | `BOOLEAN` | | 기록이 삭제됐다. 기본 `false` |

- `course_run_records_member_course_idx`: `(member_id, course_id)`, 삭제되지 않은 행만. 리뷰 자격·최고 진행도·완주 횟수
- `course_run_records_course_id_idx`: `(course_id)`. 코스 삭제 때 정리
- 기록을 지우면 행을 지우지 않고 `deleted`만 켠다. 그 기록으로 얻은 자격은 사라지고 다른 기록의 자격은 남는다. 이미 쓴 리뷰는 그대로다(정책 제4부 4.1 D-09).
- 완주 횟수는 `completed`이고 삭제되지 않은 행 수다. 0이면 리뷰 카드에 표시하지 않는다.
- `RunSessionEndedEvent`로 행을 넣는다. 자유 러닝, 숨김·삭제된 코스, 탈퇴 회원의 기록은 받지 않는다. 이미 쓴 리뷰의 `best_progress_percent`는 여기서 올리지 않고 리뷰를 수정할 때 올린다(정책 제4부 4.1 D-09).
- `RunRecordDeletedEvent`로 `deleted`를 켠다. 삭제가 주행 기록보다 먼저 처리되면 삭제 표시 행을 먼저 만든다. 삭제 이벤트에는 리뷰 자격·진행도·코스 거리가 없어 그 칸은 비어 있고(NULL, `V20261015_1000`), 주행 기록이 늦게 오면 채운다. 읽는 쪽은 모두 삭제되지 않은 행만 본다.

#### `review.course_status_copies` — 코스 상태 복사본

ranking의 같은 이름 테이블과 같다(3.3). 숨김·삭제된 코스만 행이 있고, 행이 없으면 `ACTIVE`다.

- 숨김·삭제된 코스에는 새 리뷰를 쓸 수 없다(`REVIEW-005`). 숨김 코스의 리뷰는 보이지 않는다.
- 코스가 `DELETED`가 되면 그 코스의 리뷰(사진 포함)와 주행 기록 복사본을 지운다. 이때 `ReviewDeletedEvent`는 발행하지 않는다(course가 그 코스 통계를 직접 지운다, 개발 정책 5.6).

#### `review.withdrawn_members` — 탈퇴 회원

ranking의 같은 이름 테이블과 같다(3.3).

- `MemberWithdrawnEvent`를 받으면 그 회원의 리뷰(사진·S3 파일·달린 신고 포함), 주행 기록 복사본, 그 회원이 한 리뷰 신고를 바로 지우고 이 행을 남긴다. 리뷰마다 `ReviewDeletedEvent`를 발행해 course 평점에서 뺀다(정책 공통 4·5).
- 탈퇴 뒤에 도착한 그 회원의 주행 기록은 받지 않는다.

### 3.5 common

#### `common.region` — 법정구역

읽기 전용 참조 데이터다. 시드 마이그레이션이 데이터를 넣는다. 시드 파일은 `BackEnd/scripts/region/build-seed.sh`로 만들고 직접 고치지 않는다.

- 원본: 국가공간정보포털 법정구역 경계(`AL_D001_00_20260909`). 경계는 20m로 단순화했다.
- 행 수: 시·도 16, 시·군·구 256, 읍·면·동 5,067(모두 5,339). 광주·전남은 시·도 하나(`전남광주통합특별시`, `1200000000`)다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `code` | `VARCHAR(10)` | | PK. 법정동 코드 10자리. 시·도는 앞 2자리, 시·군·구는 앞 5자리만 쓰고 나머지를 0으로 채운다 |
| `level` | `VARCHAR(15)` | | `SIDO`, `SIGUNGU`, `EUPMYEONDONG` |
| `name` | `VARCHAR(40)` | | 구역 이름. 예: `탕정면` |
| `full_name` | `VARCHAR(100)` | | 상위 구역을 붙인 이름. 예: `충청남도 아산시 탕정면` |
| `boundary` | `geometry(MultiPolygon, 4326)` | O | 경계. 읍·면·동만 가진다 |

- `region_boundary_gix`: `boundary` GiST. 좌표가 속한 읍·면·동을 찾는다(`RegionResolver`, 코스 등록). 상위 구역은 코드 앞자리로 정한다.
- 시·군·구 이름 검색(`RegionDirectory`, `GET /api/v1/regions`)은 `name`·`full_name`에 검색어가 들어간 행을 찾는다. 가입 활동 지역과 지역 랭킹의 지역 선택에 쓴다. 5천여 행이라 이름 인덱스 없이 훑는다.
- 다른 모듈은 코드 값만 저장하고 FK를 걸지 않는다.

#### `common.event_publication` — 이벤트 아웃박스

Spring Modulith가 관리한다. 이벤트를 발행하면 리스너마다 한 행이 생기고, 리스너가 처리를 마치면 지운다(`completion-mode: delete`).

- 컬럼: `id`(PK), `listener_id`, `event_type`, `serialized_event`, `publication_date`, `completion_date`, `status`, `completion_attempts`, `last_resubmission_date`
- core 서비스(core DB)가 쓴다. run 서비스는 같은 구조의 `run.event_publication`을 쓴다(3.6).
- 남아 있는 행은 처리되지 않은 이벤트다. 앱을 다시 시작하면 다시 발행하고, `EventMonitor`·`EventRetryScheduler`가 1분마다 확인한다(개발 정책 5.5).

#### `common.shedlock` — 스케줄 작업 잠금

여러 인스턴스 중 한 곳에서만 스케줄 작업을 실행하게 한다(개발 정책 8.1). 행 하나가 작업 하나다. core 서비스의 작업은 `common.event-monitor`, `common.event-retry`, `common.photo-upload-cleanup`, `course.expiring-soon`, `course.gps-source-backfill`, `course.retention`, `notification.push-dispatch`, `notification.retention`이다. 시각은 DB 시각(`TIMESTAMP`)을 쓴다.

- 컬럼: `name`(PK, 작업 이름), `lock_until`, `locked_at`, `locked_by`
- run 서비스의 작업은 같은 구조의 `run.shedlock`에 있다(3.6).

#### `common.photo_uploads` — 저장하지 않은 사진 업로드

업로드 폼을 받고 아직 리뷰·가입에 저장하지 않은 사진이다(`PhotoUploads`, 개발 정책 7장 사진 업로드). 앱이 저장소에 직접 올려서 서버는 업로드를 보지 못하므로, 폼을 줄 때 적고 저장하면 지운다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `photo_key` | `VARCHAR(100)` | | PK. 사진 키 `{module}/{UUID}.jpg` |
| `owner` | `VARCHAR(100)` | | 폼을 받은 사람. 회원 ID, 가입 전에는 `{소셜 제공자}:{소셜 ID}` |
| `created_at` | `TIMESTAMPTZ` | | 폼 발급 시각 |

- `photo_uploads_owner_idx`: `(owner, created_at)`. 한 사람이 최근 1시간에 받고 저장하지 않은 폼이 20개면 더 주지 않는다(COMMON-008).
- `photo_uploads_created_at_idx`: `created_at`. 10분마다 1시간 지난 행의 파일을 지우고 행도 지운다. 파일을 못 지우면 행을 남겨 다음에 다시 지운다.
- 저장(claim)은 저장하는 쪽 트랜잭션에서 `owner`가 같은 행을 지운다. 행이 없으면(남이 받은 폼, 이미 저장, 정리됨) 사진을 받지 않는다. 그래서 키 하나는 폼을 받은 사람만 한 번 쓴다.
- 행을 고치지 않아 `updated_at`이 없다.

#### `common.flyway_schema_history` — 마이그레이션 이력

Flyway가 관리한다. core DB에 있는 모듈(common · member · course · ranking · review · notification)의 마이그레이션 이력을 여기 한 곳에 둔다(개발 정책 6.5). run 마이그레이션 이력은 run 전용 DB의 `run.flyway_schema_history`에 있다(3.6).


### 3.6 run

자유 러닝의 종료 원본 업로드·재계산·기록 조회·삭제와 코스 러닝 시도(준비·시작·현재 러너 수·판정), 내 고스트 시작 승인·상대 고정·서버 승패와 결과 저장을 담당한다. 아래 테이블은 모두 `created_at`·`updated_at`을 갖는다. 2026-10-14 보완 마이그레이션으로 컬럼을 추가한 기존 행은 마이그레이션 시각을 기본값으로 가지며, 실제 러닝 시각은 `started_at`·결과의 `endedAt`로 구분한다.

#### `run.sessions` — 종료 기록 수집·처리 상태

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| `id` | UUID PK | 앱이 생성하는 기록/세션 ID. 새 앱은 팀 규칙대로 UUID v7 사용. 기존 ID는 변경하지 않음 |
| `member_id` | UUID | 소유자 ID. 다른 모듈 FK 없음 |
| `started_at` | TIMESTAMPTZ | 실제 측정 시작 시각 |
| `final_seq` | BIGINT nullable | 종료 원본의 마지막 순번 |
| `processing` | VARCHAR(20) | PREPARED / NEEDS_DATA / PROCESSING / DONE / FAILED |
| `failure` | VARCHAR(40) nullable | 처리 실패 사유 |

소유자·시작 시각 인덱스와 PROCESSING 부분 인덱스가 있다. 회원별 트랜잭션 잠금 후 기록별 잠금을 얻어 탈퇴·업로드·삭제·처리를 직렬화한다. 같은 ID의 재업로드는 기존 결과와 등록 시각을 유지한다.

#### `run.inputs` — 원본 입력 스트림

PK는 `(session_id, stream_seq)`, `session_id`만 같은 run 스키마 sessions에 FK를 둔다. `payload` TEXT에 START/GPS/PAUSE/RESUME/GAP/SEGMENT_END/END/CADENCE/BAROMETER 원본을 저장한다. GPS `measuredAt`은 실제 표본 UTC, `elapsedMs`는 수신 처리의 단조 경과 시각이다. CADENCE의 `sampleEndMs`는 센서 측정 구간의 단조 시각이다. 속도·속도 정확도·걸음 표본을 보존한다.

#### `run.records` — 서버 확정 결과와 목록 요약

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| `id` | UUID PK/FK | sessions ID와 같은 기록 ID |
| `registered_at` | TIMESTAMPTZ | 최초 서버 등록 시각. 재전송으로 바꾸지 않음 |
| `result_json` | TEXT | 상세 경로·랩·시간·거리·케이던스·정책/계산 버전 |
| `summary_json` | TEXT | 목록용 RecordSummary. 전체 경로·랩 없음. 선택 `routeThumbnail` `{version, segments}`: 구간 분리를 보존한 카드용 경로(전체 최대 128점, 과거 기록 누락·null 허용). 코스 러닝이면 `course` 요약(아래). `gpsGap` `{passed, version}`: GPS 코스 등록 끊긴 구간 판단(아래). 판단 갱신 시 저장된 썸네일을 보존한다 |
| `registration_published` | BOOLEAN | 등록 이벤트의 동일 트랜잭션 발행 완료 표시 |

목록은 `summary_json`만 읽는다. `(registered_at DESC, id DESC)` 인덱스를 사용하고 공통 Cursorable/CursorSlice 계약을 따른다. summary는 이미 저장된 결과에서 생성하며 거리 계산을 소급 변경하지 않는다. 새 결과의 정책 버전은 사용자 승인 날짜 `2026-10-14`, 계산 버전은 START의 `PACE_V2` 등이다. 과거 저장 결과에 없는 버전은 새 버전으로 소급 표기하지 않는다.

미발행 기록 조회에는 `WHERE NOT registration_published` 부분 인덱스를 사용한다. 등록 결과와 이벤트 발행 표시는 같은 트랜잭션에서 커밋한다. 기존 서버 기록도 미발행 상태로 한 번 발행할 수 있으나 원래 결과·등록 시각을 유지한다. 이벤트 전달/재시도는 run 서비스의 Modulith 아웃박스(`run.event_publication`)를 사용한다.

#### `run.deleted_records` — 삭제 ID 예약

`id` UUID PK, `member_id` UUID, `deleted_at` TIMESTAMPTZ. 좌표나 결과는 보관하지 않는다. 실제 inputs·records·sessions는 삭제하고 ID 예약만 남겨 늦은 업로드가 기록을 재생성하지 못하게 한다. 소유자 인덱스가 있다.

#### `run.withdrawn_members` — 탈퇴 후 업로드 차단

`member_id` UUID PK, `withdrawn_at` TIMESTAMPTZ. MemberWithdrawnEvent 수신 후 원본·결과를 실제 삭제하고 이후 prepare/upload/처리를 차단한다. 등록된 기록마다 RunRecordDeletedEvent를 발행한다. 이벤트 재수신은 멱등이다.

#### `run.course_attempts` — 코스 러닝 시도 (2026-10-20)

세션 하나의 코스 도전. 준비(C6, 측정 시작 전)에서 만들고 시작 신호로 측정 시작을 남긴다(정책 D-08). 준비 때는 `run.sessions` 행이 없어 FK를 두지 않는다. 기록 삭제·탈퇴 때 함께 지운다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| `session_id` | UUID PK | 앱이 만든 세션 ID. 업로드 뒤 `run.sessions.id`와 같다 |
| `member_id` | UUID | 소유자 ID. 다른 모듈 FK 없음 |
| `course_id` | UUID | course 모듈의 코스 ID. FK 없음 |
| `course_name` | VARCHAR(50) | 준비 때 코스 이름 |
| `course_version` | BIGINT | 준비 때 코스 `@Version`. 어느 시점 코스로 달렸는지 구분 |
| `route_json` | TEXT | 판정용 기준 경로(GeoPoint JSON 배열, 첫 점이 출발). 이후 코스가 바뀌어도 이 경로로 판정한다 |
| `total_distance_meters` | INTEGER | 코스 전체 거리(코스 등록 값). 이벤트 `courseDistanceMeters`·랭킹 페이스에 쓴다 |
| `started_at` | TIMESTAMPTZ nullable | 측정 시작(시작 신호). null이면 준비만 했다. 종료 업로드 prepare(mode와 상관없이)는 이 값과 같아야 하고, 이 행이 있으면 코스 기록으로 판정한다 |
| `started_event_at` | TIMESTAMPTZ nullable | `CourseRunStartedEvent.occurredAt`. 기록 삭제 때 `RunRecordDeletedEvent.startedAt`으로 보내 course가 같은 날짜에서 도전 수를 뺀다 |
| `released_at` | TIMESTAMPTZ nullable | 현재 러너 수에서 뺀 시각 |
| `release_reason` | VARCHAR(20) nullable | `SEGMENT_END`(구간 종료 신호) · `UPLOAD`(기록 업로드 완료) · `TIMEOUT`(시작 후 3시간) · `DELETED`(기록 삭제·탈퇴) |
| `has_elevation_profile` | BOOLEAN | 준비 때 코스에 고도 프로필이 이미 있었는지(기본 false). 있으면 완주 경로(`CourseRunTrackEvent`)를 보내지 않는다. 이 컬럼이 생기기 전(2026-11-09) 시도는 false라 보낸다 |

- 현재 러너 수 = `started_at IS NOT NULL AND released_at IS NULL`인 행 수. 코스별 부분 인덱스로 센다. 일시정지 중인 러너도 포함한다(공통 7)
- 자동 제외 작업(1분마다, ShedLock)은 `started_at` 부분 인덱스로 3시간 지난 행을 찾는다. 3시간은 D-14 남은 결정이라 코드 상수다
- 판정 결과는 이 테이블이 아니라 `run.records.result_json`의 `course`에 저장한다(아래)

#### `run.course_runner_counts` — 현재 러너 수 이벤트 version

`course_id` UUID PK, `version` BIGINT. 러너 수가 바뀔 때마다 1씩 올려 `CourseActiveRunnersChangedEvent.version`으로 보낸다(수신 측은 큰 version만 반영). 이 행을 먼저 잠그고 수를 세서 같은 코스의 증감을 트랜잭션 순서대로 세운다. 수 자체는 저장하지 않는다.

#### `run.ghost_starts` · `run.ghost_start_playbacks` — 내·공개 코스 고스트 시작 승인 (2026-10-26, 2026-10-27 확장)

`V20261026_2000__run_ghost_starts.sql`로 추가한다. 기존 코스 준비의 `course_attempts.session_id` 하나에 승인 하나를 저장한다. 업로드 전에는 `sessions`가 없으므로 `ghost_starts.session_id`는 같은 run 스키마 `course_attempts`에 FK/ON DELETE CASCADE, 상세 `ghost_start_playbacks.session_id`는 승인에 FK/ON DELETE CASCADE다. 기존 데이터 변경·타 스키마 참조는 없다.

- 승인: `session_id` UUID PK, `source_record_id` UUID(인덱스·FK 없음), `started_at`/`approved_at`/`course_validated_at` TIMESTAMPTZ, `approval_version`/`playback_version`/`source_policy_version`/`source_calculation_version` VARCHAR(40), `source_elapsed_seconds`/`source_duration_ms` BIGINT. 코스 ID/경로/회원은 기존 시도에 보존하고 중복 복사하지 않는다. 원본 상대 삭제는 이미 승인된 대결을 지우지 않는다.
- 상세: `session_id` UUID PK, `playback_json` TEXT. 총 소요 ms·코스 누적 위치·정지/공백의 파생 자료이며 상대 GPS 원본 스트림·회원 프로필은 저장하지 않는다.
- 기존 회원→세션 잠금으로 시작/삭제/탈퇴를 직렬화한다. 승인·상세·기존 코스 시작/집계 이벤트는 같은 트랜잭션. 동일 요청 재전송은 승인/재생 자료를 그대로 읽고 새 이벤트를 내지 않는다.
- 본인 대결 삭제·회원 탈퇴는 시도 삭제를 통해 승인·상세와 아래 결과 요약을 함께 정리한다. 최소 비교 시간/버전과 상세를 분리했다. 최종 승패 저장은 아래 결과 구현에 연결한다. 자료는 기존 정책 9.1의 세션 종료 및 종료 후 결과 비교를 위해 보존하며 별도 기간 만료를 추가하지 않는다.

계약과 경합 기준은 [고스트 시작 승인 계약](<run/고스트 시작 승인 계약 v1 - 2026-10-26.md>) 참조. 위 시작 승인 단계 이후의 최종 판정 저장은 아래 `ghost_results` 구현으로 연결한다.

2026-10-27 공개 코스 확장: `V20261027_2200__run_public_ghosts.sql`은 `ghost_starts.public_period VARCHAR(8)`(null=기존 본인, ALL/MONTH/WEEK=공개)을 추가하고 과거 원본의 합법적인 계산 버전 null을 보존하도록 `source_calculation_version`의 NOT NULL만 해제한다. `V20261027_2300__run_public_ghost_source_version.sql`은 `source_course_version BIGINT`를 추가한다. 현재 기준 코스 버전과 별도로 상대 원본 재현에 사용한 버전을 보존하며 원본을 수정하지 않는다. 기존 적용 마이그레이션을 고치지 않고 후속 파일로 확장한다.

2026-10-29 보완: `source_course_version`은 내 코스 고스트에도 저장 당시 원본 버전을 보존한다. 같은 코스 ID·순서 있는 경로·정수 거리의 과거 원본을 현재 준비 버전에 맞춘 파생 재생으로 승인해도 원본 결과는 바꾸지 않는다. 새 테이블·마이그레이션은 추가하지 않는다. [호환·거절 복구 계약](<run/내 고스트 버전 호환·시작 거절 복구 보완 - 2026-10-29.md>)

#### `run.member_visibility_copies` — 공개 고스트 접근용 회원 공개 복사본 (2026-10-27)

`V20261027_2200__run_public_ghosts.sql`: `member_id UUID PK`, `visible BOOLEAN NOT NULL`, `source_version BIGINT NOT NULL`, 공통 감사 컬럼. `MemberVisibilityChangedEvent`를 회원 잠금 안에서 큰 버전만 반영하며 탈퇴 후 지연 이벤트로 복원하지 않는다. 공개 재생·새 시작은 RankingApi의 현재 공개 대표 후보와 이 run 소유 차단 상태를 모두 확인한다. 본인/상대 회원 ID를 정렬해 잠근 뒤 시도·원본 세션을 잠그고, 승인된 동일 요청 재시도는 상대의 현재 공개·삭제 상태와 무관하게 저장 승인을 반환한다. 타 스키마 FK·제품 코드의 member 스키마 직접 조회·자료 만료 컬럼은 없다. [공개 고스트 계약](<run/공개 코스 고스트 재생·시작 승인 - 2026-10-27.md>)

#### `run.ghost_results` — 고스트 서버 확정 요약 (2026-10-27)

`V20261027_2000__run_ghost_results.sql`: `session_id UUID PK/FK→ghost_starts ON DELETE CASCADE`, `finalized_at TIMESTAMPTZ`, `result_json TEXT`, 공통 감사 컬럼. 기간 만료 컬럼·만료 조회 인덱스는 두지 않는다. 상대 원본 FK·GPS·재생 배열·프로필은 없다. 시작/상대의 최소 비교 시간·버전은 기존 승인 요약에 보존한다.

result_json은 `GHOST_RESULT_V1` 버전, 본인 세션/상대 ID, WIN/LOSE/DRAW/INVALID, 판정 사유, 서버 완주 여부·코스 정수 초·상대 정수 초, 첫 구간 종료 원본 ms/사유·상대 완주 원본 ms, 최종 확정 시각이다. 양수 거리의 기존 `records.result_json`/`summary_json`에도 같은 선택 `ghost`를 넣는다(일반/과거 기록 null). 유효한 0거리 업로드는 일반 기록/등록 이벤트 없이 대결 요약만 저장하며 기존 ZERO_DISTANCE 상태를 유지한다.

기존 회원→세션 잠금과 업로드 처리 트랜잭션에 참여한다. 중복/동시 처리로 판정·확정 시각을 갱신하지 않고 개인 기록 저장 실패는 대결 요약도 롤백한다. 본인 기록 삭제/탈퇴는 시도→승인→결과·상세를 연쇄 삭제한다. 요약·상세는 기존 보존 정책과 본인 기록 삭제/탈퇴 처리를 따르며 기간 경과만으로 자동 삭제하지 않는다. [서버 승패·결과 저장 계약](<run/고스트 서버 승패·결과 저장 계약 v1 - 2026-10-27.md>)

#### `run.ghost_comparisons` — 고스트 결과 상세 비교 스냅샷 (2026-10-30)

`V20261030_2000__run_ghost_comparisons.sql`로 추가한다. 서버 확정 승패는 기존 `ghost_results`·`free_ghost_results`에 유지하고, 대결 시작/종료 당시 고정한 상세 비교 자료만 별도로 보존한다.

| 컬럼 | 타입·제약 | 용도 |
| --- | --- | --- |
| `session_id` | UUID PK | 본인 대결 세션 |
| `registered_session_id` | UUID UNIQUE, FK → `run.ghost_starts(session_id)`, ON DELETE CASCADE | 등록 코스 대결 승인 |
| `free_session_id` | UUID UNIQUE, FK → `run.free_ghost_starts(session_id)`, ON DELETE CASCADE | 자유 기록 대결 승인 |
| `member_id` | UUID NOT NULL | 본인 전용 조회 소유자 |
| `context_json` | TEXT NOT NULL | 시작 승인 때 고정한 상대 재생·원본 종류·공개 기간·본인 상대 센서·개인 최고 기록 비교 기준 |
| `result_json` | TEXT, nullable | 서버 종료 처리에서 한 번 생성한 `GHOST_COMPARISON_V1` 상세 |
| `created_at`·`updated_at` | TIMESTAMPTZ NOT NULL, 기본 now() | 공통 감사 시각 |

- CHECK 제약으로 `registered_session_id`·`free_session_id` 중 정확히 하나만 존재하고 `session_id`와 같게 한다. 두 FK 모두 run 내부이며 상대 원본 기록에는 FK를 걸지 않는다.
- 승인 저장과 `context_json` 생성, 결과 확정과 `result_json` 생성은 각각 기존 회원/세션 잠금 및 같은 트랜잭션에 참여한다. 결과는 null일 때만 채우며 재시도로 기존 판정·상세를 덮어쓰지 않는다.
- 상세에는 양쪽 비교 시간·페이스, 같은 기준 경로의 1km/마지막 짧은 구간, 확인 가능한 ms/정수 초 차이·누적 격차, 개인 PB를 보존한다. 공개 상대의 정지 제외 시간·케이던스와 원본 GPS·프로필·소유자 ID는 API에 노출하지 않는다.
- 상대 삭제·비공개·탈퇴 뒤에도 이미 시작한 대결의 고정 상세는 유지한다. 본인 대결 삭제·탈퇴는 승인 FK를 통해 상세를 연쇄 삭제한다. 별도 TTL은 없다. 기존 승인에 상세가 없으면 과거 자료를 추정하지 않고 `LEGACY_NO_DETAIL`로 기존 승패만 제공한다.
- 계약: [고스트 결과 비교](<run/고스트 결과 비교 계약 - 2026-10-30.md>). GPS 등록 원본 자동 완주 연결은 별도 후속 정책이며 이 테이블이 그 기능을 구현하지는 않는다.

#### `run.free_ghost_starts` · `run.free_ghost_results` — 코스 없는 내 자유 기록 대결 (2026-10-27)

`V20261027_2100__run_free_ghosts.sql`로 추가한다. 등록 코스의 `course_attempts`·`ghost_starts`를 가짜 코스 ID로 채우지 않고 run 안의 세션과 연결한다. 두 테이블 모두 공통 `created_at`·`updated_at`을 갖는다.

- `free_ghost_starts`: `session_id UUID PK/FK→sessions ON DELETE CASCADE`, `member_id UUID`(인덱스), `reference_hash VARCHAR(64)`, `approval_json TEXT`. 승인·경로 조각·상대 재생·원본 ID·대결 비교 시간의 불변 자료를 저장한다. 승인과 새 세션은 같은 트랜잭션으로 생성한다. 원본 기록 FK·타 모듈 FK·코스 이벤트·기간 만료 컬럼은 없다.
- `free_ghost_results`: `session_id UUID PK/FK→free_ghost_starts ON DELETE CASCADE`, `finalized_at TIMESTAMPTZ`, `result_json TEXT`. `GHOST_RESULT_FREE_V1`을 저장하며 양수 거리의 일반 기록에도 같은 `ghost` 요약이 있다. `course`는 null이다. 유효한 0거리 종료는 개인 기록을 만들지 않고 별도 대결 판정만 보존한다.
- 기준 자료의 `CourseSnapshot`은 run 내부 공용 경로 DTO 이름이다. 자유 대결은 `courseId=null`, 버전 1, `breaks`(각 새 경로 조각 시작 인덱스)를 사용한다. 저장된 GPS 공백을 직선으로 채우거나 등록 코스를 생성하지 않는다. 기존 코스 DTO의 생략된 `breaks`는 빈 배열로 읽는다.
- 본인 대결 삭제/탈퇴는 세션 삭제를 통해 승인·결과를 연쇄 삭제한다. 상대 원본 삭제는 이미 승인된 자료를 바꾸지 않는다. 기존 등록 코스용 테이블·자료·보존 정책은 유지한다. [계약·구현](<run/내 자유 기록 고스트 계약·구현 - 2026-10-27.md>)

#### 코스 판정 결과 `course` (2026-10-20)

`run.records.result_json`의 Result에 선택 객체 `course`를 추가한다. 코스 러닝 기록에만 있고 자유 러닝은 없다(null). 필드: `courseId`, `courseName`(준비 때 저장한 달릴 때의 이름), `courseVersion`, `courseDistanceMeters`, `completed`, `reason`(`COMPLETED`·`START_NOT_CONFIRMED`·`FINISH_NOT_REACHED`·`DISTANCE_SHORT`), `recognizedDistanceMeters`, `progressPercent`(0~100), `completedAt`, `courseElapsedSeconds`, `courseMovingSeconds`, `reviewEligible`. 처리(`process`) 때 `course_attempts`의 경로 스냅샷으로 판정해 저장하고, `RunSessionEndedEvent`의 코스 필드는 이 값에서 채운다. 테이블 컬럼은 바뀌지 않는다. `summary_json`(목록 RecordSummary)에는 MY I1 카드용 요약 `course` = `courseId`·`courseName`·`completed`·`progressPercent`·`reviewEligible`만 넣는다(자유 러닝은 null). 이 요약·`courseName` 전에 저장된 코스 기록은 `V20261021_2000__run_record_summary_course.sql`이 `course_attempts.course_name`으로 채운다.

#### GPS 등록 원본 자동 완주 연결 (2026-11-02)

실제 구현 마이그레이션은 `V20261102_1000__run_gps_source_links.sql`·`V20261102_1001__course_gps_source_completions.sql`이다. 다른 모듈의 테이블을 읽거나 FK로 묶지 않고 등록/연결/해제 이벤트로 맞춘다.

```mermaid
erDiagram
    course_courses ||--o| course_gps_course_sources : course_id
    course_gps_course_sources ||..o| run_gps_source_links : registration_event
    run_records ||..o| run_gps_source_links : source_record_id_logical
    run_gps_source_links ||..o| course_gps_source_completion_receipts : linked_unlinked_events
    run_gps_source_links ||..o| ranking_course_ranking_entries : linked_unlinked_events
    run_gps_source_links ||..o| review_course_run_records : linked_unlinked_events
```

실선은 같은 스키마의 기존 FK, 점선은 이벤트 또는 ID의 논리 관계다. 원본 삭제 표시를 남겨야 하므로 `run.gps_source_links`에는 원본 세션/기록 FK도 없다.

| 저장 위치 | 실제 컬럼과 의미 |
| --- | --- |
| `run.gps_source_links` | `source_record_id UUID PK`, `course_id UUID UNIQUE`, `member_id`, `registration_event_id`, `snapshot_json TEXT`, `status VARCHAR(16)`(PENDING/LINKED/REJECTED/REMOVED), `failure VARCHAR(64)`, `performance_json TEXT`, `registered_at`, `completed_at`, `course_elapsed_seconds BIGINT`, `elapsed_ms BIGINT`, `linked_at`, `created_at`, `updated_at`. 대기 상태와 연결된 회원/코스에 부분 인덱스. |
| `run.gps_course_status_copies` | `course_id UUID PK`, `status VARCHAR(16)`, `source_version BIGINT`. 단조 버전 상태 복사본으로 늦은 비공개/삭제 이전 상태가 덮어쓰지 않는다. |
| `course.gps_course_sources` 추가 | `completion_snapshot_json TEXT NULL`. 최초 등록 또는 명시적 보완 시 발행한 불변 `GpsCourseRegisteredEvent` 자료. 스냅샷 저장과 아웃박스 발행은 같은 트랜잭션이며 기존 source_segments_json을 바꾸지 않는다. |
| `course.gps_source_completion_receipts` | `run_record_id UUID PK`, `course_id`, `member_id`, `course_elapsed_seconds BIGINT`, `applied BOOLEAN`, `removed BOOLEAN`, `created_at`, `updated_at`. 성과가 실제 더해졌는지와 삭제 선도착을 보존한다. 다른 스키마 FK 없음. 이벤트 ID 중복은 기존 course.processed_events에도 기록한다. |

- 원본 `run.records.result_json`·summary·GPS·등록 시각을 덮어쓰거나 개인 기록/코스 시도를 복제하지 않는다. 연결 원본의 시간은 전체 세션 총 소요 ms, 코스 성과의 완료 시각은 원본 종료 시각, 기간은 원본 최초 등록 시각이다.
- 연결 성과는 기존 course.course_completions·완주 통계, ranking.course_ranking_entries, review.course_run_records에 이벤트로 반영한다. 누적 거리 표·도전 수·현재 러너 수·유지 기간을 추가 집계하지 않는다.
- 원본 삭제/탈퇴 시 연결 상태는 REMOVED이며 원본 경로가 포함된 snapshot_json·performance_json을 비운다. 거절 시에도 snapshot_json을 비우고 사유만 남긴다. 이미 시작한 타인 대결의 고정 재생 자료는 기존 별도 승인에 남는다.
- 기존 자료 발행은 `app.course.gps-source-backfill.enabled`를 명시적으로 켜야 하며 기본 false다. 운영 자료는 이번 검증에서 변경하지 않았다.
- [이벤트·상태 API·고스트 시간축·검증](<run/GPS 등록 원본 자동 완주 연결 - 2026-11-02.md>)을 따른다.

#### 기기 SQLite와 서버 DB의 구분

앱의 `runs_v1.db`(현재 스키마 v4)는 별개다. 파일명은 기존 기기 기록을 유지하기 위해 바꾸지 않는다. 서버의 미종료 세션 관리 DB가 아니라 통신 없이 측정·저장·복구할 원본 저장소이며, 서버 확정 전후 화면은 같은 기록 ID로 합친다.

| 기기 테이블 | 저장 내용 |
| --- | --- |
| `sessions` | 계정·러닝 상태·복구 지점·업로드 대기/실패 상태, 서버 상세 `result`, 목록용 `summary` |
| `inputs` | `(session_id, seq)`별 원본 입력 JSON. 서버 등록 후에도 원본 유지 |
| `run_settings` | 계정별 음성 안내 설정 |
| `run_deletions` | `(owner, id)`별 삭제 ID와 서버 삭제 전송 대기 상태. 좌표·결과 없음 |
| `ghost_start_intents` | 측정 전 고스트 시작 요청·승인 확인 원장. ID PK·owner UNIQUE, 불변 intent JSON·승인 JSON·마지막 저장 OS 시계 JSON. 로컬 START 저장 때 sessions로 원자적으로 이동 |
| `ghost_closures` | `(id PK/FK→sessions ON DELETE CASCADE, owner)`별 코스 구간 종료 신호 재전송 대기. owner 인덱스. 본인 세션 삭제 시 함께 삭제 |

- v3는 `sessions.summary TEXT`만 추가한다. v1→v2의 계정별 설정·삭제 테이블 이관도 유지한다. 기존 원본·결과·등록 시각·삭제 ID를 삭제하거나 새 계산 버전으로 다시 쓰지 않는다.
- v4는 `sessions.ghost_context TEXT`(시작 요청+검증한 서버 승인/상대 파생 재생 자료), `recovery_anchor TEXT`(부팅 ID·시작 OS 경과 ms·저장 지점 OS 경과 ms)와 위 두 고스트 테이블을 추가한다. 새 checkpoint_ms와 시계 근거는 같은 쓰기로 저장한다. 기존 행은 null로 보존하며 종전 중단 마감 방식으로 복구한다. 상세 재생 자료는 목록용 summary에 포함하지 않는다.
- 승인된 고스트만 같은 부팅·마지막 저장 후 0~60,000ms의 신뢰 가능한 경과시간으로 재개한다. 중단 구간은 GAP 입력으로 보존하며 GPS/거리를 보충하지 않는다. 일시정지·코스 구간 종료·입력 순번과 원래 시작 시각을 유지한다. 초과/재부팅/불명확한 시계는 저장 checkpoint에서 INTERRUPTED로 마감한다. [기기 복구 구현](<run/고스트 기기 저장·60초 재개 구현 - 2026-10-27.md>)
- 자유 기록 대결은 같은 v4 저장소에 선택 `referenceHash`·null 코스 ID·FREE 승인/재생 버전과 경로 조각을 보존한다. 기존 v1 기기 JSON과 호환되며 등록 코스용 종료 신호는 생성하지 않는다. 0거리 대결도 판정을 조회할 때까지 동기화 대기로 보존하고 `/ghost/result`로 받은 승패를 표시한다. 일반 0거리 개인 기록의 목록/서버 제외 정책은 바꾸지 않는다.
- 종료 입력·종료 상태·업로드 대기·기기 계산 요약은 같은 SQLite 트랜잭션으로 저장한다. 서버 확인 시 상세 결과와 서버 요약·동기화 완료도 같은 갱신으로 저장한다. 결과 ID가 다르면 저장하지 않는다.
- 목록은 경로·랩을 제외한 `summary`와 상태 컬럼만 읽는다. 상세를 열 때 선택한 ID의 원본·서버 결과를 읽고, 동기화는 미전송 종료 기록만, 복구는 미종료 기록만 읽는다. 기존 기록의 요약이 비어 있으면 최초 조회에 한 번 생성한다. 저장된 서버 확정 결과가 있으면 그 값과 최초 등록 시각을 그대로 요약한다.
- 기기에 삭제된 ID는 생성 단계에서도 재사용하지 못한다. 삭제 뒤 도착한 서버 응답은 행을 재생성하거나 삭제된 메모리 기록을 갱신하지 않는다. 삭제 ID는 서버 반영 후에도 유지한다.

서버 테이블은 이번 기기 조회 변경으로 바뀌지 않아 추가 Flyway 마이그레이션이 필요하지 않다. 서버의 원본/요약 분리·멱등 등록·삭제/탈퇴 잠금은 위 3.6의 기존 구조를 사용한다.


#### GPS 선택 고도 원본 (2026-10-15)

기기 `inputs.payload`와 서버 `run.inputs.payload`에 `altitudeM`·`altitudeAccuracyM`(m) 선택 JSON 필드를 보존한다. 실제 측정 0m·음수 고도를 허용하며 누락은 null/필드 생략이다. 고도 정확도는 고도가 있을 때만 보존하며 0 이상이다. 기존 JSON의 필드 누락은 호환되고 기존 좌표·순번·거리 계산·등록 시각을 수정하지 않는다.

이 변경은 테이블 컬럼을 추가하지 않아 SQLite는 v3를 유지하고 Flyway 마이그레이션을 추가하지 않는다. 목록용 summary와 기존 Result의 2차원 경로는 확장하지 않으며 고도 원본은 상세 분석/course-source 후속 기능에서 사용할 수 있도록 원본에만 남긴다. 고도 수집 성공을 누적 상승고도나 코스 고도 프로필 계산 완료로 해석하지 않는다.

#### 자유 러닝 RESULT_V1 추가 통계 (2026-10-16)

`run.records.result_json`·`summary_json`에 `gpsGap` `{passed, version}`을 둔다(2026-10-27, F7 B6·결과 화면 "GPS 정확도 부족"). course의 `GpsGapRule.check`(정책 4.1 `공통 3 GPS 등록 끊긴 구간`)에 course-source와 같은 조각을 넣은 판단이다. 쓰기 트랜잭션 밖에서 부르므로 기록 처리가 끝난 직후 처리 작업자가 채우고(경로 읽기 → 판단 → 저장), 판단 전 기록·저장한 `version`이 지금 기준과 다른 기록은 `GpsGapWorker`(1분, ShedLock)가 다시 판단한다. 판단 전이면 null. 표 컬럼은 바뀌지 않는다.

`run.records.result_json`·`summary_json`과 기기 `sessions.result`·`summary`에 선택 `stats` 객체를 추가한다. 필드는 `version="RESULT_V1"`, `elevationGainM`(nullable m), `elevationPartial`(boolean), `bestLapNumber`(nullable), `bestLapPaceSecondsPerKm`·`bestPaceSecondsPerKm`(nullable 초/km)다. 실제 측정된 상승 없음은 0, 원본 없음/분석 불가는 null이다.

테이블 컬럼과 원본 payload는 바꾸지 않으므로 SQLite v3를 유지하고 Flyway 이관은 없다. 새 종료 요약과 새 서버 결과에 stats를 함께 보존한다. stats 없는 과거 서버 결과는 상세 읽기 시 원본으로 stats만 보완하며 DB 원본·기존 결과·최초 등록 시각·랭킹 이벤트는 바꾸지 않는다. 기기에 보존된 원본으로도 이전 서버 결과의 stats를 보완할 수 있다. 목록용 요약의 경로·원본 제외 원칙은 유지한다.

#### 상승 고도 기준 변경 · RESULT_V2 (2026-10-16)

stats의 구조와 테이블은 유지하고 새 계산의 `version`을 `RESULT_V2`로 기록한다. 별도 SQLite/Flyway 스키마 이관은 없다. 앱/서버 상세에서 원본이 남은 V1 결과의 stats만 계산해 표시하며 기존 원본·저장 결과·등록 시각·랭킹을 덮어쓰지 않는다. 원본 없는 이전 결과는 버전과 값을 보존한다. 새로 종료/등록하는 기록의 요약·상세에는 V2 stats를 저장한다.


#### 2026-11-03 추정 칼로리·기기 정리 확장

- `run.inputs.payload`: START에 선택 `weightKg`(20~300 유한값). 과거 누락값은 null, 원본을 소급 보완하지 않는다.
- `run.records.result_json` 및 `summary_json`의 `metrics`: 선택 `weightKg`, `estimatedCaloriesKcal`. 값은 시작 체중 × 서버 검증 총 주행 m / 1000이며 저장 정밀도를 유지한다. 서버 스키마/컬럼 변경은 없다. 공개 재생/비교 자료에는 추가하지 않는다.
- 기기 SQLite v6는 `sessions.guidance_state TEXT`(이번 세션 이탈 안내 억제·반복 시점·유예 시점)와 `withdrawn_run_owners(owner PRIMARY KEY)`를 추가한다. 후자는 삭제 이후 재생성 차단용 계정 식별자뿐이다.
- 성공한 탈퇴 시 현재 기기의 해당 owner에 속한 inputs, sessions, ghost_closures, ghost_start_intents, course_start_intents, run_settings, run_deletions를 한 트랜잭션으로 삭제한다. 다른 계정·일반 로그아웃에는 적용하지 않는다. owner가 있는 테이블의 INSERT/UPDATE 트리거로 늦은 저장을 차단한다. 체중 캐시도 별도로 지운다.
- v1~v5 원본·결과·등록 시각·계산 버전은 이관 때 보존한다. 체중/칼로리의 과거 기록 소급 계산은 하지 않는다.

#### `run.event_publication` · `run.shedlock` · `run.flyway_schema_history` — run 서비스 인프라 테이블 (2026-11-12)

run 서비스가 run 전용 DB에서 쓰는 아웃박스 · 스케줄 잠금 · 마이그레이션 이력이다. 구조는 common의 같은 이름 테이블과 같다(3.5). `V20261112_2000__run_service_outbox_shedlock.sql`이 서비스 분리 전에 미리 만들었다.

- `run.event_publication`: run 서비스의 Spring Modulith 아웃박스. run이 발행한 이벤트와, 브로커에서 받아 트랜잭션 안에서 다시 발행한 core 이벤트가 리스너마다 한 행씩 생기고, 처리를 마치면 지운다(`completion-mode: delete`). 앱을 다시 시작하면 남은 행을 다시 발행한다.
- `run.shedlock`: run 서비스의 스케줄 작업 잠금. 작업은 `common.event-monitor`, `common.event-retry`, `courseRunRelease`, `freeRunProcessing`, `gpsGapBackfill`, `run.gps-source-link`이다.
- `run.flyway_schema_history`: run 마이그레이션(`db/migration/run`)만의 이력. 분리 전 run 스키마는 모놀리스가 만들어 이력이 core DB의 `common.flyway_schema_history`에 있었다. 그래서 run 서비스는 처음 뜰 때 이 테이블만 만들고 `20261112.2000`까지는 적용된 것으로 본다(baseline). 이후 run 마이그레이션은 이 버전보다 뒤여야 한다.

### 3.7 notification

푸시 알림(F14) · 알림함(Figma F3 알림 센터, A2 종 아이콘)과 알림 설정(F4 `푸시 알림`). 다른 모듈을 호출하지 않고 이벤트만 받는다(`CourseExpiringSoonEvent`, `MemberWithdrawnEvent`). 알림을 만드는 일(이벤트 처리)과 보내는 일(발송 작업 `PushDispatcher`, 10초마다 · ShedLock)을 나눴다. 보내기는 네트워크라서, FCM이 느리거나 멈춰도 다른 모듈의 이벤트 처리가 밀리지 않는다. FCM 연동은 `PushSender`로 감싸고, 서비스 계정 키(`app.notification.fcm.credentials-location`)가 없으면 로그만 남기는 구현을 쓴다(개발 정책 2장).

#### `notification.device_tokens` — 기기 푸시 토큰

FCM 등록 토큰 하나가 기기 하나다. 앱이 로그인 · 실행할 때 `PUT /api/v1/notifications/tokens`로 다시 등록하고, 로그아웃할 때 `DELETE`로 지운다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | 회원 ID(member 모듈, FK 없음) |
| `token` | `VARCHAR(1024)` | | FCM 등록 토큰. 유일(`device_tokens_token_uk`) |
| `platform` | `VARCHAR(10)` | | `ANDROID` · `IOS` |
| `updated_at` | `TIMESTAMPTZ` | | 마지막으로 등록한 시각 |

- `device_tokens_member_id_idx`: `(member_id, updated_at DESC)`. 알림 만들 때 회원의 기기 찾기 · 오래된 기기 정리 · 탈퇴
- 같은 기기에 다른 계정이 로그인하면(같은 토큰) 예전 계정의 줄을 지우고 새 계정으로 등록한다. 한 회원에 10개까지 두고 넘으면 `updated_at`이 오래된 기기부터 지운다.
- FCM이 없는 토큰이라고 답하면(`UNREGISTERED` · `SENDER_ID_MISMATCH`) 발송 작업이 지운다. 토큰을 지우면 그 기기의 `deliveries`도 함께 지워진다.

#### `notification.notification_settings` — 알림 설정

회원당 한 줄. 행이 없으면 모두 켜져 있다(바꾸면 생긴다).

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `member_id` | `UUID` | | PK. 회원 ID(member 모듈) |
| `course_expiring_soon` | `BOOLEAN` | | `내 코스 만료 임박`(정책 공통 4). 끄면 그 뒤로 만드는 만료 임박 알림부터 휴대폰에 보내지 않는다. 알림은 알림함에 그대로 쌓인다(Figma AD7 "사용자가 F4에서 끈 유형은 알림센터에만 저장") |

#### `notification.notifications` — 알림(알림함 · 발송 기록)

회원에게 보낼 알림 한 건. 문구는 만들 때 정해 저장한다. 알림함(`GET /api/v1/notifications`)은 최근 30일 알림을 최신순으로 보인다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `id` | `UUID` | | PK |
| `member_id` | `UUID` | | 받는 회원 ID(member 모듈) |
| `kind` | `VARCHAR(40)` | | 알림 종류. 지금은 `COURSE_EXPIRING_SOON`뿐이다 |
| `dedupe_key` | `VARCHAR(200)` | | 같은 일이면 같은 값. 만료 임박은 `코스 ID/만료 시각/남은 날` |
| `title` · `body` | `VARCHAR(100)` · `VARCHAR(300)` | | 제목 · 본문. 예: `내 코스 만료 임박` · `‘한강 야경’ 코스가 7일 뒤 만료돼요.`(D-1은 `내일`, 구현 값) |
| `data` | `JSONB` | | 앱이 알림을 누를 때 쓰는 값(FCM data, 값은 모두 문자열). 만료 임박은 `{"type": "COURSE_EXPIRING_SOON", "courseId": "..."}` → B1 |
| `send_until` | `TIMESTAMPTZ` | | 이 시각까지 못 보내면 보내지 않는다. 만료 임박은 이벤트 발행 + 12시간(만료 시각을 넘지 않음) |
| `read_at` | `TIMESTAMPTZ` | ✓ | 알림함에서 읽은 시각. 비어 있으면 안 읽음(파란 점 · 종 아이콘 빨간 점). 알림을 누르거나 푸시를 눌러 열거나 `모두 읽음` |
| `created_at` | `TIMESTAMPTZ` | | 만든 시각. 알림함의 `12분 전` |

- `notifications_kind_dedupe_key_uk`: `UNIQUE (kind, dedupe_key)`. 같은 이벤트가 다시 와도 한 번만 만든다(개발 정책 5.4 삽입형). 완주로 만료가 연장되면 만료 시각이 바뀌어 다음 D-7 · D-1에 다시 알린다.
- `notifications_member_id_created_at_idx`: `(member_id, created_at DESC, id DESC)`. 알림함 목록(최신순) · 안 읽은 수 · 탈퇴 때 지우기
- 등록자가 탈퇴했거나 `send_until`이 지난 이벤트는 알림을 만들지 않는다. 설정을 껐으면 알림은 만들고 `deliveries`만 만들지 않는다.
- 30일 지난 알림은 매일 04:00(Asia/Seoul, ShedLock) 지운다(`deliveries`도 함께). 하루 한 번 하루치라 `created_at` 인덱스는 두지 않았다.
- 푸시의 data에는 저장한 `data`에 `notificationId`를 붙여 보낸다. 앱이 푸시를 눌러 열면 그 알림을 읽음으로 바꾼다.

#### `notification.deliveries` — 기기별 발송

알림 한 건 × 그 회원의 기기마다 한 줄. 알림을 만들 때 그 회원의 기기만큼 `PENDING`으로 만든다. 기기마다 따로 적어서, 한 기기만 실패해 다시 보낼 때 이미 받은 기기에는 또 보내지 않는다.

| 컬럼 | 타입 | NULL | 설명 |
| --- | --- | --- | --- |
| `notification_id` | `UUID` | | PK · FK `notifications.id`(`ON DELETE CASCADE`) |
| `device_token_id` | `UUID` | | PK · FK `device_tokens.id`(`ON DELETE CASCADE`) |
| `status` | `VARCHAR(10)` | | `PENDING`(보낼 차례를 기다림) · `SENT` · `FAILED`(다시 보내도 안 되는 메시지) · `EXPIRED`(`send_until`이 지났거나 그 사이 기기 주인이 바뀜) |
| `attempts` | `SMALLINT` | | 보낸 횟수 |
| `next_attempt_at` | `TIMESTAMPTZ` | | 다음에 보낼 시각. 잠깐의 실패(FCM 점검 · 한도 · 연결)면 1분 · 2분 · 4분 … 30분까지 늘린다 |
| `last_error` | `VARCHAR(200)` | ✓ | 마지막 실패 이유(예: `503 UNAVAILABLE`) |
| `sent_at` | `TIMESTAMPTZ` | ✓ | 보낸 시각 |

- `deliveries_pending_idx`: `(next_attempt_at)`, `PENDING`만. 발송 작업이 차례가 된 줄을 찾는다(한 번에 50줄).
- `deliveries_device_token_id_idx`: `(device_token_id)`. 토큰을 지울 때 CASCADE가 찾는다.
- 발송 작업은 트랜잭션 없이 줄마다 결과 UPDATE 한 번으로 끝낸다(보내는 동안 DB 연결 · 잠금을 붙잡지 않는다). 잠깐의 실패가 3번 이어지면 FCM이 멈춘 것으로 보고 그 차례를 멈춘다.

#### `notification.withdrawn_members` — 탈퇴 회원

ranking · review의 같은 이름 테이블과 같다(3.3).

- `MemberWithdrawnEvent`를 받으면 이 행을 남기고 그 회원의 알림(발송 줄 포함) · 기기 토큰 · 설정을 지운다.
- 탈퇴 회원이 등록한 코스는 남아 만료 임박 이벤트가 계속 올 수 있다. 받지 않는다. 탈퇴 뒤에도 남은 액세스 토큰(1시간)으로 오는 토큰 등록 · 설정 요청은 `COMMON-002`다.
