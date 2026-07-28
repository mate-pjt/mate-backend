# MAT-41 기초금액 원문 접수, 비동기 처리와 조회 모델

```yaml
status: approved
readiness: ready
active_track: MAT-41-base-amount-processing
linear_issue: MAT-41
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

나라장터 공사 기초금액 원문을 기존 공고 목록, 면허제한, 참가가능지역과 같은 공통 원문 처리 Job 구조로 수집한다.

```text
Airflow가 나라장터 기초금액 API 호출
-> Backend에 원문 JSON 전달
-> 원문 JSON + 공통 Job을 한 transaction에서 저장
-> commit 후 jobId만 실행 대기열에 제출
-> 공통 worker가 DB에서 처리권 선점
-> transaction 밖에서 파싱과 검증
-> 짧은 finalizer transaction에서
   기초금액 + A 정보 + item 실패 + Job 최종 상태를 함께 확정
-> Airflow는 readiness를 polling
-> 처리 완료 후 operation complete 호출
```

핵심 정책은 다음과 같다.

- `collectionRunId`는 원문과 Job의 실행 추적, readiness, operation complete 집계에 유지한다.
- 기초금액 원문의 공고 연결은 현재 Collection Run의 공고 목록으로 제한하지 않는다.
- `bidNtceNo + bidNtceOrd`로 전체 활성 `bid_notices`에서 공고를 찾는다.
- `LICENSE_LIMIT`와 `PARTICIPATION_REGION`의 현재 Run 범위 정책은 변경하지 않는다.
- 정상 0건 원문도 공통 Job `PROCESSED`다.
- Job 성공과 공고별 기초금액 공개 상태는 서로 다른 사실로 관리한다.
- 공고가 저장될 때 기초금액과 A 상태 행을 미리 만든다.
- 공사 기초금액 API를 기본 수집 경로로 사용한다.
- A 전용 API는 A 정보가 불완전한 공고의 복구와 백필에만 사용한다.
- 현재 A 합계 계산과 투찰 추천은 구현하지 않는다.
- 목록과 상세 조회는 새 정규화 테이블을 사용하도록 이전하고, 중복되는 `bid_notices` 컬럼은 마지막 Contract 단계에서 제거한다.
- operation 전체 실패를 명시적으로 닫는 공통 failure API도 MAT-41에 포함한다.

## 1. 현재 코드와 변경 경계

### 1.1 이미 존재하는 구조

현재 main에는 다음 공통 원문 처리 구조가 있다.

- `nara_source_payload_processing_jobs`
  - 처리 상태
  - 처리 token
  - 시도 횟수와 재시도 시각
  - 성공, 실패, 제외 item 수
- `NaraSourcePayloadJobDispatcher`
- `NaraSourcePayloadJobCoordinator`
- DB 조건부 UPDATE 기반 claim
- Job 종류별 Policy, Handler, PreparationService, PreparedResult, Finalizer
- stale `PROCESSING`, `RETRY_WAIT`, `RECEIVED` 복구 scheduler
- Collection Run readiness와 operation complete

`NaraCollectionRunOperation.BASE_AMOUNT`와 `BidNoticeEnrichmentType.BASE_AMOUNT`는 이미 enum과 DB check constraint에 예약되어 있다.

아직 없는 것은 다음이다.

- `NaraSourcePayloadType.BASE_AMOUNT`
- 기초금액 원문 테이블
- 기초금액/A 정규화 테이블
- 기초금액 Job Policy와 Handler
- 기초금액 접수, 재확인 대상 조회와 A 복구 경로
- `BASE_AMOUNT` readiness와 complete 구현
- operation failure 종료 API
- 새 정규화 테이블 기반 목록/상세 read model

### 1.2 기존 Run 범위 정책과 다른 점

면허제한과 참가가능지역은 공고 목록 Run에 포함된 공고만 반영한다.

기초금액은 별도 5분 수집 Run과 단건 재확인 Run에서 처리하므로 해당 Run의 `nara_collection_run_notices`가 비어 있을 수 있다. 따라서 기초금액은 현재 Run 공고 수를 기준으로 정상 여부를 판단하지 않는다.

```text
BASE_AMOUNT
-> 전체 bid_notices에서 bidNtceNo + bidNtceOrd로 연결

LICENSE_LIMIT / PARTICIPATION_REGION
-> 기존처럼 현재 Collection Run의 공고 범위로 제한
```

`NaraCollectionRunService.validateEnrichmentContext()`의 현재 “기준 공고 0건 + Job 존재 = C006” 규칙에 `BASE_AMOUNT`를 넣지 않는다.

## 2. 목표와 비목표

### 2.1 목표

- 공사 기초금액 원문 JSON을 멱등하게 보존한다.
- 공통 Job으로 비동기 처리하고 서버 재시작과 중복 실행에 안전하게 복구한다.
- 기초금액과 A 공개 상태를 독립적으로 표현한다.
- 기초금액 API가 제공하는 공식 금액과 비율을 손실 없이 정규화한다.
- A 구성 항목을 테이블 기반 정의로 관리한다.
- 공식 응답에 새 필드가 생기면 자동 계산하지 않고 검토 대상으로 기록한다.
- 정상 0건, item 일부 실패, 페이지 전체 실패를 구분한다.
- 미공개 기초금액을 입찰마감 전후의 합의된 주기로 재확인한다.
- A 정보가 불완전한 경우에만 A 전용 API로 복구할 수 있게 한다.
- Airflow가 operation 성공과 실패를 명시적으로 종료할 수 있게 한다.
- 목록과 상세 조회가 새 기초금액/A 상태를 제공하게 한다.

### 2.2 비목표

- 물품, 용역 기초금액 API 지원
- 예정가격 15개 생성 또는 예정가격 예측
- A 합계 자동 계산
- 투찰가격, 낙찰하한가와 추천금액 계산
- 공식 문서의 새 필드를 자동 승인하는 기능
- 관리자 화면
- 기초금액 변경 이력 전용 정규화 테이블
- 모든 과거 원문을 무제한 재처리하는 기능
- `LICENSE_LIMIT`와 `PARTICIPATION_REGION`의 Run 범위 정책 변경
- stale `PENDING` Collection Run을 자동 종료하는 범용 sweeper

## 3. 수집 흐름

### 3.1 일반 기초금액 수집

Airflow는 5분마다 공사 기초금액 API를 호출한다. 조회 범위는 최근 10분 `inptDt` 구간으로 잡아 5분을 겹치게 한다. 주기는 설정값으로 둔다.

```text
10:30 실행
-> 10:20~10:30 입력분 조회

10:35 실행
-> 10:25~10:35 입력분 조회
```

겹친 데이터는 `requestKey`, 공고 식별키와 source 입력시각 비교로 멱등 처리한다.

일반 수집 Run:

```text
collection_mode = INCREMENTAL
operation = BASE_AMOUNT
source_operation = BASE_AMOUNT
request_scope = WINDOW
```

공식 API가 정상 0건을 반환해도 원문을 Backend에 전달한다.

```text
원문 item_count = 0
공통 Job = PROCESSED
operation = 정상 완료 가능
특정 공고의 UNCHECKED 상태 = 변경하지 않음
```

### 3.2 미공개 기초금액 단건 재확인

일반 수집과 별도 Airflow task 또는 DAG로 실행한다.

```text
Backend가 재확인 시각이 된 공고 목록 반환
-> Airflow가 공고번호별로 기초금액 API 호출
-> 원문을 Backend에 전달
-> readiness polling
-> operation complete
```

재확인 Run:

```text
collection_mode = INCREMENTAL
operation = BASE_AMOUNT
source_operation = BASE_AMOUNT
request_scope = BID_NOTICE
target_bid_notice_id = 확인 대상 공고 ID
requested_bid_ntce_no / requested_bid_ntce_ord = 요청한 공고 식별키
```

Backend가 재확인 대상 0건을 반환하면 Collection Run을 만들지 않고 Airflow task를 성공 종료한다.

단건 응답이 0건이면:

```text
공통 Job = PROCESSED
기초금액 상태 = UNCHECKED 유지
last_checked_at = 이번 정상 확인 시각
next_check_at = 다음 정책 시각
```

### 3.3 A 전용 복구

기초금액 API의 `bidPrceCalclAYn=Y`인데 필수 A 구성값이 비어 있거나 유효하지 않을 때만 A 전용 API를 사용한다.

```text
source_operation = A_VALUE
request_scope = BID_NOTICE
collection_operation = BASE_AMOUNT
payload_type = BASE_AMOUNT
```

A 전용 복구는 별도 Run을 사용한다. 같은 공통 Handler가 `source_operation`으로 기초금액 원문과 A 전용 원문을 구분한다.

`A_VALUE` 원문은 기초금액 자체를 덮어쓰지 않고 A 상태와 구성 항목만 복구한다.

## 4. 상태 모델

### 4.1 기초금액 공개 상태

| 상태 | 의미 |
|---|---|
| `UNCHECKED` | 아직 기초금액을 받지 못했고 자동 재확인 대상이다. |
| `PUBLISHED` | 기초금액이 공개되어 정상 저장됐다. |
| `RECHECK_EXHAUSTED` | 입찰마감 후 30일까지 확인했지만 받지 못해 자동 재확인을 종료했다. |

`RECHECK_EXHAUSTED`는 영구 폐기가 아니다. 이후 일반 수집이나 수동 백필에서 값이 발견되면 `PUBLISHED`로 복구할 수 있다.

### 4.2 A 획득 상태

| 상태 | 의미 |
|---|---|
| `WAITING_BASE_AMOUNT` | 기초금액을 아직 받지 못해 A 여부도 판단하지 못했다. |
| `APPLICABILITY_UNKNOWN` | 기초금액은 정상 저장했지만 `bidPrceCalclAYn`을 확인하지 못해 A 적용 여부를 확정하지 못했다. |
| `NOT_APPLICABLE` | 기초금액 API가 `bidPrceCalclAYn=N`으로 응답했다. |
| `PUBLISHED` | A 적용 공고이며 공식 구성 항목을 정상 저장했다. |
| `RECONCILIATION_REQUIRED` | A 적용 공고지만 공식 구성 항목이 누락되거나 유효하지 않아 A 전용 복구가 필요하다. |
| `RECHECK_EXHAUSTED` | 복구 기간까지 A 정보를 완성하지 못해 자동 확인을 종료했다. |

### 4.3 상태 전이

| 사건 | 기초금액 상태 | A 획득 상태 |
|---|---|---|
| 공고 최초 저장 | `UNCHECKED` | `WAITING_BASE_AMOUNT` |
| 일반 WINDOW 정상 0건 | 변경 없음 | 변경 없음 |
| 단건 재확인 정상 0건 | `UNCHECKED` 유지 | `WAITING_BASE_AMOUNT` 유지 |
| 기초금액 발견, A 적용 여부 누락/비정상 | `PUBLISHED` | `APPLICABILITY_UNKNOWN` |
| 기초금액 발견, A=N | `PUBLISHED` | `NOT_APPLICABLE` |
| 기초금액 발견, A=Y, 구성 정상 | `PUBLISHED` | `PUBLISHED` |
| 기초금액 발견, A=Y, 구성 불완전 | `PUBLISHED` | `RECONCILIATION_REQUIRED` |
| 입찰마감 후 30일까지 기초금액 없음 | `RECHECK_EXHAUSTED` | `RECHECK_EXHAUSTED` |
| 네트워크/HTTP 실패 | 변경 없음 | 변경 없음 |
| 종료 후 늦게 정상 데이터 발견 | `PUBLISHED`로 복구 | 응답에 따라 다시 확정 |

새로운 미승인 응답 필드가 발견됐다는 사실만으로 현재 A 획득 상태를 낮추지 않는다. 새 필드 검토와 기존 공식 A 데이터의 정상 여부는 별개다.

### 4.4 향후 A 계산 상태

A 획득과 A 합계 계산은 다른 개념이다. `bid_notice_a_values`에는 향후 계산을 위한 다음 컬럼을 준비한다.

```text
calculation_status = NOT_REQUESTED | CALCULATED | CALCULATION_FAILED
calculated_amount
calculation_rule_version
calculated_at
```

MAT-41에서는 계산하지 않으며 `NOT_REQUESTED`를 유지한다. 외부 read model에는 아직 계산 상태를 노출하지 않는다.

## 5. DB 모델

### 5.1 `bid_notice_base_amount_source_payloads`

나라장터가 반환한 원문 JSON 한 요청을 그대로 보존한다.

| 컬럼 | 의미 |
|---|---|
| `id` | 원문 ID |
| `processing_job_id` | 공통 Job 1:1 FK, NOT NULL |
| `collection_run_id` | 수집 실행 FK |
| `collection_operation` | 항상 `BASE_AMOUNT` |
| `source_operation` | `BASE_AMOUNT` 또는 `A_VALUE` |
| `request_scope` | `WINDOW` 또는 `BID_NOTICE` |
| `request_key` | 멱등 요청 식별키 |
| `request_params` | 비밀값을 제외한 요청 조건 JSON |
| `target_bid_notice_id` | 단건 재확인 대상 공고, WINDOW는 NULL |
| `requested_bid_ntce_no` | 단건 요청 공고번호 |
| `requested_bid_ntce_ord` | 단건 요청 공고차수 |
| `item_count` | 원문 item 수 |
| `payload_json` | 수정하지 않은 원문 JSON |
| `fetched_at` | Airflow가 조회한 시각 |
| 감사 컬럼 | `created_at`, `updated_at`, `deleted_at` |

제약:

- `processing_job_id` unique + FK `ON DELETE RESTRICT`
- `request_key` unique
- `WINDOW`은 target 식별값이 없어야 한다.
- `BID_NOTICE`는 `target_bid_notice_id`, 요청 공고번호와 차수가 모두 있어야 한다.
- `collection_operation = BASE_AMOUNT`
- `A_VALUE`는 `request_scope = BID_NOTICE`만 허용한다.
- 같은 Run, source operation, target 공고의 활성 단건 원문 중복을 막는다.

### 5.2 `bid_notice_base_amount_source_payload_failures`

원문 item 단위 실패를 보존한다.

| 컬럼 | 의미 |
|---|---|
| `source_payload_id` | 실패가 발생한 원문 |
| `item_index` | 원문 item 위치 |
| `bid_ntce_no`, `bid_ntce_ord` | 읽을 수 있는 경우의 공고 식별값 |
| `target_bid_notice_id` | 단건 요청 대상 |
| `error_code`, `error_field`, `error_message` | 실패 원인 |
| `raw_item_json` | 실패 item 원문 |
| `resolution_status` | `OPEN` 또는 `RESOLVED` |
| `resolved_at` | 재처리 성공 시각 |

`source_payload_id + item_index`를 멱등 upsert 기준으로 사용한다.

페이지 envelope 자체를 해석하지 못하면 item 실패를 억지로 만들지 않는다. batch failure 준비 결과를 만들고 finalizer가
Job을 `FAILED`, `succeeded=0`, `failed=item_count`, `excluded=0`과 안전한 오류 메시지로 원자적으로 확정한다.

### 5.3 `bid_notice_base_amounts`

공고별 현재 기초금액 상태와 공식 값을 저장한다. 활성 공고당 한 행이다.

| 컬럼 그룹 | 컬럼 |
|---|---|
| 연결 | `bid_notice_id` unique |
| 상태 | `publication_status` |
| 핵심 금액 | `base_amount`, `evaluation_base_amount`, `pure_construction_cost`, `available_amount` |
| 공개 정보 | `base_amount_opened_at`, `source_input_at` |
| 예비가격 | `reserve_price_range_begin_rate`, `reserve_price_range_end_rate` |
| 평가 정보 | `difficulty_coefficient` |
| 기준율 | `other_general_expense_base_rate`, `general_management_base_rate`, `profit_base_rate`, `labor_cost_base_rate` |
| A 외 관련 비용 | `environment_conservation_cost`, `subcontract_payment_guarantee_fee` |
| 기타 | `remark1`, `remark2`, `bid_classification_no` |
| 재확인 | `last_checked_at`, `next_check_at`, `recheck_ended_at`, `recheck_end_reason` |
| 근거 | `last_source_payload_id` |
| 감사 | 생성, 수정 시각 |

`base_amount`, 금액 컬럼은 `BIGINT`, 비율과 계수는 충분한 정밀도의 `NUMERIC`을 사용한다. 음수일 수 없는 금액에는 check constraint를 둔다.

`bid_notice_base_amounts`는 `bid_notices`와 생명주기를 함께하며 독립적으로 soft-delete하지 않는다. 공고마다 평생 한 행을 유지하고 `bid_notice_id`에 일반 unique를 둔다.

### 5.4 `bid_notice_a_values`

공고별 A 적용과 획득 상태를 저장한다. 활성 공고당 한 행이다.

| 컬럼 그룹 | 컬럼 |
|---|---|
| 연결 | `bid_notice_id` unique |
| 획득 | `acquisition_status`, `is_applicable`, `a_value_opened_at` |
| 계산 준비 | `calculation_status`, `calculated_amount`, `calculation_rule_version`, `calculated_at` |
| 출처별 최신성 | `last_base_amount_source_at`, `last_a_value_fetched_at`, 출처별 fingerprint와 원문 ID |
| 재확인 | `last_checked_at`, `next_check_at`, `recheck_ended_at`, `recheck_end_reason` |
| 근거 | `last_source_payload_id` |
| 감사 | 생성, 수정 시각 |

불변식:

- `WAITING_BASE_AMOUNT`와 `APPLICABILITY_UNKNOWN`에서는 `is_applicable`이 NULL이다.
- `NOT_APPLICABLE`에서는 `is_applicable=false`다.
- `PUBLISHED`와 `RECONCILIATION_REQUIRED`에서는 `is_applicable=true`다.
- 계산되지 않은 상태에서는 계산 금액과 규칙 버전이 NULL이다.

`bid_notice_a_values`도 `bid_notices`와 생명주기를 함께하며 독립적으로 soft-delete하지 않는다. 공고마다 평생 한 행을 유지하고 `bid_notice_id`에 일반 unique를 둔다.

`BASE_AMOUNT` 안의 기초금액과 A snapshot 최신성은 모두 `inptDt`로 비교한다. `bssamtOpenDt`는 기초금액 공개일시일 뿐 최신성 버전으로 사용하지 않는다.

`A_VALUE` snapshot은 원문의 `fetched_at`으로 최신성을 비교한다. `a_value_opened_at`에는 실제 `bidPrceCalclAOpenDt`만 저장하며 `bssamtOpenDt`를 저장하지 않는다.

같은 출처와 같은 최신성 시각의 공식 값이 다르면 비결정적 충돌이다. 이를 출처 병합 이후에도 판정할 수 있도록 출처별 공식 필드 fingerprint와 마지막 원문 ID를 저장한다.

### 5.5 `bid_notice_a_value_component_definitions`

A 구성 항목의 공식 의미와 포함 규칙을 테이블로 관리한다.

| 컬럼 | 의미 |
|---|---|
| `id` | 정의 버전 ID |
| `component_code` | API와 무관한 공식 구성항목 코드, 검토 중에는 NULL |
| `source_amount_field` | 나라장터 금액 필드명 |
| `component_name` | 사람이 확인한 항목명, 검토 중에는 NULL 가능 |
| `review_status` | `APPROVED`, `NEEDS_REVIEW`, `REJECTED` |
| `inclusion_mode` | `ALWAYS_WHEN_A_APPLIES` 또는 `SOURCE_FLAG`, 미승인 시 NULL |
| `source_flag_field` | 조건부 포함 여부 필드 |
| `effective_from`, `effective_to` | 공식 적용 기간 |
| `official_source`, `official_version` | 공식 근거 |
| `first_seen_at` | 처음 발견한 시각 |
| `first_detected_source_operation` | 실제 후보를 처음 발견한 API |
| `first_detected_source_payload_id` | 첫 발견 원문 |
| `first_detected_item_index` | 첫 발견 item 위치 |
| 승인/거절 감사 컬럼 | 승인자, 승인 시각, 거절 시각 |

공식 구성항목은 API와 무관하게 한 번만 정의한다. 기초금액 API와 A 전용 API가 같은 필드를 제공하면 같은 정의와 같은 공고 component 행을 upsert한다.

승인된 정의의 같은 `component_code + effective_from` 버전은 중복 저장하지 않는다. `component_code`가 NULL인 여러 미승인 후보를 허용하도록 이 unique는 `component_code IS NOT NULL`인 행에만 적용한다.

같은 `source_amount_field + effective_from` 버전은 검토 상태와 발견 API에 관계없이 중복 저장하지 않는다. 따라서 같은 미승인 필드를 두 API에서 발견해도 후보는 한 건이다.

기존 정의를 덮어쓰지 않고 적용 기간을 닫은 뒤 새 버전을 추가한다.

공식 seed는 실제 API 처리 중 발견한 후보가 아니므로 `first_detected_source_operation`, `first_detected_source_payload_id`, `first_detected_item_index`를 NULL로 둔다. 운영 중 발견된 후보만 최초 발견 API와 원문 위치를 기록한다.

초기 seed:

| 구성항목 코드 | 금액 필드 | 이름 | 포함 방식 | 조건 필드 |
|---|---|---|---|---|
| `NATIONAL_PENSION` | `npnInsrprm` | 국민연금보험료 | 항상 | 없음 |
| `HEALTH_INSURANCE` | `mrfnHealthInsrprm` | 국민건강보험료 | 항상 | 없음 |
| `LONG_TERM_CARE_INSURANCE` | `odsnLngtrmrcprInsrprm` | 노인장기요양보험료 | 항상 | 없음 |
| `RETIREMENT_MUTUAL_AID` | `rtrfundNon` | 퇴직공제부금비 | 항상 | 없음 |
| `OCCUPATIONAL_SAFETY_HEALTH` | `sftyMngcst` | 산업안전보건관리비 | 항상 | 없음 |
| `SAFETY_MANAGEMENT` | `sftyChckMngcst` | 안전관리비 | 항상 | 없음 |
| `QUALITY_MANAGEMENT` | `qltyMngcst` | 품질관리비 | 응답 flag | `qltyMngcstAObjYn` |
| `STANDARD_MARKET_UNIT_PRICE` | `smkpAmt` | 표준시장단가금액 | 응답 flag | `smkpAmtYn` |

`envCnsrvcst`와 `scontrctPayprcePayGrntyFee`는 기초금액 관련 비용이지만 A 구성 항목이 아니므로 정의 seed에 넣지 않는다.

### 5.6 `bid_notice_a_value_components`

승인된 정의를 실제 공고에 적용한 결과를 저장한다.

| 컬럼 | 의미 |
|---|---|
| `a_value_id` | 공고 A 행 FK |
| `component_definition_id` | 적용한 정의 버전 FK |
| `amount` | 공식 응답 원화 금액. 제외 항목의 빈 금액은 NULL 가능 |
| `included` | 해당 공고의 A 합산 대상 여부 |
| `source_flag_value` | 조건부 포함 원문 값 |
| `source_payload_id` | 근거 원문 |

활성 `a_value_id + component_definition_id`를 unique로 둔다.

`included`는 NOT NULL이다. `included=true`이면 `amount`가 반드시 필요하고, `included=false`이면 숫자 금액을 그대로 보존하거나 빈 금액을 NULL로 저장할 수 있다. 금액 `"0"`은 정상적인 0원이다.

미승인 `NEEDS_REVIEW` 필드는 공고별 component 행을 만들지 않는다. 원문 JSON과 정의 후보 한 행만 남긴다.

### 5.7 정의 승인 후 재처리

새 항목은 자동 승인하지 않는다.

```text
새 응답 필드 발견
-> 정의 테이블에 NEEDS_REVIEW 한 행 저장
-> 구조화 경고 로그
-> 사람이 공식 문서 확인
-> APPROVED 또는 REJECTED
```

`REJECTED`도 행을 유지해 같은 필드가 매번 새 후보로 등록되는 것을 막는다.

승인 시 전체 역사를 동기 요청에서 스캔하지 않는다.

`bid_notice_a_value_component_reprocess_requests`를 실행 장부로 둔다.

| 컬럼 | 의미 |
|---|---|
| `component_definition_id` | 새 승인 정의 |
| `reprocess_from_at` | 공식 `effective_from`, 없으면 `first_seen_at` |
| `status` | `PENDING`, `PROCESSING`, `COMPLETED`, `FAILED` |
| `last_source_payload_id` | batch cursor |
| 처리 건수와 오류 | 진행 상황 |
| 실행 시각 | 시작, 완료, 수정 시각 |

승인 transaction은 정의 갱신과 재처리 요청 생성을 함께 처리하고 즉시 반환한다. 별도 scheduler가 원문 ID 순서로 제한된 batch를 재처리한다.

- 공식 `effective_from` 이후 원문만 대상
- 공식 적용일이 없으면 `first_seen_at` 이후만 대상
- 승인된 필드가 실제로 존재하는 item만 반영
- 이미 같은 정의 버전이 적용된 공고는 멱등 처리
- 서버 재시작 후 cursor에서 재개
- `REJECTED`는 재처리 요청을 만들지 않음

관리자 UI는 만들지 않는다. internal review API만 제공한다.

## 6. 공식 API 필드 매핑

공사 기초금액 API `getBidPblancListInfoCnstwkBsisAmount`의 다음 필드를 정규화한다.

| 원문 필드 | 의미 | 저장 위치 |
|---|---|---|
| `bidNtceNo`, `bidNtceOrd` | 공고 식별키 | 공고 연결과 원문 |
| `bidClsfcNo` | 입찰분류번호 | 기초금액 행과 원문 |
| `bidNtceNm` | 공고명 | 교차 검증과 원문 |
| `bssamt` | 기초금액 | `bid_notice_base_amounts` |
| `bssamtOpenDt` | 기초금액 공개일시 | `bid_notice_base_amounts` |
| `rsrvtnPrceRngBgnRate`, `rsrvtnPrceRngEndRate` | 예비가격 범위 | `bid_notice_base_amounts` |
| `evlBssAmt` | 평가기준금액 | `bid_notice_base_amounts` |
| `dfcltydgrCfcnt` | 난이도계수 | `bid_notice_base_amounts` |
| `etcGnrlexpnsBssRate` | 기타경비기준율 | `bid_notice_base_amounts` |
| `gnrlMngcstBssRate` | 일반관리비기준율 | `bid_notice_base_amounts` |
| `prftBssRate` | 이윤기준율 | `bid_notice_base_amounts` |
| `lbrcstBssRate` | 노무비기준율 | `bid_notice_base_amounts` |
| `envCnsrvcst` | 환경보전비 | `bid_notice_base_amounts` |
| `scontrctPayprcePayGrntyFee` | 하도급대금지급보증수수료 | `bid_notice_base_amounts` |
| `bssAmtPurcnstcst` | 기초금액 순공사원가 | `bid_notice_base_amounts` |
| `usefulAmt` | 가용금액 | `bid_notice_base_amounts` |
| `rmrk1`, `rmrk2` | 공개 비고 | `bid_notice_base_amounts` |
| `inptDt` | 나라장터 입력일시 | 최신값 판정 |
| `bidPrceCalclAYn` | A 적용 여부 | `bid_notice_a_values` |
| A 구성 금액과 flag | 공식 A 구성 | component 정의와 공고별 component |

A 전용 API `getBidPblancListBidPrceCalclAInfo`는 다음을 복구한다.

- 공고번호와 차수
- 기본 A 구성 금액
- 품질관리비와 적용 여부
- 표준시장단가금액과 적용 여부
- `bidPrceCalclAOpenDt`
- 예정가격결정방법명과 공고게시일시는 원문 보존 및 교차 검증에 사용

API는 최종 A 합계를 제공하지 않는다. MAT-41에서는 구성 항목만 저장한다.

### 6.1 알 수 없는 필드 탐지

Parser는 typed 필드만 읽고 끝내지 않고 각 item의 원문 field map도 함께 본다.

- 위 공식 기초금액 일반 필드는 알려진 필드 allowlist로 관리한다.
- 승인/검토/거절된 A 후보 필드는 API와 무관한 정의 테이블에서 읽는다.
- 둘 어디에도 없는 새 필드는 정의 테이블에 `NEEDS_REVIEW`로 한 번만 등록한다.
- 새 필드의 값을 자동으로 A에 포함하거나 공고별 정규화 행으로 만들지 않는다.

`bssamt`처럼 이미 알려진 일반 필드는 A 후보로 오인하지 않는다.

## 7. 공고 연결, 분류번호와 정정

### 7.1 공고 연결

모든 기초금액/A item은 전체 활성 `bid_notices`에서 다음 key로 찾는다.

```text
bid_ntce_no = item.bidNtceNo
bid_ntce_ord = item.bidNtceOrd
deleted_at IS NULL
```

공고가 없으면 `NOTICE_NOT_FOUND` item 실패다. 범위 제외로 세지 않는다.

단건 `BID_NOTICE` 응답에서 요청 공고번호와 같고 차수만 다른 item은 나라장터 API 특성상 정상적인 추가 응답이므로 제외 건수로 집계한다. 공고번호 자체가 다르거나 식별값을 읽을 수 없으면 API 계약 위반 item 실패다.

원문은 보존하고 failure를 `OPEN`으로 남긴다. 이후 공고가 저장되면 재처리 대상이 될 수 있다.

### 7.2 입찰분류번호

확인한 공사 기초금액 185,923건에서는 `bidClsfcNo=0`만 관찰됐다.

MVP 정규화 모델은 공고와 기초금액 1:1로 유지한다.

- `"0"`은 정상 처리
- blank 또는 non-zero는 조용히 덮어쓰지 않고 item 실패와 검토 로그
- 원문은 항상 보존
- 실제 다중 분류 사례가 확인되면 별도 N:1 migration을 설계

### 7.3 중복과 최신값

같은 공고번호와 차수에 대해:

- 같은 `inptDt`와 같은 값: 정상 중복, 현재 행 유지
- 더 오래된 `inptDt`: 현재 값을 뒤로 되돌리지 않고 정상 처리
- 더 새로운 `inptDt`와 값 변경: 현재 행 갱신, 원문은 모두 보존, 변경 경고 기록
- 같은 `inptDt`인데 핵심 값이 충돌: 비결정적 덮어쓰기를 금지하고 item 실패

정정공고로 차수가 증가하면 별도 `bid_notices` 행과 별도 기초금액/A 행으로 저장한다.

## 8. 공고 최초 상태 생성

새 공고를 저장하는 `BidNoticeListSourcePayloadJobFinalizer`의 짧은 최종 transaction에서 다음을 함께 보장한다.

```text
bid_notices upsert
-> bid_notice_base_amounts insert if absent
   publication_status = UNCHECKED
   last_checked_at = NULL
   next_check_at = 공고 저장 시각
-> bid_notice_a_values insert if absent
   acquisition_status = WAITING_BASE_AMOUNT
   calculation_status = NOT_REQUESTED
   last_checked_at = NULL
   next_check_at = NULL
```

기존 공고는 migration에서 같은 기본 행을 backfill한다.

공고 수정 시 이미 존재하는 기초금액/A 상태를 초기화하지 않는다.

두 상태 테이블은 공고당 평생 한 행을 유지한다. 신규 기본 상태 생성은 예상하지 못한 다른 제약 위반을 숨기지 않도록 각각 `ON CONFLICT (bid_notice_id) DO NOTHING`만 사용한다.

## 9. 원문 접수와 공통 Job

### 9.1 HTTP 계약

신규 internal endpoint:

```text
POST /internal/v1/nara/bid-notice-base-amounts/source-payloads
```

요청:

```json
{
  "requestKey": "base-amount:window:202607251020:1",
  "collectionRunId": 700,
  "collectionOperation": "BASE_AMOUNT",
  "sourceOperation": "BASE_AMOUNT",
  "requestScope": "WINDOW",
  "pageNo": 1,
  "targetBidNoticeId": null,
  "requestedBidNtceNo": null,
  "requestedBidNtceOrd": null,
  "requestParams": {},
  "fetchedAt": "2026-07-25T10:30:02+09:00",
  "payload": {}
}
```

응답은 기존 원문 접수 API와 같은 의미를 유지한다.

- 신규 접수: `201 Created`
- 같은 `requestKey`: 기존 결과와 `duplicate=true`
- `status`는 공통 Job 상태를 기반으로 만든 접수 응답 상태
- 신규 접수와 중복 Job의 `PROCESSING`, `RETRY_WAIT`는 접수 응답에서 `RECEIVED`
- 기존 Job이 terminal이면 `PROCESSED`, `PARTIALLY_PROCESSED`, `FAILED`를 그대로 반환
- HTTP 성공은 정규화 완료가 아니라 원문과 Job의 안전한 저장을 뜻함
- 외부에 처리 token을 노출하지 않음
- `CommonResponse<T>` 사용

### 9.2 접수 transaction

하나의 짧은 application transaction에서:

```text
operation PENDING 잠금/검증
-> 공통 Job insertIfAbsent
-> 신규 Job이면 원문 insert + processing_job_id 연결
-> 신규일 때만 received event 발행
-> COMMIT
-> AFTER_COMMIT listener가 dispatcher에 jobId 제출
```

Job만 신규거나 원문만 신규인 비대칭 중복은 C006 내부 불변식 오류다.

대기열 거부 시 HTTP 접수는 성공을 유지하고 Job은 `RECEIVED`에 남긴다. 공통 recovery가 다시 제출한다.

### 9.3 공통 Job 등록

다음을 함께 추가한다.

- DB payload type check에 `BASE_AMOUNT`
- `NaraSourcePayloadType.BASE_AMOUNT`
- 공통 Job의 DB `payload_type` check constraint에 `BASE_AMOUNT` 추가
- `BidNoticeBaseAmountSourcePayloadJobPolicy`
- Handler, PreparationService, PreparedResult, Finalizer

Policy는 기존 공통 기본값을 재사용한다.

- 처리 timeout 5분
- retry delay 1분
- 최대 3회
- recovery 조회 100건

enum만 먼저 추가해 Registry 시작 검증을 깨뜨리지 않는다. 애플리케이션 enum, Policy와 Handler는 같은 실행 가능한 Slice에서 추가한다.

## 10. Worker와 finalizer

### 10.1 Preparation

worker는 Job을 claim한 뒤 transaction 밖에서:

- `processing_job_id`로 원문 조회
- envelope와 item 파싱
- 공고번호와 차수 검증
- BASE_AMOUNT item의 분류번호 검증
- 금액, 비율, 시각 변환
- 전체 `bid_notices`에서 공고 key 조회
- 승인된 A component 정의 조회
- 새 field 후보 탐지
- 저장할 정상 결과와 item 실패 준비

DB 외부 API 호출은 하지 않는다.

### 10.2 Finalizer

별도 Spring Bean의 짧은 `REQUIRES_NEW` transaction에서:

```text
Job row FOR UPDATE
-> status=PROCESSING, processing_token 일치 검증
-> 기초금액/A/current component upsert
-> targeted 0건 재확인 시각 갱신
-> item failure 멱등 upsert
-> 새 정의 후보 insert if absent
-> Job PROCESSED / PARTIALLY_PROCESSED / FAILED 확정
```

이전 token이면 도메인 결과를 하나도 저장하지 않는다.

Job 결과:

- 모두 정상: `PROCESSED`
- 일부 정상 + 일부 item 실패: `PARTIALLY_PROCESSED`
- 정상 반영 0건 + item/업무 실패: `FAILED`
- 정상 0건 응답: `PROCESSED`, `item_count=0`
- `NOTICE_NOT_FOUND`: item 실패
- BASE_AMOUNT에서는 Run 범위 밖 item 개념을 사용하지 않으므로 일반적으로 `excluded_item_count=0`

단, `BID_NOTICE`에서 같은 공고번호의 다른 차수와 최신 BASE_AMOUNT가 `NOT_APPLICABLE`로 확정된 뒤 늦게 도착한 A_VALUE 복구 item은 실패가 아니라 제외로 집계한다.

A_VALUE는 BASE_AMOUNT와 공개시각을 직접 비교하지 않는다. `RECONCILIATION_REQUIRED`, `PUBLISHED`, `is_applicable=true`인 `RECHECK_EXHAUSTED` 상태를 보완할 수 있다. `NOT_APPLICABLE`이면 늦은 복구 응답으로 제외하고, `WAITING_BASE_AMOUNT`이면 item 실패다.

## 11. 재확인 정책과 대상 API

### 11.1 주기

기초금액:

```text
입찰마감 전
-> 10분마다

입찰마감 후 1일~30일
-> 하루 1회

입찰마감 후 30일째
-> 한국 시간 기준 해당 달력 날짜의 마지막 조회까지 허용
-> 그날 정상 0건이면 해당 completion에서 즉시 종료

입찰마감 후 30일째의 다음 한국 날짜부터
-> RECHECK_EXHAUSTED
-> recheck_ended_at 기록
-> recheck_end_reason = DEADLINE_GRACE_PERIOD_EXPIRED
-> next_check_at = NULL
```

A 복구도 같은 최대 30일 종료 기준을 사용한다.

### 11.2 대상 조회

신규 internal endpoint:

```text
GET /internal/v1/nara/bid-notices/base-amount-collection-targets
```

주요 query:

```text
limit
```

응답은 Airflow가 단건 API를 호출하는 데 필요한 값만 제공한다.

- `bidNoticeId`
- `bidNtceNo`
- `bidNtceOrd`
- `bidEndDate`
- `nextCheckAt`
- `targetType` (`BASE_AMOUNT` 또는 `A_VALUE`)
- `requestKey`

`requestKey`는 같은 재확인 회차가 상태 갱신 전에 중복 조회되어도 동일해야 한다.

```text
BASE_AMOUNT_RECHECK:{targetType}:{bidNoticeId}:{nextCheckAt}
```

`nextCheckAt`은 UTC `ISO_INSTANT` 문자열을 사용한다. 상태 갱신으로 `next_check_at`이 바뀌면 다음 회차의 새 key가 된다.

대상 조건:

- 기초금액 `UNCHECKED`, A `APPLICABILITY_UNKNOWN` 또는 A `RECONCILIATION_REQUIRED`
- `next_check_at <= now`
- `recheck_ended_at IS NULL`
- 입찰마감 후 30일 이내
- 활성 공고

조회 전에 30일이 지난 overdue 행은 종료 상태로 전환한다. 시간 계산은 injected `Clock`을 사용한다.

`bid_end_date IS NULL`인 공고는 상태를 바꾸지 않고 대상에서 제외한다. 조회마다 공고별 로그를 남기지 않고 제외 건수를 한 번의 경고 또는 지표로 집계한다. 이후 마감일이 보완되면 기존 상태 그대로 자동으로 대상에 포함된다.

### 11.3 완료 시 lifecycle 단조성

업무 값의 최신성과 재확인 일정의 최신성은 별도로 판단한다.

- BASE_AMOUNT 업무 값: `inptDt`
- A_VALUE 업무 값: 원문 `fetched_at`
- `last_checked_at`, `next_check_at`: 해당 원문의 `fetched_at`

`APPLICABILITY_UNKNOWN`은 A 전용 API를 호출하지 않고 BASE_AMOUNT API로 `bidPrceCalclAYn`을 다시 확인한다. 같은 `inptDt`의 후속 응답에서 Y/N이 확인되면 비결정적 충돌이 아니라 미확인 상태의 복구로 처리한다.

```text
fetched_at > 현재 last_checked_at
-> last_checked_at과 next_check_at 갱신

fetched_at <= 현재 last_checked_at
-> 늦게 완료된 과거 Job이므로 lifecycle 유지
```

업무 값 반영 결과가 `PUBLISHED` 또는 `NOT_APPLICABLE`이면 재확인 대상에서는 제거하되, 기존 `last_checked_at`을 과거로 되돌리지 않는다.

기존 A 상태가 `PUBLISHED`이고 더 최신 BASE_AMOUNT의 A 정보가 불완전하면 기존 component와 `PUBLISHED`를 유지하고 재확인 일정을 만들지 않는다. 단, 더 최신 BASE_AMOUNT가 `bidPrceCalclAYn=N`을 명시하면 `NOT_APPLICABLE`로 바꾸고 현재 component 결과를 제거할 수 있다.

MVP에서는 별도 target claim/lease 테이블을 추가하지 않는다.

- Airflow `max_active_runs=1`
- 원문 `requestKey`
- 공통 Job DB claim
- current source time 기반 멱등 upsert

위 네 가지로 중복 실행을 방어한다.

네트워크 오류는 Backend의 사업 상태를 바꾸지 않으므로 다음 조회에서 같은 대상이 다시 선택될 수 있다.

## 12. A 정의 검토 API

관리자 UI 없이 internal API만 제공한다.

```text
GET  /internal/v1/nara/a-value-component-definitions?reviewStatus=NEEDS_REVIEW
POST /internal/v1/nara/a-value-component-definitions/{definitionId}/approval
POST /internal/v1/nara/a-value-component-definitions/{definitionId}/rejection
```

승인 요청에는 사람이 공식 문서에서 확인한 다음 값을 받는다.

- 항목명
- 포함 방식
- 조건 flag field
- 공식 적용 시작일과 종료일
- 공식 출처와 문서 버전
- 승인자 식별값

검증:

- 승인 상태에는 이름, 포함 방식, 적용 시작일과 공식 근거가 필요
- `SOURCE_FLAG`에는 flag field 필수
- `ALWAYS_WHEN_A_APPLIES`에는 flag field 금지
- 이미 승인된 정의에 최초 승인 요청과 모든 값이 같은 요청이 다시 오면 멱등 응답
- 이미 승인된 정의에 값이 다른 승인 요청이 오면 충돌 응답하며, 변경은 별도 수정 API 또는 새 정의 버전으로 처리
- 이미 거절된 같은 버전 요청은 멱등 응답
- 적용 기간이 겹치는 같은 field 정의 버전 금지

승인은 정의와 재처리 요청을 같은 transaction에서 저장한다.

## 13. Readiness, complete와 failure

### 13.1 BASE_AMOUNT readiness

기존 endpoint에 `BASE_AMOUNT`를 지원한다.

```text
GET /internal/v1/nara/collection-runs/{collectionRunId}/operations/BASE_AMOUNT/readiness
```

판정:

- Job 0건: `readyToComplete=false`
- pending Job 존재: `false`
- 모든 Job terminal: `true`
- FAILED Job도 terminal이므로 `failedPayloadCount`로 별도 노출
- 정상 0건 Job은 `PROCESSED`이므로 완료 가능
- `nara_collection_run_notices.noticeCount`는 BASE_AMOUNT 판정에 사용하지 않음

Airflow는 `failedPayloadCount > 0`이면 complete를 호출하지 않고 failure API를 호출한다.

### 13.2 BASE_AMOUNT complete

기존 endpoint:

```text
POST /internal/v1/nara/collection-runs/{collectionRunId}/operations/BASE_AMOUNT/complete
```

최종 쓰기 transaction에서 Run과 operation을 잠그고 Job 집계를 다시 확인한다.

- Job 0건: 거부
- pending 존재: 거부
- FAILED 존재: 거부
- 전부 `PROCESSED`: operation `COMPLETED`
- `PARTIALLY_PROCESSED` 존재, 최종 FAILED 없음: operation `PARTIALLY_FAILED`

operation snapshot:

- `source_payload_count` = 원문 요청/Job 수
- `total_count` = Job item 수 합계
- `fetched_count` = 정상 반영 item 수 합계
- 실패 item 수는 기존 완료 응답의 `failedCount`에 반영

`PROCESSED`, `PARTIALLY_PROCESSED` Job은 개별 행과 전체 집계에서 다음 등식을 만족해야 한다.

```text
item_count = succeeded_item_count + failed_item_count + excluded_item_count
```

등식이 깨지거나 합계가 응답 정수 범위를 넘으면 snapshot을 저장하지 않고 C006으로 거부한다.

이 snapshot은 이후 단건 복구나 백필로 고치지 않는다. 당시 수집 실행 결과 기록이기 때문이다.

### 13.3 공통 operation failure API

Airflow DAG가 페이지 전체 실패나 재시도 소진으로 끝나면 operation을 영원히 `PENDING`에 두지 않는다.

```text
POST /internal/v1/nara/collection-runs/{collectionRunId}/operations/{operation}/failure
```

요청에는 안전한 오류 코드와 요약 메시지만 포함한다. 외부 URL의 service key, Authorization, 원문 JSON을 받거나 저장하지 않는다.

Backend 처리:

```text
Run row 잠금
-> BID_NOTICE_LIST, LICENSE_LIMIT, PARTICIPATION_REGION, BASE_AMOUNT 순서로 등록 operation 잠금
-> 대상보다 앞선 등록 operation이 모두 terminal인지 확인
-> 대상이 terminal이면 상태와 오류를 덮어쓰지 않고 duplicate=true
-> PENDING/RUNNING이면 FAILED
-> 후속 PENDING이고 활성 Job이 없으면 SKIPPED
-> 후속 PENDING이고 활성 Job이 있으면 ABORTED
-> 후속 RUNNING은 Job 수와 관계없이 ABORTED
-> Run 최종 상태 재계산
```

DB operation status check에 `SKIPPED`, `ABORTED`를 추가한다. 둘 다 terminal이지만 직접 실패 원인은 아니며, 오류 코드는 최초 `FAILED` operation에만 둔다.

- `FAILED`: `error_code`, `error_message` 필수
- `COMPLETED`, `SKIPPED`, `ABORTED`: 두 오류 필드 모두 `NULL`
- `PARTIALLY_FAILED`: `error_code=NULL`, `error_message`는 item 실패 요약으로 사용 가능
- `FAILED`: `started_at`이 없으면 실패 시각으로 채우고 `completed_at`을 실패 시각으로 기록
- `SKIPPED`: 기존 `started_at`을 유지하고 `completed_at`을 실패 시각으로 기록
- `ABORTED`: 기존 `started_at`을 유지하고 `completed_at`을 실패 시각으로 기록

공통 작업 순서는 현재 수집 workflow 기준으로 명시적으로 관리한다.

```text
BID_NOTICE_LIST
-> LICENSE_LIMIT
-> PARTICIPATION_REGION
-> BASE_AMOUNT
```

별도 BASE_AMOUNT Run에서는 후속 operation이 없으므로 BASE_AMOUNT만 FAILED가 된다.

Run 상태는 모든 operation이 terminal일 때 다음처럼 확정한다.

- 모두 `COMPLETED`: `COMPLETED`
- `PARTIALLY_FAILED`가 하나라도 존재: `PARTIALLY_FAILED`
- `FAILED`가 있고 앞선 성공/부분 성공 operation도 존재: `PARTIALLY_FAILED`
- `FAILED`와 `SKIPPED`/`ABORTED`만 존재: `FAILED`
- 직접 실패 없이 중립 terminal만 존재: C006

원문 접수는 operation 잠금 뒤 기존 request key를 먼저 조회한다. terminal operation에서도 동일한 논리 요청이면 기존 Job과 원문을 `duplicate=true`로 반환하고 이벤트를 발행하지 않는다. 신규 request key만 거부한다. 같은 request key가 다른 Run, operation, 요청 범위, 대상 공고, API operation, page 또는 저장된 `requestParams`에 재사용되면 C006이다. `fetchedAt`과 원문 JSON은 네트워크 재시도 때 달라질 수 있으므로 논리 동일성 비교에서 제외한다. 늦게 끝난 기존 worker는 정규화 데이터와 Job 결과를 저장할 수 있지만 terminal operation을 다시 열지 않는다.

stale PENDING Run을 시간으로 찾아 자동 종료하는 sweeper는 후속 이슈다.

## 14. 오류 처리

| 상황 | 처리 |
|---|---|
| 원문/Job 중 하나만 중복 | C006 내부 불변식 오류 |
| collection operation이 BASE_AMOUNT가 아님 | C001 |
| WINDOW인데 pageNo 없음 | C001 |
| BID_NOTICE인데 target 식별값 없음 | C001 |
| 저장된 원문 envelope 업무 오류 | batch failure 결과를 finalizer에서 Job FAILED로 원자적 확정 |
| item 필수값/금액/시각 오류 | item failure |
| 공고를 찾지 못함 | `NOTICE_NOT_FOUND` item failure |
| non-zero 입찰분류번호 | 지원하지 않는 item failure와 경고 |
| 이전 source time | 현재 값 유지, 처리 성공 |
| 같은 source time 값 충돌 | item failure |
| 새 응답 필드 | 정의 `NEEDS_REVIEW`, 자동 반영 금지 |
| 대기열 포화 | Job RECEIVED 유지, recovery가 재제출 |
| stale worker token | 결과 저장 없이 종료 |
| 정상 단건 0건 | Job PROCESSED, 다음 확인 시각 갱신 |
| API/network 실패 | 공고별 공개 상태와 확인 시각 변경 금지 |

## 15. 조회 모델 이전

기초금액 수집과 정규화가 안정된 뒤 목록/상세 read model을 새 테이블로 이전한다.

조회는 `LEFT JOIN`을 사용해 기초금액이 없는 공고도 목록과 상세에서 사라지지 않게 한다.

현재 응답:

- `basePrice`
- `pureConstructionCost`
- `hasAValue`

변경:

- `basePrice`는 `bid_notice_base_amounts.base_amount`
- `pureConstructionCost`는 `bid_notice_base_amounts.pure_construction_cost`
- 모호한 boolean `hasAValue` 제거
- `baseAmountPublicationStatus` 추가
- `aValueAcquisitionStatus` 추가

`aValueCalculationStatus`와 계산 금액은 실제 계산 기능을 구현할 때 별도 API 계약으로 추가한다.

read model과 mapper가 새 테이블을 사용하고 기존 데이터 backfill을 검증한 뒤 Contract migration에서 `bid_notices`의 다음 중복 컬럼을 제거한다.

```text
base_price
has_a_value
pure_construction_cost
```

운영 데이터가 생긴 뒤라면 Expand -> backfill/검증 -> read 전환 -> Contract를 별도 배포로 나눠야 한다. 현재 MVP의 운영 데이터가 없다는 전제에서도 migration은 연결 누락과 건수 불일치를 명시적으로 검증한다.

## 16. Transaction과 동시성

### 16.1 짧은 transaction

외부 API 호출과 JSON 파싱 중에는 DB transaction을 열지 않는다.

transaction은 다음 두 곳만 짧게 사용한다.

1. 접수
   - Job과 원문 저장
   - operation 수신 가능 상태 검증
2. 결과 확정
   - 현재 token 검증과 Job row lock
   - 정규화 결과, 실패와 Job 상태 원자적 저장

### 16.2 DB 처리권

worker는 호출마다 새 UUID token을 지역 변수로 생성한다. singleton service의 mutable field에 token을 보관하지 않는다.

```text
UPDATE Job
SET status=PROCESSING, processing_token=:newToken
WHERE id=:jobId
  AND 처리 가능한 상태
RETURNING ...
```

완료와 실패 전이는 항상:

```text
jobId + processingToken + status=PROCESSING
```

조건을 사용한다.

### 16.3 잠금 순서

교착 가능성을 줄이기 위해 기존 순서를 유지한다.

```text
Collection Run
-> Collection Run operation
-> processing Job
-> 도메인 결과
```

Job finalizer는 이미 claim된 Job을 먼저 잠그는 기존 공통 경계를 따른다. operation complete/failure는 원문 finalizer와 같은 도메인 행을 수정하지 않는다.

## 17. 구현 Slice

각 Slice는 애플리케이션이 컴파일되고 Spring context가 시작되는 실행 가능한 경계로 끝낸다. enum만 추가하고 Handler를 다음 Slice로 미루거나, 컬럼을 먼저 삭제해 후속 Slice 전까지 컴파일을 깨뜨리는 경계는 금지한다.

### Slice 1. 스키마 확장과 공고 기본 상태

목표:

- 기초금액/A/raw/failure/component 정의/재처리 요청 테이블 생성
- 공식 A component seed
- 기존 공고에 `UNCHECKED`, `WAITING_BASE_AMOUNT` backfill
- 신규 공고 저장 finalizer가 두 기본 행을 `insert if absent`
- 기존 읽기 경로와 공통 Job 실행은 변경하지 않음

완료 조건:

- 기존 공고 처리가 그대로 동작
- 모든 활성 공고에 기본 상태 행 1:1
- 공고 재수집이 공개 상태를 초기화하지 않음
- 아직 BASE_AMOUNT Job을 등록하지 않아 Registry 누락이 없음

### Slice 2. 원문 접수와 공통 Job 실행 수직 Slice

목표:

- `NaraSourcePayloadType.BASE_AMOUNT`
- Policy, Handler, PreparationService, PreparedResult, Finalizer
- 원문 접수 controller/use case/port/adapter/event listener
- WINDOW과 BID_NOTICE 입력 계약
- BASE_AMOUNT와 A_VALUE source operation 처리
- 전체 공고 key 매칭
- 정상, 부분 실패, 전체 실패와 0건 확정
- 새 필드 `NEEDS_REVIEW` 발견

enum, Policy, Handler는 같은 Slice에서 추가해 애플리케이션 시작 공백을 만들지 않는다.

### Slice 3. 재확인 대상과 공개 상태 lifecycle

목표:

- 기초금액/A 재확인 대상 조회 API
- injected `Clock` 기반 10분/하루/30일 정책
- targeted 0건 처리
- `RECHECK_EXHAUSTED` 종료와 늦은 데이터 복구
- A 전용 API 원문 복구 경로
- 중복 대상 실행 멱등성

### Slice 4. BASE_AMOUNT Run 완료와 공통 실패 종료

목표:

- readiness에 BASE_AMOUNT 지원
- BASE_AMOUNT complete 집계
- BASE_AMOUNT에서 Run 공고 수 불변식 제외
- operation failure API
- `SKIPPED` 상태와 Run 상태 재계산
- 이미 시작된 후속 작업을 위한 `ABORTED` 상태
- operation 오류 코드/완료 시각 제약
- terminal operation의 기존 request key 멱등 재요청과 논리 요청 정합성
- 완료/실패 멱등성과 늦은 실패 방어

### Slice 5. A 정의 검토와 제한된 재처리

목표:

- 검토 대상 조회, 승인, 거절 internal API
- 정의 버전과 적용 기간 검증
- 승인 + 재처리 요청 원자적 생성
- batch cursor 기반 비동기 재처리
- 서버 재시작 복구와 멱등 component upsert

### Slice 6. 조회 모델 이전과 Contract

목표:

- 목록/상세 LEFT JOIN read model
- 기초금액 공개 상태와 A 획득 상태 응답
- `hasAValue` 제거
- 중복 `bid_notices` 컬럼 참조 0건 확인
- backfill/연결 건수 검증
- 마지막 Contract migration으로 구식 컬럼 제거

## 18. 검증 계약

구현 workflow는 각 Slice의 컴파일과 기존 회귀를 확인한다. 독립 test workflow가 구체적인 테스트 케이스와 공격적 경계값을 설계한다.

반드시 증명돼야 하는 계약:

- 원문과 Job 저장의 transaction 원자성
- 같은 request key 동시 접수 멱등성
- Job DB claim은 한 worker만 성공
- stale token 결과 저장 불가
- queue 제출 실패 후 recovery 가능
- BASE_AMOUNT가 현재 Run 공고 목록과 무관하게 기존 공고를 연결
- LICENSE_LIMIT/PARTICIPATION_REGION 범위 정책 회귀 없음
- 정상 WINDOW 0건과 targeted 0건의 상태 차이
- item 일부 실패 시 정상 결과 보존
- 페이지 전체 실패 시 complete 불가
- 기초금액과 A 상태 독립성
- network 실패 시 business 확인 시각 변경 없음
- source time 역행 방지와 수정 공고 차수 분리
- 입찰분류번호 unsupported 값 방어
- 미승인 새 필드 자동 반영 금지
- 승인 정의의 적용 기간 제한 재처리
- 30일 자동 재확인 종료와 늦은 데이터 복구
- readiness snapshot과 complete 최종 잠금 재검증
- failure API 멱등성, terminal 상태 덮어쓰기 금지와 SKIPPED/ABORTED 처리
- 기초금액 없는 공고도 목록/상세 유지
- Contract 후 구식 컬럼 참조 없음

최종 검증:

```text
compileKotlin
집중 test workflow 결과
PostgreSQL migration 계약
전체 test
ktlintCheck
JaCoCo gate
git diff --check
.agents/bin/workflow check
```

수치만 맞추기 위한 production 분기, 광범위한 JaCoCo 제외, 구현에 맞춘 잘못된 테스트 기대값 변경은 금지한다.

## 19. 문서와 cross-repo 후속

장기 문서에는 구현 완료 후 다음을 반영한다.

- 기초금액, A 획득 상태와 향후 계산 상태의 구분
- BASE_AMOUNT가 Run 공고 범위를 사용하지 않는 이유
- 일반 WINDOW 수집과 단건 재확인의 차이
- 공통 Job과 공고별 공개 상태의 역할 분리
- operation failure 종료 흐름
- 새 A field 검토와 제한된 재처리

mate-pipelines 작업은 별도 issue/브랜치에서 수행한다.

- 5분 주기 10분 겹침 WINDOW 수집
- Backend 대상 조회 기반 단건 재확인
- A 전용 예외 복구
- readiness reschedule Sensor
- complete와 failure API 연결
- BASE_AMOUNT Run 생성과 멱등 key

Linear MAT-41의 기존 “현재 collection run 공고 범위 필터”, “범위 안 공고만 반영” 문구는 제거했고, 다음 승인 계약으로 정정했다.

```text
collectionRunId는 실행 추적과 Job 집계에 사용한다.
BASE_AMOUNT/A item은 bidNtceNo + bidNtceOrd로 전체 기존 공고에서 연결한다.
LICENSE_LIMIT/PARTICIPATION_REGION의 Run 범위 정책은 유지한다.
```
