status: approved
readiness: ready
active_track: MAT-185-bid-notice-user-publication
linear_issue: MAT-185
repository: mate-backend
parent_issue: MAT-166
base_revision: 0b286ca

# MAT-185 필수 하위 수집 시도 완료 후 공고 사용자 공개

## 목적

공고 목록 원문에서 `bid_notices`가 만들어진 시점과 사용자가 그 공고를 볼 수 있는 시점을 분리한다. 공사 공고는 면허제한·참가가능지역·기초금액, 물품·용역 공고는 여기에 구매품목까지 우리 수집 시스템이 최소 한 번 실제로 시도해 신뢰 가능한 terminal 근거를 남긴 뒤에만 사용자 공개 사실을 생성한다. 관리자는 준비 중인 공고를 계속 조회한다.

## 확정한 업무 규칙

- 공개 조건은 하위 데이터가 존재하거나 수집에 성공했는지가 아니라, 업무 유형별 필수 작업을 실제로 시도한 terminal 증거가 모두 존재하는지다.
- 공사는 `LICENSE_LIMIT`, `PARTICIPATION_REGION`, `BASE_AMOUNT` 세 항목을 요구한다.
- 물품·용역은 위 세 항목과 `PURCHASE_ITEM`까지 네 항목을 요구한다.
- `HAS_ROWS`, `NO_ROWS`, 명시적 외부 호출 실패, 최종 처리 실패·부분 실패, 공고별 결과를 특정할 수 없는 `UNKNOWN`은 실제 시도가 끝났다면 요구사항을 충족한다.
- target 생성만 된 상태, `RECEIVED`, `PROCESSING`, `RETRY_WAIT`, 선행 실패로 시작하지 못한 `SKIPPED`, 실제 시도 증거가 없는 `ABORTED`는 충족하지 않는다.
- 작업이 `FAILED`여도 원문 Job, 공고별 failure event 또는 terminal target처럼 실제 외부 요청·처리를 증명하는 근거가 있을 때만 시도 완료로 인정한다. generic operation 실패만 있거나 선행 실패로 자동 종료된 후속 작업에는 이를 전파하지 않는다.
- `BID_RESULT`는 사용자 공개 조건이 아니다.
- 한 번 생성된 요구사항 최초 시도와 사용자 공개 시각은 재수집으로 변경하거나 삭제하지 않는다.
- 삭제 공고는 기존 삭제 조건으로 숨기되 공개 이력은 감사 사실로 보존한다.
- 사용자 공개 전 공고를 직접 조회하면 존재 여부를 노출하지 않도록 기존 `RESOURCE_NOT_FOUND`와 같은 404 계약을 사용한다.

## 저장 모델

### `bid_notice_user_publication_requirements`

- 공고와 필수 작업의 복합 유일성으로 업무 유형별 checklist를 보존한다.
- `first_attempted_at`, `first_outcome`, `evidence_kind`, `evidence_collection_run_id`는 모두 비어 있거나 모두 채워져야 한다.
- `first_outcome`은 공개 판정에 필요한 공통 의미인 `HAS_ROWS`, `NO_ROWS`, `FAILED`, `UNKNOWN`만 저장한다.
- `evidence_kind`는 결과와 섞지 않고 원본 근거를 다시 찾을 수 있도록 `ENRICHMENT_STATUS`, `PURCHASE_ITEM_TARGET`, `BASE_AMOUNT_TARGET`, `SOURCE_PAYLOAD_JOB`을 구분한다.
- 이 table은 기존 Job·target·section의 원본 상태를 대체하지 않고, 검증된 최초 terminal 증거만 단조롭게 투영한다.

### `bid_notice_user_publications`

- 공고당 한 행과 `published_at`만 가진 단조로운 사용자 공개 사실이다.
- 모든 요구사항이 채워진 transaction에서만 `ON CONFLICT DO NOTHING`으로 생성한다.
- `published_at`은 요구사항 중 가장 늦은 `first_attempted_at`으로 정해 “모든 필수 시도가 갖춰진 최초 시각”을 보존한다.
- 삭제·재수집·후속 실패로 publication을 되돌리지 않는다.

## 원본 증거 판정

### 면허제한·참가가능지역

- `bid_notice_enrichment_statuses`의 공고별 `collection_run_id`, `processed_at`, `status`가 함께 있는 terminal 현재 시도를 사용한다.
- 정상 완료된 창 수집에서 현재 run 공고가 최종 상태 전이에 포함됐을 때만 기록한다. stale 공고처럼 전이에서 제외된 공고는 기록하지 않는다.
- 작업 자체가 `FAILED`여도 generic operation 오류만으로는 기록하지 않고, 공고별 failure event나 terminal Job처럼 실제 시도를 증명하는 근거가 있는 공고만 `FAILED`로 기록한다.

### 구매품목

- `bid_notice_purchase_item_collection_targets`가 terminal outcome이고 section reconcile까지 끝났거나, 외부 실패 target이 terminal로 확정된 공고만 기록한다.
- source payload가 있다면 연결된 Job이 terminal인지 함께 검산한다. target 생성이나 source 수신만으로는 기록하지 않는다.
- 수동 복구도 같은 section/실패 근거와 run 식별자를 사용한다.

### 기초금액

- 자동·수동 단건은 공고별 target/request, 원문 Job terminal 또는 외부 실패 근거를 함께 검증한다.
- 초기 `UNCHECKED` collection-state 행은 증거로 사용하지 않는다.
- 정상 창 수집은 run 공고 snapshot, `BASE_AMOUNT` terminal operation, 실제 terminal 원문 Job을 함께 요구한다. 성공 item이 확인된 공고는 `HAS_ROWS`, 정상 0건은 `NO_ROWS`, 부분 실패에서 공고별 결과를 확정할 수 없으면 `UNKNOWN`으로 기록한다.
- 실패한 창 작업은 실제 terminal source Job 또는 공고별 failure event가 있는 범위만 `FAILED`로 기록한다. generic operation 실패, `SKIPPED`, 근거 없는 `ABORTED`는 기록하지 않는다.

## 동시성·멱등성

- 증거를 기록할 공고 ID를 오름차순으로 정렬하고 각 공고의 requirement 행을 같은 순서로 `FOR UPDATE` 잠근다.
- 최초 시도 필드는 `first_attempted_at IS NULL`인 행만 갱신한다.
- 잠금 안에서 미충족 요구사항이 없는 공고만 publication 후보로 계산한다.
- 서로 다른 run과 서로 다른 필수 작업이 같은 공고를 동시에 끝내도 마지막 transaction이 앞선 commit을 확인하고 publication을 만든다.
- 완료·실패 API replay는 기존 최초 증거와 `published_at`을 유지한다.

## 기존 데이터 이관

- V102 migration이 모든 기존 공고에 업무 유형별 checklist를 멱등 생성한다.
- 면허·지역은 `processed_at`과 run이 있는 enrichment terminal 상태, 구매품목은 reconciled section 또는 terminal failure target, 기초금액은 direct terminal 근거 또는 run snapshot과 terminal 창 operation/Job의 조합만 사용한다.
- 각 요구사항에서 가장 오래된 신뢰 가능한 증거 한 건만 최초 증거로 선택한다.
- 모든 요구사항이 채워진 공고만 publication을 생성하고 `published_at`은 가장 늦은 최초 시도 시각으로 정한다.
- 행 존재만으로 시도를 증명할 수 없는 기존 공고는 관리자 전용으로 남아 후속 재수집으로 공개될 수 있다.

## 사용자 조회 경계

- 기존 공고 단위 목록과 분류 행 목록은 `EXISTS bid_notice_user_publications` 조건을 공통으로 요구한다. 관리자 목록 조건에는 이를 추가하지 않는다.
- 상세, 첨부파일 목록·본문, 기초금액, 구매품목, 시공능력 제한, 개찰 결과·참여업체 section은 application 진입 직후 공통 publication guard를 통과해야 한다.
- 관련공고는 기준 공고가 공개됐는지 먼저 확인하고 후보 SQL에도 publication 조건을 적용한다.
- 개인 필터 목록은 기존 사용자 분류 행 query를 재사용하므로 같은 publication 조건을 따른다.
- 공고 알림 `activate`는 공개 공고만 허용하고 관리 목록도 공개 공고만 표시한다. 기존 이력을 안전하게 해제할 수 있도록 `deactivate`는 publication 때문에 막지 않는다.
- 공개 전 직접 접근은 모두 기존 공고 미존재와 구분되지 않는 404로 응답한다.
- Admin API와 internal 수집 API에는 사용자 publication guard를 적용하지 않는다.
- 관리자 화면의 상세 본문은 `/api/v1/admin/bid-notices/{id}`로 조회해 공개 전 공고도 열 수 있게 한다. 사용자용 상세 API의 404 정책은 그대로 유지한다.
- 관리자 목록의 각 `management.userPublished`와 상세 관리 요약의 `userPublished`에는 실제 사용자 공개 기록 존재 여부를 제공한다.
- 공개 전 공고도 관리자 조회에서는 제외하지 않으며 `userPublished=false`로 구분한다.

## 구현 단계

### mat185-schema-and-backfill

- V102에 requirement/publication table, check·FK·unique·조회 index와 검증 가능한 기존 데이터 backfill을 추가한다.
- 공사 3개, 물품·용역 4개 checklist와 최초 증거 선택, 부족한 근거 미공개, migration 재실행 안전성을 검증한다.

### mat185-runtime-projection

- 공고 저장 시 checklist를 보장하는 publication projection port를 추가한다.
- 수집 작업 완료·명시적 실패 transaction에서 원본 증거를 검증하고 최초 requirement와 publication을 원자적으로 기록한다.
- 정상 0건·실패·부분 실패·UNKNOWN, replay, 재수집, 서로 다른 run의 동시 완료를 검증한다.

### mat185-public-query-gate

- 공통 사용자 publication condition과 application guard를 추가한다.
- 기존/분류 사용자 목록, 상세와 모든 사용자 section, 첨부 본문, 관련공고 기준·후보에 gate를 적용한다.
- 관리자 목록·상세와 internal 수집은 영향받지 않음을 검증한다.

### mat185-alert-gate

- 알림 등록과 관리 목록에 사용자 publication 조건을 적용한다.
- 공개 전 등록 404, 공개 후 등록 성공, 기존 비공개 이력 해제 가능, 관리 목록 누락을 검증한다.

### mat185-admin-publication-status

- 관리자 공고 정보를 읽을 때 사용자 공개 기록의 존재 여부를 함께 조회한다.
- 관리자 상세 본문 조회를 사용자용 상세 경로와 분리해 공개 전 공고도 조회한다.
- 관리자 목록과 상세 관리 요약에 같은 `userPublished` 값을 제공하되 공개 전 공고도 계속 조회한다.
- 공개 전·공개 후 값, 목록·상세 JSON 응답을 검증한다.

### mat185-integration-e2e

- 공고 저장 직후 관리자 전용, 일부 필수 시도 후 비공개, 마지막 성공/0건/실패 시도 후 공개, 공개 후 재수집 실패에도 유지되는 전체 흐름을 실제 PostgreSQL로 검증한다.
- 공사와 물품·용역, 분류 0개 임시 행, 직접 상세·첨부·알림 우회 차단을 함께 검증한다.

## 검사 인계

- 장기 문서 후보는 “공고 저장 상태와 사용자 공개 상태의 분리”, 업무 유형별 필수 시도 표, terminal 증거와 단조로운 공개 규칙이다.
- Inspect에서 실제 migration·projection·조회 guard의 호출 순서를 따라 공개 전후 흐름을 설명한다.
- Inspect의 Wiki Update Check가 `UPDATE_REQUIRED`일 때만 `mate-docs`를 별도 commit·PR로 갱신한다.
