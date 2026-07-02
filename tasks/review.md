# Backend 리뷰 작업표

status: active
track: MAT-22-industry-master-internal-bulk-upsert-api

이 문서는 `mate-backend` review workflow가 관리한다.

## 사용 원칙

- 리뷰 workflow는 변경 파일을 먼저 확인한다.
- 발견사항은 심각도, 파일 위치, 수정 여부를 함께 기록한다.
- 리뷰에서 나온 수정은 사용자 승인 후 별도 구현/수정 slice로 진행한다.

## 현재 리뷰 대기

- 없음

---

## Review. MAT-22 industry master internal bulk upsert API

### Context preflight

- Linear issue `MAT-22` is identified from branch `feat/MAT-22-industry-master-internal-bulk-upsert-api`.
- Linear issue `MAT-22` is moved to `In Review` with `phase:inspect`, `repo:mate-backend`, and `current-focus` labels after review fixes passed.
- `implementation_plan.md`, `tasks/implement.md`, and `tasks/test.md` point to `MAT-22-industry-master-internal-bulk-upsert-api`.
- Previous `tasks/review.md` was for `MAT-7-industry-master-backend`; it had no pending review item and is rolled over to this track.
- Actual git status includes tracked workflow document updates and untracked MAT-22 internal industry web adapter production/test files.

### [x] P2. DTO 길이 제한이 DB 컬럼보다 넓어 400 계약을 우회할 수 있음

#### Finding

`IndustryMasterBulkUpsertItemRequest`가 API boundary에서 허용하는 길이가 실제 `industries` 컬럼보다 넓다. 예를 들어 request DTO는 `code` 50자, `classificationCode` 50자, `classificationName` 200자, `baseLawName` 500자, `baseLawArticle` 500자를 허용하지만, DB는 각각 `VARCHAR(20)`, `VARCHAR(20)`, `VARCHAR(100)`, `VARCHAR(200)`, `VARCHAR(200)`이다.

이 값들은 `@Valid`를 통과한 뒤 controller가 `IndustryMasterUseCase.upsertAll()`로 넘기므로, 잘못된 internal request가 400 `INVALID_INPUT_VALUE`로 떨어지지 않고 PostgreSQL 길이 오류를 통해 generic 500으로 보일 수 있다. MAT-22 설계의 "잘못된 요청은 400" 계약과 어긋난다.

#### Evidence

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/request/IndustryMasterBulkUpsertRequest.kt:75-104`
- `mate-api/src/main/resources/db/migration/V6__industry_master_schema.sql:4-11`

#### Proposed fix

- DTO의 `@Size(max = ...)`와 Swagger `maxLength`를 DB 컬럼 길이에 맞춘다.
  - `code`: 20
  - `classificationCode`: 20
  - `classificationName`: 100
  - `baseLawName`: 200
  - `baseLawArticle`: 200
  - `name`, `baseLawUrl`은 현재 DB와 맞으므로 유지한다.
- controller test에 각 초과 길이 값이 400 `C001`로 거절되고 use case를 호출하지 않는 boundary test를 추가한다.

#### Fix status

- Fixed.
- `IndustryMasterBulkUpsertItemRequest`의 `@Size`와 Swagger `maxLength`를 `industries` DB 컬럼 길이에 맞췄다.
- `IndustryMasterInternalControllerTest`에 `code`, `classificationCode`, `classificationName`, `baseLawName`, `baseLawArticle` 초과 길이 요청이 400 `C001`로 거절되고 use case를 호출하지 않는 boundary test를 추가했다.
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test --tests '*IndustryMasterInternalControllerTest'`
- PASS: `./gradlew test`

### Review validation

- Static review performed across MAT-22 internal controller, request/response DTOs, web mapper, controller tests, existing internal security config, global exception handling, OpenAPI customizer, industry application service, and industry persistence adapter.
- PASS: `./gradlew test --tests '*IndustryMasterInternalControllerTest'`
- PASS: `./gradlew test`
- PASS: `git diff --check`; Git still warns that `AGENTS.md`, `implementation_plan.md`, `tasks/implement.md`, `tasks/review.md`, and `tasks/test.md` may be converted from LF to CRLF when Git touches them.
- Wiki Update Check: no new long-lived doc or lesson needed. The fix keeps the already approved MAT-22 HTTP validation contract aligned with the existing DB schema.
