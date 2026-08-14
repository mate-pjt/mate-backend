# MAT-91 관리자 공고 조회와 작업 감사 API

```yaml
status: approved
readiness: ready
active_track: MAT-91-admin-bid-notice-query-api
linear_issue: MAT-91
repos:
  - mate-backend
  - mate-admin
workflow: design
phase: approved
owner: design
baseline: origin/main@4c21b1f
database_migration: required
```

## 1. 목표

실제 나라장터 수집 데이터로 Mate Admin의 공고 목록과 상세 화면을 완성한다.

- 공개 공고 조회 결과를 재사용해 사용자 화면과 관리자 화면의 공고 값이 어긋나지 않게 한다.
- 관리자 목록에는 운영 판단에 필요한 품질 요약과 최신 수집 정보를 추가한다.
- 상세 화면은 한 개의 거대한 API가 아니라 독립적인 section API를 조합한다.
- 공고 기본정보, 첨부파일, 구매품목, 개찰·낙찰, 품질, 수집 이력, 관리자 작업 이력이 서로의 실패에 영향을 주지 않게 한다.
- 기존 수동 재수집 명령의 접수와 최종 결과를 append-only 감사 이벤트로 보존한다.
- 원문 JSON, 나라장터 다운로드 URL, credential과 민감한 query를 API와 로그에 노출하지 않는다.

## 2. 사용자 화면 계약

관리자 상세는 다음 section으로 구성한다.

```text
공고 정보
구매품목
첨부파일
개찰·낙찰
수집·운영
```

- `공고 정보`는 기존 공개 공고 상세 API를 사용한다.
- `구매품목`, `첨부파일`, `개찰·낙찰`은 기존 독립 API를 사용한다.
- `수집·운영`은 관리 요약, 품질 이슈, 수집 trace, 관리자 감사 이벤트를 각각 독립 호출한다.
- JSON 원문 탭과 원문 미리보기 API는 만들지 않는다.
- `payload_json`, `request_params` 전체는 DB에만 보존하고 외부 응답에 포함하지 않는다.
- 기존 공고 상세의 나라장터 외부 링크는 JSON 원문이 아니므로 유지하되 UI 문구를 `나라장터 바로가기`로 바꾼다.

## 3. 비목표

- 관리자 JWT cookie, session, permission, CSRF
- 일반 공고 전체 재수집, 제외, 복원 명령 신설
- 품질 이슈의 영속 queue와 해결 workflow
- JSON 원문 본문 조회 또는 미리보기
- 첨부파일 원천 URL 공개
- 기존 공개 공고 API의 응답 계약 변경
- 기존 Collection Run, 공통 Job, 원문 처리 상태 모델 변경

운영 관리자 인증은 조회 화면의 실제 동작을 검증한 뒤 별도 작업으로 진행한다. 현재 `/api/v1/admin/**`의 내부 인증 계약과 로컬 optional 인증을 유지하며 브라우저 코드에 내부 token을 저장하지 않는다.

## 4. HTTP API

### 4.1 관리자 목록

```http
GET /api/v1/admin/bid-notices
```

공개 `GET /api/v1/bid-notices`와 같은 검색, 정렬, pagination, 알 수 없는 query 거부 계약을 재사용한다.

각 item은 공개 공고 목록 item과 다음 관리자 요약을 함께 제공한다.

```json
{
  "notice": {
    "id": 318,
    "bidNtceNo": "R26BK...",
    "bidNtceOrd": "000",
    "noticeName": "예시 공고",
    "industryDisplayName": "소프트웨어사업자 외 1개",
    "orderingRegionName": "충청북도 청주시"
  },
  "management": {
    "dataQualityStatus": "INCOMPLETE",
    "qualityIssueCount": 2,
    "qualityIssueCodes": [
      "NOTICE_PUBLISHED_AT_MISSING",
      "CONTRACT_METHOD_MISSING"
    ],
    "latestCollectionRunId": 10,
    "lastCollectedAt": "2026-08-13T04:27:08+09:00",
    "lastEnrichedAt": "2026-08-13T04:27:25+09:00",
    "updatedAt": "2026-08-13T04:27:08+09:00",
    "revision": "318:1786553228550",
    "exclusionStatus": "INCLUDED",
    "availableActions": ["RECOLLECT_PURCHASE_ITEMS"]
  }
}
```

목록 응답에는 품질 이슈 상세, source trace, 감사 이벤트, 첨부파일, 구매품목과 낙찰결과를 포함하지 않는다.

### 4.2 관리 요약

```http
GET /api/v1/admin/bid-notices/{bidNoticeId}/management-summary
```

응답:

```json
{
  "bidNoticeId": 318,
  "dataQualityStatus": "ACTION_REQUIRED",
  "qualityIssueCount": 1,
  "qualityIssueCodes": ["A_VALUE_RECONCILIATION_REQUIRED"],
  "latestCollectionRunId": 10,
  "lastCollectedAt": "2026-08-13T04:27:08+09:00",
  "lastEnrichedAt": "2026-08-13T04:27:25+09:00",
  "updatedAt": "2026-08-13T04:27:08+09:00",
  "revision": "318:1786553228550",
  "exclusionStatus": "INCLUDED",
  "availableActions": ["RECOLLECT_BASE_AMOUNT", "RECOLLECT_A_VALUE"]
}
```

`availableActions`에는 실제 Backend 명령이 존재하고 공고 유형·상태상 실행할 수 있는 작업만 포함한다. 권한 판단은 후속 관리자 인증에서 한 번 더 적용한다.

### 4.3 품질 이슈

```http
GET /api/v1/admin/bid-notices/{bidNoticeId}/quality-issues
```

품질 규칙 수가 제한된 deterministic 결과이므로 pagination하지 않는다.

```json
{
  "bidNoticeId": 318,
  "status": "ACTION_REQUIRED",
  "issueCount": 1,
  "issues": [
    {
      "code": "A_VALUE_RECONCILIATION_REQUIRED",
      "label": "A값 확인 필요",
      "description": "공고와 기초금액 응답의 A값을 확인해야 합니다.",
      "severity": "WARNING"
    }
  ],
  "revision": "318:1786553228550"
}
```

### 4.4 수집 trace

```http
GET /api/v1/admin/bid-notices/{bidNoticeId}/source-traces?page=0&size=20
```

- 기본 size는 20, 최대 size는 100이다.
- 최신 `updatedAt DESC, processingJobId DESC`로 안정 정렬한다.
- 응답은 일반 page metadata를 포함한다.

각 item에는 다음 안전한 metadata만 포함한다.

- operation, source endpoint 이름, request key
- source payload ID, processing Job ID, Collection Run ID
- Job 상태와 처리 시도 횟수
- 전체·성공·실패·제외 item 수
- 안전한 오류 코드와 정제된 오류 메시지
- fetchedAt, updatedAt

`payload_json`, `request_params`, service key, Authorization, 첨부파일 원천 URL은 포함하지 않는다.

WINDOW 보강 원문은 공고 한 건만의 전용 원문이 아닐 수 있으므로, 응답의 의미를 `해당 공고가 포함된 실행과 operation의 처리 근거`로 정의한다.

### 4.5 관리자 감사 이벤트

```http
GET /api/v1/admin/bid-notices/{bidNoticeId}/audit-events?page=0&size=20
```

- 기본 size는 20, 최대 size는 100이다.
- `occurredAt DESC, id DESC`로 정렬한다.

응답 item:

```json
{
  "id": 120,
  "action": "RECOLLECT_PURCHASE_ITEMS",
  "manualExecutionId": "8ee7b510-2274-4d79-adce-2112375d3568",
  "actorPrincipal": "internal-api",
  "actorOperatorId": null,
  "result": "ACCEPTED",
  "safeSummary": "구매품목 수동 재수집 요청이 접수되었습니다.",
  "errorCode": null,
  "occurredAt": "2026-08-13T05:12:03+09:00"
}
```

일반 GET, 탭 이동, 새로고침은 감사 이벤트를 만들지 않는다.

## 5. 기존 section API 재사용

다음 API는 새 관리자 facade로 감싸지 않고 그대로 사용한다.

```http
GET /api/v1/bid-notices/{bidNoticeId}
GET /api/v1/bid-notices/{bidNoticeId}/purchase-items
GET /api/v1/bid-notices/{bidNoticeId}/attachments
GET /api/v1/bid-notices/{bidNoticeId}/attachments/{attachmentId}/content
GET /api/v1/bid-notices/{bidNoticeId}/bid-results
GET /api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/participants
```

첨부파일 목록에는 원천 URL이 없으며, 지원 형식만 content endpoint를 통해 inline 미리보기한다. 나머지는 동일 content endpoint에서 attachment disposition으로 다운로드한다.

## 6. Application 책임 분리

하나의 `AdminBidNoticeQueryService`에 모든 조회와 조립을 넣지 않는다.

### 6.1 목록

`AdminBidNoticeListQueryService`

```text
공개 BidNoticeQueryUseCase 목록 조회
→ 현재 page의 공고 ID 추출
→ AdminBidNoticeListMetadataPort bulk 조회
→ AdminBidNoticeQualityProjector 적용
→ 공개 item과 관리자 요약 결합
```

- 공개 조회 SQL과 mapper를 복제하지 않는다.
- metadata는 page 전체를 한 번에 조회하며 공고별 N+1 query를 만들지 않는다.
- page가 비어 있으면 metadata 조회를 생략한다.

### 6.2 관리 요약

`AdminBidNoticeManagementQueryService`

- 활성 공고 존재를 검증한다.
- `AdminBidNoticeManagementFactsPort`에서 수집·보강 사실을 읽는다.
- 품질 projector와 action policy를 조합해 관리 요약을 반환한다.

### 6.3 품질

`AdminBidNoticeQualityQueryService`

- 조회 사실을 `AdminBidNoticeQualityFactsPort`에서 가져온다.
- 순수 `AdminBidNoticeQualityProjector`에 전달한다.
- DB query, HTTP DTO 생성, 시간 포맷을 projector에 넣지 않는다.

### 6.4 Source trace

`AdminBidNoticeSourceTraceQueryService`

- page 입력값을 검증한다.
- `AdminBidNoticeSourceTraceQueryPort`의 bounded page 결과를 그대로 application result로 변환한다.
- trace의 공고·Run·operation 문맥 불변식을 검증한다.

### 6.5 감사 이벤트

`AdminAuditEventQueryService`

- `AdminAuditEventQueryPort`에서 공고 대상 이벤트 page를 조회한다.
- raw command payload를 읽거나 응답하지 않는다.

`AdminAuditEventRecorder`

- 명령 서비스가 전달한 승인된 event command를 append한다.
- actor, action, command ID, target, result와 안전한 요약만 저장한다.
- 감사 이벤트를 비즈니스 서비스가 직접 jOOQ로 저장하지 않게 한다.

### 6.6 공통 policy와 mapper

- `AdminBidNoticeQualityProjector`: 품질 이슈와 최종 상태 계산
- `AdminBidNoticeActionPolicy`: 실제 실행 가능한 관리자 action 계산
- `AdminBidNoticeResponseMapper`: application result를 HTTP DTO로 변환

Controller는 path/query 변환, use case 호출, `CommonResponse` 조립만 담당한다. 품질 분기, SQL, 감사 저장과 trace 조립을 Controller에 넣지 않는다.

## 7. Persistence 구조

### 7.1 조회 adapter

기능 목적에 따라 port와 query를 분리하되 같은 jOOQ adapter가 여러 좁은 port를 구현하는 것은 허용한다.

- 목록 metadata는 공고 ID 집합에 대한 bulk query다.
- 관리·품질 facts는 현재 공고 상태, 최신 Run, enrichment 상태, 기초금액/A값 상태를 조회한다.
- source trace는 operation별 연결 구조를 SQL에서 명시적으로 조합한다.
- 감사 이벤트는 공고 ID와 page 조건으로만 조회한다.

jOOQ record와 DB enum 문자열은 adapter 밖으로 노출하지 않는다.

### 7.2 최신 Run과 수집 시각

- `latestCollectionRunId`: 활성 `nara_collection_run_notices` 중 최신 연결
- `lastCollectedAt`: 해당 공고가 관찰된 최신 공고 목록 원문 시각
- `lastEnrichedAt`: 면허제한, 참가가능지역, 구매품목, 기초금액/A값, 결과 수집 중 가장 최근 처리 시각
- `updatedAt`: `bid_notices.updated_at`
- `revision`: 공고 ID와 `updated_at` epoch millisecond를 결합한 읽기 전용 값

기존 공고처럼 수집 근거가 없으면 값을 추측하지 않고 null로 반환한다.

## 8. 품질 판정

초기 규칙은 현재 DB 사실로 확실히 판단 가능한 항목만 사용한다.

- `SOURCE_JOB_FAILED`
- `SOURCE_JOB_PARTIALLY_PROCESSED`
- `PARTICIPATION_REGION_FETCH_FAILED`
- `PARTICIPATION_REGION_PENDING`
- `LICENSE_LIMIT_FETCH_FAILED`
- `LICENSE_LIMIT_PENDING`
- `REGION_MAPPING_REVIEW_REQUIRED`
- `A_VALUE_RECONCILIATION_REQUIRED`
- `NOTICE_PUBLISHED_AT_MISSING`
- `CONTRACT_METHOD_MISSING`
- `COLLECTION_RUN_ATTENTION_REQUIRED`

상태 우선순위:

```text
수집·Job 최종 실패 존재       → COLLECTION_FAILED
운영자 검토 필요 issue 존재   → ACTION_REQUIRED
필수·보강 데이터 미완료       → INCOMPLETE
issue 없음                    → HEALTHY
```

목록의 issue code 요약과 상세 품질 API는 같은 projector를 사용한다. Job이나 신규 필드가 없다는 이유만으로 C006을 반환하지 않고 품질 이슈로 표현한다.

## 9. 감사 이벤트 DB 계약

신규 migration은 `admin_audit_events`를 생성한다.

주요 컬럼:

```text
id BIGSERIAL PK
action VARCHAR(50) NOT NULL
command_id UUID NOT NULL
target_type VARCHAR(50) NOT NULL
target_id BIGINT NOT NULL
actor_principal VARCHAR(100) NOT NULL
actor_operator_id BIGINT NULL
result VARCHAR(20) NOT NULL
safe_summary VARCHAR(1000) NOT NULL
error_code VARCHAR(100) NULL
occurred_at TIMESTAMPTZ NOT NULL
created_at TIMESTAMPTZ NOT NULL
```

제약:

- action은 현재 `RECOLLECT_PURCHASE_ITEMS`, `RECOLLECT_BASE_AMOUNT`, `RECOLLECT_A_VALUE`만 허용한다.
- target type은 현재 `BID_NOTICE`만 허용한다.
- result는 `ACCEPTED`, `COMPLETED`, `FAILED`만 허용한다.
- `target_id`는 `bid_notices(id)`를 `ON DELETE RESTRICT`로 참조한다.
- `actor_operator_id`는 nullable이며 `platform_operators(id)`를 `ON DELETE RESTRICT`로 참조한다.
- 공용 내부 token 호출은 `actor_principal=internal-api`, `actor_operator_id=NULL`로 기록한다.
- 실제 관리자 JWT 도입 후 같은 컬럼에 운영자 ID를 연결한다.
- `(action, command_id)`마다 ACCEPTED는 최대 한 건이다.
- `(action, command_id)`마다 COMPLETED 또는 FAILED terminal event는 합쳐서 최대 한 건이다.

accepted와 terminal row는 서로 갱신하지 않는 append-only 기록이다. 동일 event 재시도는 멱등 성공하고, 같은 command에 반대 terminal 결과를 쓰려 하면 C006 정합성 오류로 거부한다.

## 10. 감사 이벤트 기록 위치

기존 `manualExecutionId: UUID`를 새로운 감사 command ID로 재사용한다.

### 10.1 구매품목 수동 재수집

```text
수동 요청 저장
→ 같은 transaction에서 ACCEPTED event append
→ 기존 AFTER_COMMIT trigger 흐름
→ 성공 확정 transaction에서 COMPLETED append
또는
→ 최종 실패 확정 transaction에서 FAILED append
```

### 10.2 기초금액·A값 수동 재수집

```text
target type에 따라 action 결정
→ 수동 요청 저장과 ACCEPTED event append
→ 기존 Job 처리
→ terminal 상태 변경과 COMPLETED/FAILED event append
```

감사 append 실패 시 해당 명령 상태 변경도 함께 rollback해 명령 결과와 감사 이력이 어긋나지 않게 한다. recovery나 중복 callback은 DB unique와 동일 event 검증으로 멱등 처리한다.

## 11. Web 경계

Controller는 역할에 따라 나눈다.

- `AdminBidNoticeQueryController`: 목록과 관리 요약
- `AdminBidNoticeOperationsQueryController`: 품질, source trace, 감사 이벤트

각 Controller는 request 검증과 DTO 변환만 수행한다. application service가 Web DTO나 `ResponseEntity`에 의존하지 않는다.

오류 계약:

- 양수가 아닌 공고 ID, 잘못된 page/size: C001
- 없는 공고 또는 soft-delete된 공고: 404
- 알 수 없는 목록 query: C001
- DB count 음수, Job item count 모순, trace의 Run·operation 연결 모순: C006
- 일부 section 조회 실패는 그 API만 실패하며 다른 section 응답에는 영향을 주지 않는다.

## 12. Mate Admin 연결

`mate-admin`은 현재 미커밋 작업을 보존하고 공고 feature 범위만 수정한다.

### 12.1 Domain과 API client

- 관리자 목록 item과 management summary 타입을 분리한다.
- quality issues, source trace page, audit event page를 각각 독립 타입으로 둔다.
- `BidNoticeOriginalPreview`와 원문 preview API client를 제거한다.
- 기존 public detail의 `originalNotice.noticeUrl`은 `나라장터 바로가기`에만 사용한다.
- attachments는 기존 attachment list/content client로만 조회한다.

### 12.2 상세 탭과 lazy loading

```text
overview
purchase-items
attachments
bid-results
operations
```

- 최초 상세 진입은 public detail과 management summary만 병렬 호출한다.
- 탭을 열 때 해당 section API를 호출한다.
- `operations`는 quality, source traces, audit events를 독립적으로 병렬 호출한다.
- 한 section이 실패해도 성공한 section은 그대로 표시하고 해당 section에만 오류와 재시도 command를 보여준다.
- source trace와 audit event는 각각 별도 pagination 상태를 가진다.
- 참가업체는 결과 row를 펼칠 때 기존 participants API를 호출한다.

### 12.3 원문 UI 제거

- `첨부·원문` 탭을 `첨부파일`로 바꾼다.
- JSON 원문 카드, 미리보기 상태 badge, 원문 미리보기 버튼을 제거한다.
- source payload ID, Job ID, Run ID와 안전한 오류는 `수집·운영`의 source trace에서만 보여준다.
- 첨부파일은 preview 지원 형식에만 미리보기 버튼을 표시하고 모든 파일에 다운로드를 제공한다.

### 12.4 관리자 수동 재수집 명령

`management-summary.availableActions`에 포함된 기존 명령만 화면에 노출한다.

- `RECOLLECT_PURCHASE_ITEMS`: 기존 구매품목 수동 재수집 API와 접수 결과 UI를 재사용한다.
- `RECOLLECT_BASE_AMOUNT`: 기존 기초금액 수동 재수집 API에 `targetType=BASE_AMOUNT`를 전달한다.
- `RECOLLECT_A_VALUE`: 같은 API에 `targetType=A_VALUE`를 전달한다.
- action마다 별도의 멱등 키, 제출 중, 접수 성공, 제출 실패 상태를 가진다.
- 한 action 제출 중에는 해당 action만 비활성화하고 다른 조회 section과 명령은 유지한다.
- POST 실패는 명령 영역에만 표시하며 상세 조회 section을 실패시키지 않는다.
- `ACCEPTED` 응답은 비동기 처리가 끝났다는 뜻이 아니므로 기존 조회값을 완료 상태로 미리 바꾸지 않는다.
- 접수 결과에는 요청 ID, 수동 실행 ID, Collection Run ID와 중복 여부를 표시할 수 있다.
- 명령 접수 후 감사 이력과 관리 요약은 현재 route의 조회 경계에서 다시 확인하되, SvelteKit `invalidate`가 fetch 한 건이 아니라 의존하는 `load` 함수를 재실행한다는 점을 숨기지 않는다.

idempotency key는 같은 화면 문맥에서 실패한 요청을 재전송할 때 재사용하고, 새로운 사용자 명령에는 새로운 UUID를 사용한다. 구매품목·기초금액·A값 명령 사이에는 키와 제출 상태를 공유하지 않는다.

## 13. 구현 Slice

### Slice 1: Backend 관리자 조회 수직 Slice

```text
관리자 목록
+ management summary
+ quality issues
+ source traces
→ application use case 분리
→ public query 재사용
→ bulk/facts/trace persistence adapter
→ 실제 PostgreSQL 응답 확인
```

이 Slice가 끝나면 감사 이력을 제외한 모든 관리자 조회 section이 실제 데이터로 동작한다.

### Slice 2: Backend append-only 감사 Slice

```text
DB migration
→ audit append/query port와 adapter
→ 기존 수동 요청 ACCEPTED 연결
→ 기존 terminal 처리 COMPLETED/FAILED 연결
→ audit-events 조회 API
```

기존 명령 동작과 Airflow trigger 계약은 변경하지 않는다.

### Slice 3: Mate Admin API 연결

```text
관리자 목록 API 전환
→ 상세 section client 분리
→ 탭별 lazy load와 오류 격리
→ 첨부파일 탭 전환
→ JSON 원문 UI 제거
→ 수집·운영 실제 데이터 연결
```

세 Slice는 같은 기능 범위에서 순서대로 진행한다. Backend가 준비되기 전에 Admin에 가짜 성공 응답이나 임시 원문 API를 만들지 않는다.

## 14. 구현 자가 점검

각 Slice 구현 후 에이전트는 테스트 실행 전에 승인 계획과 diff를 항목별로 대조한다.

- Controller에 품질 계산, SQL, 감사 저장 로직이 들어가지 않았는가
- 한 Service가 목록·상세·trace·감사 책임을 모두 갖지 않는가
- application port가 jOOQ record나 Web DTO를 노출하지 않는가
- 목록 metadata가 N+1 query를 만들지 않는가
- 품질 목록과 상세이 같은 projector를 사용하는가
- raw payload, request params, credential, 원천 URL이 응답·로그에 노출되지 않는가
- 감사 이벤트가 명령 상태 변경과 같은 transaction에서 기록되는가
- 중복 callback과 반대 terminal 결과가 구분되는가
- Admin 탭 하나의 실패가 전체 상세 화면을 무너뜨리지 않는가
- 기존 public API, 수집 Job, Airflow trigger 계약이 바뀌지 않았는가
- 긴 클래스, 중복 mapper, 거대한 private 함수가 생기지 않았는가

구조상 책임이 커지면 기능별 component, projector, policy, mapper 또는 좁은 adapter로 분리한다. 단순히 파일 수를 늘리기 위한 추상화는 만들지 않는다.

## 15. 구현 검증

구현 workflow는 계획과 diff를 대조한 뒤 기본 실행 가능성을 확인한다.

Backend:

```bash
cd mate-api
./gradlew clean compileKotlin -Pkotlin.daemon.jvmargs=-Xmx2048m --max-workers=1
./gradlew compileTestKotlin -Pkotlin.daemon.jvmargs=-Xmx2048m --max-workers=1
./gradlew test --tests '*MateApiApplicationTests' -Pkotlin.daemon.jvmargs=-Xmx2048m --max-workers=1
./gradlew ktlintCheck --max-workers=1
git diff --check
.agents/bin/workflow check
```

Admin:

```bash
npm run check
npm run lint
npm run build
git diff --check
```

실제 로컬 PostgreSQL 공고로 다음 연결을 확인한다.

- 관리자 목록의 품질 요약과 최신 Run
- 관리 요약과 품질 이슈의 동일 projector 결과
- 최신 공고의 source trace와 과거 공고의 null 안전성
- 수동 재수집의 ACCEPTED와 terminal 감사 이벤트 연결
- raw payload와 credential 비노출
- 상세 탭별 독립 로딩과 section 오류 격리
- 첨부파일 미리보기·다운로드와 나라장터 바로가기

구체적인 테스트 파일과 반례는 별도 test workflow가 production 코드, 승인 계약과 실제 diff를 독립적으로 분석해 결정한다.

## 16. 후속 작업

- 관리자 JWT HttpOnly cookie, permission, CSRF
- 일반 공고 재수집·보강 재처리·제외·복원 command
- 품질 issue queue와 해결 workflow
- 감사 이벤트 보존 기간과 운영 export 정책
