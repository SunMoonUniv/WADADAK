# 와다닥 백엔드

Spring Boot 4.1 · Spring Modulith 2.1 · Java 21 · PostgreSQL 17 + PostGIS 3.5 · RabbitMQ.
구조·규칙은 [`개발 정책 v3.md`](../개발%20정책%20v3.md)를 따른다.

## 구성

서비스 2개로 나뉘어 배포된다(개발 정책 11.3). 둘 다 안에서는 Spring Modulith 모듈로 나눈다.

| 서비스 | Gradle | 모듈 | DB |
| --- | --- | --- | --- |
| core | `services:core` | member · course · ranking · review · notification | PostgreSQL + PostGIS (모듈별 스키마) |
| run | `services:run` (코드는 `modules:run`) | run | PostgreSQL (`run` 스키마) |

- 공유 jar: `libs:common-core` · `common-region` · `common-storage`, 이벤트 계약 `libs:event`, run이 쓰는 core 계약 `libs:course-api` · `libs:ranking-api`
- run → core 동기 호출은 내부 API(`/internal/v1/**`)로 하고, 서비스 사이 이벤트는 RabbitMQ로 주고받는다(각 서비스의 `EventBrokerConfig`).
- 공용 서버에서는 게이트웨이(Caddy)가 `/api/v1/runs/**`를 run, 나머지를 core로 보낸다([`deploy/README.md`](../deploy/README.md)).

## 로컬 실행

1. DB · 사진 저장소: `docker compose up -d` (PostGIS 5433, RustFS 9000)
2. JWT 키(최초 1회, Git Bash):
   ```sh
   mkdir -p .local/jwt
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out .local/jwt/private.pem
   openssl pkey -in .local/jwt/private.pem -pubout -out .local/jwt/public.pem
   ```
   `.local/`은 커밋하지 않는다. 운영은 `JWT_PUBLIC_KEY_LOCATION`·`JWT_PRIVATE_KEY_LOCATION`으로 같은 키 쌍을 넘긴다.
3. `./gradlew :services:core:bootRun` (8080). run API(`/api/v1/runs/**`)까지 쓰려면 run 서비스도 띄운다: `./gradlew :services:run:bootRun --args='--server.port=8081'` (core 주소는 `CORE_API_URL`, 기본 `http://localhost:8080`). 로컬에는 게이트웨이가 없어 앱이 run API를 부르려면 run 포트를 따로 가리켜야 한다. 브로커 없이 뜨므로 core ↔ run 이벤트는 오가지 않는다
4. Swagger: http://localhost:8080/swagger-ui.html

DB는 로컬 PostgreSQL과 겹치지 않게 5433 포트를 쓴다. 접속 정보는 `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`로 바꾼다.

사진 저장소는 S3 호환 RustFS다(`STORAGE_*`로 바꾼다). 서버는 업로드 폼과 사진 주소에 `STORAGE_PUBLIC_URL`(기본 `http://localhost:9000`)을 쓴다. 에뮬레이터 앱으로 로컬 서버에 사진을 올리려면 `STORAGE_PUBLIC_URL=http://10.0.2.2:9000`으로 띄운다.

로그인은 실제 소셜 검증이다. 카카오 앱 ID는 기본값이 들어 있어 따로 넘기지 않아도 된다(`KAKAO_APP_ID`로 바꾼다). 앱 없이 API만 시험하려면 가짜 소셜 검증으로 띄운다: `./gradlew :services:core:bootRun --args='--app.member.social.fake=true'`. 이때 `POST /api/v1/members/auth/login`에 `{"provider": "KAKAO", "token": "아무문자열"}`을 보내면 그 문자열이 소셜 ID가 된다.

운영은 `prod` 프로필로 띄운다. 스텁·가짜 소셜 검증이 켜져 있으면 기동이 실패한다. `APPLE_CLIENT_IDS`·`GOOGLE_CLIENT_IDS`를 넘긴다.

## 공용 서버

`https://api.leedohyunn8n.shop` (Swagger: [`/swagger-ui.html`](https://api.leedohyunn8n.shop/swagger-ui.html)). main에 머지되면 core는 core PC, run은 run PC에 자동 배포된다(`services/core/Dockerfile` · `services/run/Dockerfile`, `backend.yml`의 deploy 작업). 서버 PC 준비·운영은 [`deploy/README.md`](../deploy/README.md).

## 테스트

`./gradlew test` — Docker가 떠 있어야 한다(Testcontainers).

- `ModularityTests` · `RunServiceModularityTests`: 서비스별 모듈 경계 검사(`verify()`)
- `{Module}ModuleTests`: 모듈 단독 기동(`@ApplicationModuleTest`)
- `InternalApiContractTests`: core 내부 API와 계약 jar의 HTTP 구현체가 맞는지
- `EventBrokerTests`(core · run): 서비스 사이 이벤트가 RabbitMQ로 오가는지(Testcontainers)
- `RunServiceApplicationTests`: run 서비스가 run 마이그레이션만 적용한 빈 DB에서 뜨는지

## 모듈 추가 체크

- 공개 인터페이스·DTO·에러 코드는 모듈 루트, 나머지는 `internal/`
- `internal/`은 기능별 하위 패키지로 나눈다. 예: member는 `auth`(로그인·가입·토큰) · `account`(회원 계정·`MemberApi` 구현) · `social`(소셜 토큰 검증). 컨트롤러·서비스·DTO는 그 기능 폴더에 함께 둔다.
  - 하위 패키지끼리 쓰는 타입만 `public`으로 둔다. 다른 모듈은 `public`이어도 `internal`에 접근할 수 없다(`verify()`가 막는다).
- 공개 인터페이스 스텁: `internal/{기능}/{Xxx}ApiStub` + `StubImplementation` + `app.stub.{module}: true`
- 마이그레이션: `db/migration/{module}/V{yyyyMMdd_HHmm}__{module}_{설명}.sql`, 첫 파일에서 `CREATE SCHEMA {module};`. 같은 PR에서 [`DB 구조.md`](../DB%20구조.md)를 고친다.
- 공간 컬럼(SRID 4326, JTS 타입): 반경 검색용은 `geography`라서 `@Column(columnDefinition = "geography(Point,4326)")`를 붙인다. 경로 판정용 `geometry`(`LineString` 등)는 그대로 매핑된다. PostGIS는 `public`에 있어 함수·타입에 스키마 이름을 붙이지 않는다.
- Swagger 그룹: 모듈 `internal`에 `GroupedOpenApi` 빈(`/api/v1/{prefix}/**`)
- 단독 기동 테스트: `@ApplicationModuleTest` + `@ActiveProfiles("test")` + `@Import(TestcontainersConfiguration.class)`
