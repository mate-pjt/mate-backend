status: approved
readiness: ready
active_track: MAT-174-bid-notice-event-notifications
linear_issue: MAT-174
repository: mate-backend
parent_issue: MAT-166
base_revision: 3771ca1

# MAT-174 공고 정정·재공고·개찰 사건별 내부 알림 생성

## 목적

사용자가 알림을 켠 공고에서 정정, 재공고, 개찰 결과 공개가 실제로 발생하면 사건마다 계정 알림을 한 건씩 만든다. 같은 원문이나 작업이 다시 처리돼도 같은 사건은 중복 생성하지 않고, 서로 다른 정정이나 분류별 개찰 결과는 각각 보존한다. 재공고 대상 공고가 아직 사용자 공개 전이면 사건을 잃지 않고 보류했다가 공개 조건이 충족된 뒤 알림을 만든다.

## 제외 범위

- 마감 3일 전 같은 시간 기반 사전 알림은 MAT-176 범위다.
- WebSocket/STOMP 실시간 전송은 MAT-170의 기존 PostgreSQL 알림 trigger가 새 `account_notifications` 행을 전달하므로 이 PR에서 별도 연결을 만들지 않는다.
- 이메일 추천·요약과 프론트 화면은 변경하지 않는다.
- 취소 공고, 낙찰자 확정 또는 계약 체결을 별도 알림 사건으로 추가하지 않는다.
- 나라장터 정정 이력 전용 API를 새로 수집하지 않는다. 이 PR은 서버가 공고 목록 원문에서 순서대로 실제 수집한 서로 다른 정정만 알린다. 한 번의 조회 사이에 외부에서 여러 정정이 발생하고 최신 상태만 내려오면 중간 정정을 복원하지 않는다.
- 제목, 기관명, 금액 또는 문장 유사도로 이전 공고를 추정하지 않는다.

## 확정한 업무 규칙

### 공통

- 정정, 재공고, 개찰 결과는 서로 다른 알림 종류다.
- 동일 사건 재처리는 알림을 늘리지 않고, 서로 다른 사건은 같은 공고에서 연속 발생해도 모두 알린다.
- 수신자는 알림 사건을 우리 서버가 처음 기록한 시각 이전부터 해당 공고 알림을 켜 두었고, 수신자를 확정하는 조회 시점에 알림을 해제하지 않은 활성·미삭제 계정이다. 조회 전에 끝난 비활성화는 제외하지만 조회 뒤 동시에 비활성화되면 이미 진행 중인 알림은 저장될 수 있다.
- 외부 기관의 과거 발생 시각은 표시·추적 정보로 보존하되 등록 자격 경계로 사용하지 않는다. 오래된 원문 재처리 뒤 새로 알림을 켠 사용자에게 과거 사건을 보내지 않기 위해서다.
- 보류 중인 사건이 실제 알림으로 바뀌기 전에 사용자가 해당 공고 알림을 끄면 보내지 않는다. 다시 켜더라도 새 등록 시각이 사건 기록 시각보다 늦으므로 과거 사건을 받지 않는다.
- 수신자가 한 명도 없더라도 사건은 처리 완료로 남긴다. 나중에 알림을 켠 사용자에게 과거 사건을 소급하지 않는다.

### 정정

- 최신성 검사를 통과해 실제 반영된 공고 목록 원문 중 `변경공고`이고 유효한 변경 시각이 있는 항목만 `BID_NOTICE_CORRECTED` 사건으로 기록한다.
- 같은 공고와 같은 변경 시각은 같은 정정으로 본다. 같은 원문 replay는 무시하고 변경 시각이 다른 다음 정정은 새 사건으로 기록한다.
- 현재 공고 snapshot이 단순히 더 최신 버전으로 갱신됐다는 이유만으로 정정 알림을 만들지 않는다.

### 재공고

- 나라장터 `reNtceYn`의 명시적 `Y` 또는 `N` 판정을 우선하고, 값이 없을 때만 기존 `ntceKindNm=재공고`를 호환 근거로 사용한다. 따라서 `reNtceYn=Y`인데 `ntceKindNm=등록공고`인 원문은 재공고이고, `reNtceYn=N`인데 `ntceKindNm=재공고`인 원문은 재공고가 아니다.
- 재공고 여부는 이후 정정으로 현재 공고 상태가 바뀌어도 사라지지 않는 이력 속성으로 저장한다.
- `befBidBbancNo`가 있으면 그 번호와 정확히 같은 이전 공고만 찾는다. 같은 번호의 여러 차수가 있으면 새 공고보다 앞서 게시된 후보 중 게시 시각, 차수, 내부 ID가 가장 최신인 공고를 선택한다.
- `befBidBbancNo`가 없을 때만 같은 `bidNtceNo`에서 현재 차수보다 작은 가장 큰 차수를 이전 공고로 선택한다.
- 명시된 이전 공고번호를 아직 저장소에서 찾지 못하면 다른 공고로 대체하지 않는다. 원문 관계를 미해결 상태로 보존하고 이후 관련 공고가 수집될 때 정확한 번호로 다시 연결한다.
- 이전 공고의 알림 등록자를 수신 기준으로 삼고 새 공고를 알림 이동 대상으로 삼아 `BID_NOTICE_REANNOUNCED`를 만든다. 새 공고 추천 여부와는 독립적이다.
- 같은 이전 공고와 새 공고의 연결은 한 사건이다. 새 원문 재처리나 이후 정정으로 재공고 알림을 반복하지 않는다.

### 개찰 결과

- `bid_notice_results`의 공고·분류번호·재입찰번호 한 행을 하나의 독립적인 개찰 실행으로 본다.
- 결과가 없거나 `NOT_PUBLISHED`인 상태에서 처음으로 사용자에게 결과를 보여줄 수 있는 `OPENED`, `AWARDED`, `UNSUCCESSFUL`, `REBID` 중 하나가 되면 `BID_NOTICE_RESULT_COMPLETED` 사건을 한 번 기록한다.
- `AWARD_PENDING`은 이미 개찰 결과가 공개된 실행의 후속 상태이므로 새 사건이 아니다. `OPENED` 뒤 낙찰 정보가 추가되거나 terminal 상태로 보강돼도 같은 실행을 다시 알리지 않는다.
- 공식 응답 순서 때문에 `AWARDED`, `UNSUCCESSFUL`, `REBID`가 첫 공개 가능 상태가 되면 그 전이를 개찰 완료 사건으로 인정한다.
- 분류가 열 개인 공고에서 열 분류의 결과가 각각 처음 공개되면 알림도 열 건 생성한다. 이메일 카드 묶음 규칙은 내부 사건 알림에 적용하지 않는다.
- 결과 완료 사건은 나라장터 실제 결과 시각과 서버 반영 시각의 차이를 계산하거나 사용자에게 표시하지 않으며, 그 차이를 알림 정책에도 사용하지 않는다.

## 데이터·DB 계약

### 공고 재공고 이력

`bid_notices`에 아래 값을 추가한다.

- `is_reannouncement`: 나라장터 원문으로 확인된 재공고 여부. 이후 정정 상태와 별도로 유지한다.
- `previous_bid_notice_no`: 원문 `befBidBbancNo`를 길이·공백 규칙에 맞춰 정규화한 이전 공고번호.
- `previous_bid_notice_id`: 정확한 번호 또는 같은 번호의 이전 차수 규칙으로 연결한 내부 공고 ID.

자기 자신을 이전 공고로 연결할 수 없게 하고, 내부 연결은 삭제 제한 self FK로 보존한다. 이전 공고번호와 미해결 내부 연결을 조회할 수 있는 index를 둔다.

### 공고 알림 사건 원장

새 `bid_notice_alert_events` table은 계정별 전달 행이 아니라 한 번 발생한 업무 사건을 보존한다.

- `event_type`: `CORRECTED`, `REANNOUNCED`, `RESULT_COMPLETED`
- `followed_bid_notice_id`: 어떤 공고의 알림 등록자를 수신 후보로 삼는지 나타낸다.
- `target_bid_notice_id`: 알림에서 열 새 공고 또는 결과가 속한 공고다.
- `bid_notice_result_id`: 개찰 실행 사건일 때만 채운다.
- `deduplication_key`: 정정은 공고 ID와 변경 시각, 재공고는 이전·새 공고 ID, 개찰은 결과 ID로 만드는 결정적 사건 key다.
- `source_occurred_at`: 정정·재공고는 나라장터 원문에서 확인한 변경·게시 시각을 사용한다. 결과 완료는 우리 서버가 해당 결과를 처음 사용자에게 공개 가능한 상태로 실제 반영한 시각을 사용하며 `detected_at`과 같다.
- `detected_at`: 우리 서버가 이 사건을 처음 받아들인 시각이며 알림 등록 자격 경계다.
- `title_snapshot`, `body_snapshot`, `action_path_snapshot`: 실제 전달이 늦어져도 사건 당시 확정한 안전한 표시 값을 사용한다.
- `dispatched_at`: 수신자 알림 생성까지 끝났거나 수신자가 없어 소급하지 않기로 확정한 시각이다. 대상 공고가 아직 비공개면 비어 있다.

DB unique key로 사건 replay를 차단하고 event 종류별 공고·결과 참조 조합, 내부 절대 이동 경로, 시각 순서를 check constraint로 검증한다. 기존 결과·정정에 대한 알림을 migration에서 소급 생성하지 않는다.

### 기존 계정 알림

`AccountNotificationType`과 DB type constraint에 아래 값을 추가한다.

- `BID_NOTICE_CORRECTED`
- `BID_NOTICE_REANNOUNCED`
- `BID_NOTICE_RESULT_COMPLETED`

`account_notifications.resource_id`는 사용자가 열 `target_bid_notice_id`를 저장한다. 계정별 `deduplication_key`에는 사건 원장의 key를 사용해 같은 사건이 재시도돼도 최초 알림 snapshot과 생성 시각을 보존한다.

## application 책임과 의존 방향

- 공고 목록 parser는 나라장터의 재공고 여부와 이전 공고번호를 검증·정규화한다. 외부 Y/N 값과 현재 공고 종류가 충돌하지 않게 재공고 우선순위를 한 정책에서 결정한다.
- 공고 저장 port는 재공고 이력 값을 현재 snapshot과 함께 원자적으로 저장하고, 실제 insert 또는 최신 update가 적용된 공고 key를 기존 결과로 돌려준다.
- 공고 목록 finalizer의 사건 조정 service는 실제 반영된 command만 받아 정정 사건을 기록하고, 재공고의 이전 공고를 정확한 규칙으로 연결한 뒤 사건을 기록한다.
- 결과 projection port는 단순 `APPLIED` 여부뿐 아니라 이번 transaction에서 처음 공개 가능한 상태가 된 결과 ID를 반환한다. scalar projection과 예비가격 whole-set 경로가 같은 완료 의미를 사용한다.
- 결과 finalizer는 모든 projection이 끝난 뒤 새로 완료된 결과 ID만 사건 조정 service에 전달한다.
- 사건 저장·전달 adapter는 대상 공고 행을 먼저 잠그고 사건을 멱등 저장한 뒤, 사용자 공개 사실이 있으면 대상 사건과 알림 등록 행을 잠가 계정 알림을 bulk 저장한다.
- 사용자 공개 coordinator는 publication projection 직후 같은 transaction에서 해당 공고의 보류 사건 전달을 다시 시도한다.
- `account_notifications` insert 뒤 기존 V101 PostgreSQL trigger가 commit된 변경을 LISTEN/NOTIFY로 전달한다. MAT-174는 WebSocket/STOMP 계층을 직접 호출하지 않는다.

## transaction·동시성·재시도

- 공고 원문 반영, 정정·재공고 사건 기록, 즉시 가능한 계정 알림 생성, 원문 Job 완료는 현재 finalizer transaction 안에서 함께 성공하거나 함께 취소된다.
- 공고 목록 finalizer는 공고 저장 전에 사건 기록 준비 경계를 먼저 호출한다. 저장 계층은 batch의 공고번호와 명시 이전 공고번호를 정렬해 기능 전용 PostgreSQL advisory lock을 잡고, 그 뒤 현재 저장된 입력 공고·입력 번호를 기다리던 미해결 재공고·입력 또는 저장 메타데이터에서 파생되는 이전 후보 공고를 내부 ID 오름차순으로 잠근다. 새 row는 번호 gate가, 기존 row는 ID 순서 lock이 보호하므로 전역 직렬화 없이 재공고와 이전 공고 동시 수집의 역순 row lock deadlock과 미커밋 신규 row 가시성 누락을 막는다.
- 공고 저장 뒤 사건 판단은 `loadContext`로 최신 저장값을 다시 읽어 이전 공고 후보를 정확히 고른다. 이후 관계 연결·사건 저장·전달은 준비 단계에서 이미 잠근 기존 row와 현재 transaction이 삽입한 row만 사용해 outer upsert와 반대 순서의 새 공고 row lock을 만들지 않는다.
- 결과 projection, 개찰 사건 기록, 즉시 가능한 계정 알림 생성, 결과 원문 Job 완료도 같은 transaction에서 함께 성공하거나 함께 취소된다.
- 대상 공고가 비공개면 사건만 저장하고 성공 처리한다. 마지막 필수 하위 수집이 publication을 만들 때 같은 transaction에서 보류 사건을 전달한다.
- 사건 생성과 사용자 공개가 동시에 실행돼도 알림을 놓치지 않도록 양쪽 모두 대상 공고 ID 오름차순으로 `bid_notices` 행을 먼저 잠근다. 먼저 끝난 transaction의 사건 또는 공개 사실을 뒤 transaction이 다시 읽는다.
- 한 대상의 사건은 ID 순서로 잠그고, 수신 후보 alert 행은 계정 ID 순서로 잠근다. 알림 해제와 경합하면 먼저 잠금을 얻은 transaction의 결과가 확정된 뒤 다음 transaction이 현재 상태를 다시 확인한다.
- `detected_at` 이전 또는 같은 시각에 등록했고 `disabled_at IS NULL`인 alert만 수신한다. 계정의 활성·미삭제 여부는 수신자를 확정하는 조회 시점에 판정한다. 그 조회 전에 끝난 비활성화는 제외하고, 조회 뒤 동시에 비활성화되면 진행 중인 알림은 저장될 수 있으며 별도 계정 잠금으로 더 강한 경계를 만들지 않는다.
- 계정 알림 bulk insert나 사건 완료 표시 중 하나라도 실패하면 전체 transaction을 rollback한다. source Job 또는 publication 재처리가 사건 unique key와 계정 알림 unique key를 이용해 안전하게 다시 시도한다.
- 대상이 공개됐고 현재 수신자가 없으면 `dispatched_at`을 기록한다. 이후 등록자에게 소급 발송하지 않는다.

## 실패·관측 가능성·복구

- `reNtceYn`, 공고번호, 차수 형식이 유효하지 않으면 기존 item 격리 방식으로 해당 원문 항목만 실패 처리하고 다음 항목은 계속 처리한다.
- 명시적 이전 공고번호가 아직 없으면 잘못 연결하거나 Job 전체를 실패시키지 않는다. 미해결 건수와 공고 식별 key 최대 20개만 처리당 한 번 안전한 AppLog info로 남기고 이후 정확한 후보 수집 시 재시도한다.
- 동일 source version에 서로 다른 원문이 들어오는 기존 충돌 계약은 유지하며, 충돌한 원문에서는 사건을 만들지 않는다.
- 이미 연결된 이전 공고의 실제 번호와 더 최신 원문의 명시적 이전 공고번호가 다르면 typed conflict를 영구 원문 실패로 변환해 전체 transaction을 취소한다. 같거나 오래된 source version은 기존 최신성 계약대로 정상 no-op으로 처리해 저장된 snapshot과 재공고 이력을 보존한다.
- 사건 key 충돌은 같은 업무 사건 replay로만 허용한다. 같은 key에 다른 공고·결과·snapshot이 들어오면 조용히 무시하지 않고 영구 처리 오류로 rollback한다.
- 운영 복구는 미전달 사건을 공개된 대상별로 다시 전달하는 application 경계를 재사용한다. 계정 알림 unique key 때문에 반복 실행해도 중복되지 않는다.
- 새 알림 enum을 사용하는 행이 생긴 뒤에는 이를 알지 못하는 구버전 binary로 단순 rollback할 수 없고, producer만 중단해도 이미 저장된 행의 호환 문제는 남는다. 장애 복구는 새 enum을 읽을 수 있는 호환 reader를 유지한 채 수정 버전을 roll-forward하며, 이미 기록된 사건과 알림 이력은 삭제하지 않는다.

## API 계약

- 새 HTTP endpoint, request, pagination, status, error 형식은 없다.
- 기존 알림 목록·미확인 수·읽음 API 응답의 `type`에 공고 알림 enum 세 값이 추가될 수 있다.
- 제목·본문·이동 경로는 기존 snapshot 필드를 그대로 사용한다.
- 프론트 계약 변경은 이 PR 범위가 아니지만 enum을 닫힌 union으로 해석하는 소비자는 후속 프론트 작업에서 세 값을 추가해야 한다.

## 보안 계약

- 사용자가 직접 전달하는 새 입력이나 권한 endpoint는 없다.
- 수신자는 DB의 계정 소유 알림 등록 관계로만 결정하고, 활성·미삭제 계정만 포함한다.
- `target_bid_notice_id`에 사용자 공개 사실이 있고 공고가 삭제되지 않은 경우에만 계정 알림을 만든다. 아직 숨겨진 공고의 제목·ID·이동 경로를 알림 API나 실시간 payload로 노출하지 않는다.
- 이동 경로는 서버가 `target_bid_notice_id`로 만든 앱 내부 절대 경로만 저장하며 기존 DB 안전 제약을 통과해야 한다.
- 외부 변경 사유와 공고명은 기존 길이 검증을 통과한 값만 snapshot으로 사용하고 DB 한도 안에서 명시적으로 자른다. HTML이나 외부 URL을 만들지 않는다.
- 로그에는 수신 계정 ID 집합, 알림 본문, 외부 원문 전체 또는 개인정보를 남기지 않는다.

## 한 PR로 유지하는 이유

재공고 메타데이터만 먼저 merge하면 소비자가 없는 중간 schema가 생기고, 사건 원장만 먼저 merge하면 정정·재공고·개찰 중 일부 경로가 누락된다. 반대로 이번 변경은 새 알림 type을 외부에 노출하는 순간 세 사건의 멱등 저장과 공개 gate가 모두 필요하다. 따라서 MAT-174 한 PR에서 완결하되 아래 coding step을 책임별로 나눠 각 단계의 focused 검증을 통과시킨다.

## 구현 단계

### mat174-reannouncement-source-contract

- migration에 재공고 이력 column, self FK, index와 알림 사건 원장 table·constraint·index, 계정 알림 type 확장을 추가한다.
- parser, parsed item, upsert command와 공고 저장 mapping에 `reNtceYn`, `befBidBbancNo` 계약을 추가한다.
- 공식 재공고 Y/N 우선순위, 등록공고와 Y 조합, 이전 번호 공백·길이·형식, 같은 번호 차수 fallback을 검증한다.

### mat174-notice-event-recording

- 실제 적용된 공고 command만 정정 사건 후보로 만들고 같은 변경 replay와 연속 정정을 구분한다.
- 명시적 이전 공고번호 우선, 필드 부재 시 같은 번호 이전 차수 규칙으로 재공고 관계를 연결한다.
- 이전 공고가 늦게 수집되는 경우 미해결 관계를 정확한 번호로 재검사하고 한 번만 재공고 사건을 기록한다.

### mat174-result-completion-signal

- scalar·재입찰·예비가격 whole-set projection 결과가 이번 처리에서 처음 공개 가능해진 결과 ID를 반환하게 한다.
- `NOT_PUBLISHED` 또는 신규 행에서 공개 가능 상태로 가는 전이만 완료로 보고, 이미 열린 결과의 후속 갱신과 정상 0건은 새 완료로 보지 않는다.
- 분류번호와 재입찰번호가 다른 결과는 각각 완료 사건으로 기록한다.

### mat174-event-dispatch

- 공개된 대상의 미전달 사건, 활성 계정, 등록 시각, 현재 alert 상태를 한 번에 조회하고 account notification을 bulk 저장한다.
- 새 공고 publication 직후 보류 재공고 사건을 다시 전달하도록 기존 coordinator를 연결한다.
- 사건 생성·공개 동시 실행, 알림 해제 경합, 수신자 0명, 중간 실패와 replay에서 누락·중복이 없음을 검증한다.

### mat174-notification-contract

- 공고 알림 세 type과 표시 snapshot mapping을 기존 알림 조회·읽음 계약에 연결한다.
- 새 production public/protected/interface 함수에는 실제 입력, 반환값, 주요 실패를 설명하는 한국어 KDoc을 남긴다.
- 복잡한 private 함수에는 어떤 값을 받아 무엇을 기준으로 관계·수신자·상태 전이를 결정하고 어떤 결과를 만드는지 평이한 한국어로 남긴다. 내부 구현 용어만 나열하거나 코드를 문장으로 번역하는 주석은 쓰지 않는다.

## focused implementation validation

- parser/정규화: `.agents/bin/gradle-safe test --tests '*NaraBidNotice*ParserTest' --tests '*NaraBidNotice*NormalizerTest' --tests '*NaraBidNoticeUpsertCommandMapperTest'`
- 공고 저장·관계·사건 DB: `.agents/bin/gradle-safe test --tests '*BidNoticePersistenceAdapterTest' --tests '*BidNoticeAlertEvent*Test'`
- 개찰 전이: `.agents/bin/gradle-safe test --tests '*BidNoticeResultProjectionPersistenceAdapterTest' --tests '*BidNoticeResult*WholeSet*Test' --tests '*BidNoticeResultSourcePayloadJobFinalizerTest'`
- 전달·공개 경합: `.agents/bin/gradle-safe test --tests '*BidNoticeAlertEvent*Test' --tests '*BidNoticeUserPublication*Test' --tests '*NaraCollectionRunOperationPublicationCoordinatorTest'`
- 알림 회귀: `.agents/bin/gradle-safe test --tests '*AccountNotification*Test' --tests '*AccountBidNoticeAlert*Test'`
- 정적 규칙: `.agents/bin/gradle-safe ktlintCheck`

## inspect full QC

`.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`

## Inspect 인계

- 실제 diff 기준으로 공고 원문 수집 → 정정·재공고 판정 → 사건 원장 → 사용자 공개 gate → 계정 알림 insert → PostgreSQL NOTIFY → WebSocket/STOMP 전달 흐름을 코드 호출 순서대로 설명한다.
- 개찰은 분류·재입찰 실행별 첫 공개 가능 전이만 알린다는 것을 상태 전이 test와 함께 확인한다.
- 재공고 사건과 사용자 공개가 동시에 끝나는 transaction 경합을 실제 PostgreSQL 검증으로 확인한다.
- Wiki Update Check 후보는 재공고 식별 우선순위, 공고 사건 원장과 계정별 전달 분리, 개찰 실행별 최초 공개 알림 규칙이다. 최종 판정이 `UPDATE_REQUIRED`일 때만 `mate-docs`를 별도 commit·PR로 갱신한다.
