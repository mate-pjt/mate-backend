status: approved
readiness: ready
active_track: MAT-176-bid-deadline-reminders
linear_issue: MAT-176
repository: mate-backend
parent_issue: MAT-166
base_revision: fb248ae1e52e7ea81ff048df4eee38ed8261c196

# MAT-176 공고 마감 사전 알림

사용자는 2026-09-05 이 계획의 구현 진행을 승인했고, 총괄이 서브에이전트의 단계별 상세안과 결과를 검토·피드백하도록 위임했다. 전체 구현 전략은 아래 네 단계다. 총괄은 현재 단계의 상세안을 검토한 뒤에만 해당 단계의 편집 gate를 승인하고, 동작·범위가 바뀌면 사용자에게 다시 확인한다. 구현 범위의 원본인 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands와 dependency는 실제 Linear MAT-176에서 관리하며 이 계획에 파일 허용 목록을 복제하지 않는다.

## 목표와 한 PR의 경계

관리자가 서비스 공통 마감 알림 간격을 관리하고, 알림을 켜 둔 사용자가 각 예정 시점에 내부 알림을 받는다. 서버가 일시 중단돼도 마감 전 복구하면 미전달 알림을 다시 처리하고, 같은 계정의 같은 마감 알림은 한 번만 저장한다.

관리자 화면은 MAT-179, 테스트 프론트의 화면 연결은 MAT-177이 소유한다. 이메일·사용자별 간격·새 WebSocket 구현·새 관리자 로그인 체계·MAT-162·다른 공고 목록 리팩터링은 이 계획에 포함하지 않는다. MAT-174의 정정·재공고·개찰 사건 저장 경로는 변경하지 않는다.

규칙 API와 스케줄러를 나누어 배포하면 실제 알림이 생성되지 않는 설정만 남으므로 한 PR로 완성한다. 기존 초기 3일 전 규칙을 포함하며 UI 없이도 관리자 API와 기존 사용자 알림 API로 기능을 검증할 수 있다.

## 확정한 정책

- 초기 활성 간격은 3일 전 하나다. 관리자가 양의 정수와 DAY, HOUR, MINUTE를 조합해 여러 간격을 설정한다.
- 6일 전, 5시간 전, 10분 전 등 임의의 간격을 허용한다. 사용자별·공고별 간격은 두지 않는다.
- 1일과 24시간처럼 환산 간격이 같으면 같은 규칙으로 본다. 활성 규칙 사이의 동일 간격과 0 이하 값은 거부한다.
- 새 간격 또는 변경한 간격은 이미 지난 알림 시점에 소급 적용하지 않는다. 삭제는 아직 생성하지 않은 알림만 중단하며 과거 이력은 유지한다.
- 사용자가 알림을 켜기 전의 예정 시점은 소급하지 않는다. 해제·재등록 후에도 이전 등록 기간의 미전달 알림을 되살리지 않는다.
- 마감 시각은 bid_end_date다. 자격 등록 마감과 개찰 예정 시각으로 대체하지 않는다.
- 각 간격은 별도 알림이다. 서버 중단 중 여러 간격이 지났더라도 아직 마감 전이고 현재 수신 자격이 있으면 각각 복구한다.
- 마감이 끝났거나 공고가 취소·삭제됐으면 보내지 않는다. 마감 시각이 없으면 임의 시각을 만들지 않는다.
- 공고는 사용자에게 공개돼 있어야 한다. 계정은 수신 대상 확인 시점에 활성·미삭제 상태여야 한다.
- 전달 완료는 사용자 알림과 전달 기록의 DB commit이다. WebSocket 수신 성공이나 로그인 중 여부를 발송 성공 조건으로 사용하지 않는다.

## 시간 판단과 새 설정의 비소급

한 공고·규칙의 알림 예정 시각은 현재 입찰 마감 시각에서 환산 간격을 뺀 값이다.

    scheduledAt = deadlineAt - offsetMinutes
    scheduledAt <= now < deadlineAt
    rule.effectiveFrom <= scheduledAt
    notice.deadlineReminderEligibleFrom <= scheduledAt
    alert.registeredAt <= scheduledAt
    alert.disabledAt == null

경계 시각이 같으면 자격을 인정한다. 현재 공고 공개·취소·삭제, 계정 상태와 중복 전달 기록도 함께 확인한다.

예시: 15:00 마감의 30분 전 알림은 14:30부터 대상이다. 14:40 복구면 전송하지만 15:00 이상이면 전송하지 않는다. 반면 14:35에 새 30분 전 규칙을 만들거나 새로 알림을 등록한 사용자는 그 14:30 알림을 받지 않는다. 조회 범위를 최근 1분 같은 고정 구간으로 잘라 장애 중 누락을 영구히 놓치지 않는다.

스케줄러가 처음 읽은 시각으로 전체 발송을 확정하지 않는다. 실제 저장에 필요한 잠금을 확보한 뒤 Clock을 다시 읽어 마감 여부와 자격을 재확인한다. 이 판정 후 짧은 transaction이 commit되는 동안 시간이 흐르는 것을 0초 지연 보장으로 표현하지 않는다.

모든 업무 시각은 injected Clock과 OffsetDateTime/Instant를 사용한다. 동일한 순간의 UTC offset 차이나 PostgreSQL의 microsecond 정밀도 때문에 중복 key가 달라지지 않도록 DB에서 확정된 마감 값을 사용한다. 운영 시간 제한 측정에는 업무 시계가 아니라 단조 증가 경과 시간을 사용한다.

### 마감 변경을 위한 별도 기준

공고의 updated_at은 제목 등 다른 사실이 바뀌어도 갱신되므로 마감 알림 시작 기준으로 쓰지 않는다.

bid_notices에 deadline_reminder_eligible_from을 추가한다. 이 값은 현재 마감 시각으로 사전 알림을 적용하기 시작할 수 있는 서버 시각이며, 외부의 실제 마감 변경 시각을 주장하는 값이 아니다.

- 새 공고에 마감 시각이 있으면 저장 시각으로 초기화한다.
- 실제 최신 원문 반영에서 마감 시각이 다른 값으로 바뀌면, 공고 행 잠금을 확보한 뒤 확정한 서버 시각으로 갱신한다.
- 마감 시각이 null이 되면 기준도 null로 비운다. 다시 알려지면 새 적용 시각으로 시작한다.
- 같은 마감 시각의 제목 정정·재수집·stale/equal 원문은 이 값을 바꾸지 않는다.
- 배포 전 공고는 migration 실행 시각으로 초기화한다. 과거 변경 시각을 추정하지 않고 배포 전 예정 알림을 소급하지 않는다.
- 새 마감으로 계산한 예정 시각이 변경 반영 때 이미 지났다면 그 간격은 새로 발송하지 않는다. 이후 도래하는 간격은 새 마감 기준으로 발송한다.
- 마감이 A에서 B로 바뀌었다가 A로 돌아와도 이미 전달한 계정·공고·A·간격 조합은 다시 알리지 않는다.

## 저장 구조 초안

V104__bid_deadline_reminders.sql 한 개로 확장한다. 기존 migration은 수정하지 않는다.

### 관리자 규칙: bid_deadline_reminder_rules

- id: 규칙 식별자. 수정 때도 API resource ID를 유지한다.
- interval_value, interval_unit: 관리자가 입력한 값과 DAY/HOUR/MINUTE.
- offset_minutes: 비교·중복 판정에 사용하는 환산 분.
- effective_from: 현재 간격이 적용되기 시작한 서버 시각.
- revision: 관리자 동시 수정 충돌을 감지하는 양의 정수.
- created_at, updated_at, deleted_at: 생성·변경·삭제 시각. 삭제는 행을 제거하지 않는다.
- 변경 주체는 기존 AdminRequestActorResolver가 제공하는 principal과 nullable operatorId를 사용한다. 내부 인증에 없는 실제 관리자 계정 ID를 만들어 기록하지 않는다.
- deleted_at이 null인 offset_minutes에 partial unique index를 둔다.
- 양수 값·단위·환산 일치·시간 순서·양의 revision을 DB에서도 검증한다.
- 입력과 환산 결과는 양의 32-bit 정수 범위로 제한한다. 환산은 넓은 정수로 검사한 뒤 저장해 곱셈 overflow를 막는다. 일수 선택지를 제한하는 제품 정책이 아니라 저장 가능한 숫자 범위의 검증이다.
- 최초 규칙은 3 DAY / 4320분 / revision 1이다. migration 이후 규칙을 전부 삭제했더라도 재시작 시 기본 규칙을 되살리지 않는다.

간격 수정은 의미상 기존 간격 종료 + 새 간격 시작이다. 실제 분 수가 바뀌면 effective_from을 새로 설정한다. 같은 값·단위의 재저장은 no-op이며 시각과 revision을 보존한다. 1 DAY를 24 HOUR로 표시만 바꾸는 경우에는 환산 간격이 같으므로 effective_from은 보존하고 표시값·revision만 갱신한다. 과거 전달 이력에는 당시 간격을 별도로 보관한다.

### 전달 기록: bid_deadline_reminder_deliveries

- account_id, bid_notice_id, deadline_at, offset_minutes: 같은 알림인지 판단하는 네 값. 복합 unique 또는 primary key로 보호한다.
- rule_id, rule_revision, interval_value, interval_unit: 전달 당시 규칙 정보.
- scheduled_at: 알림 예정 시각.
- delivered_at: 실제 저장 판정 시각.
- notification_id: 함께 저장한 account_notifications 행의 ID. not-null unique FK로 연결한다.
- 계정·공고·규칙 참조와 예정/마감/전달 시각의 의미를 DB 제약으로 보호한다. 규칙 삭제·수정이 과거 기록을 지우거나 바꾸지 않는다.

전달 기록은 미래 예약 queue가 아니라 이미 저장에 성공한 알림의 근거다. 실제 사용자에게 보여줄 제목·본문·읽음 상태는 account_notifications가 계속 소유한다. PENDING/PROCESSING 같은 전달 상태 기계를 추가하지 않는다. 실패한 transaction은 두 기록 모두 남기지 않아 다음 조회에서 다시 대상이 된다.

account_notifications에는 BID_NOTICE_DEADLINE_REMINDER 종류를 추가한다. 기존 unique(account_id, deduplication_key)도 유지하며 key에는 공고 ID·동일 순간으로 정규화한 마감 시각·환산 분을 포함한다. 규칙 ID나 표시 단위로 같은 간격의 중복을 허용하지 않는다.

### 필요한 조회 근거

- 기존 공고 마감 시각 index를 재사용하고 현재 공개·취소·삭제 조건을 함께 적용한다.
- account_bid_notice_alerts에 공고 ID, 등록 시각, 계정 ID 순서의 활성 행 partial index를 추가해 공고별 수신자 조회를 지원한다.
- 전달 기록의 계정·공고·마감·분 unique key로 미전달 여부를 NOT EXISTS로 확인한다.
- 수신 자격이 있고 미전달인 등록자가 있는 공고·규칙만 후보로 찾는다. 모든 사용자 또는 모든 공고를 JVM으로 읽어 순회하지 않는다.
- 바인딩한 시각 범위, 제한된 후보 수와 keyset 순서를 사용한다. offset pagination으로 처리 중 사라지는 후보를 건너뛰지 않는다.
- 공고·규칙 후보뿐 아니라 수신자도 실행 안에서는 (registered_at, account_id) keyset으로 이어서 읽는다. 이미 확인한 앞부분을 매 batch 재검사하지 않고, 실제 행 잠금은 계정 ID 순서를 유지한다. cursor는 영구 완료 기록이 아니며 다음 실행에 초기화해 실패·동시 자격 변경의 미전달 대상을 다시 확인한다.
- 각 규칙에서 공고 마감 column을 가공하는 대신 `bid_end_date > now AND bid_end_date <= now + offset`의 범위 조건을 우선 사용한다. 수년치 과거 공고, 현실적인 활성 등록·전달 이력을 포함한 데이터로 EXPLAIN (ANALYZE, BUFFERS)를 확인한다. 대부분 이미 발송돼 결과가 없는 경우도 포함하며 LIMIT만으로 실제 읽기 비용이 제한된다고 가정하지 않는다.

## 관리자 HTTP 계약 초안

기본 경로: /api/v1/admin/bid-notice-deadline-reminder-rules

| 메서드 | 경로 | 입력 | 성공 응답 |
| --- | --- | --- | --- |
| GET | 기본 경로 | 없음 | 200, 활성 규칙 목록 |
| POST | 기본 경로 | value, unit | 201, 생성된 규칙 |
| PUT | /{ruleId} | value, unit, expectedRevision | 200, 저장된 규칙 |
| DELETE | /{ruleId} | query expectedRevision | 200, CommonResponse.success() |

목록은 offsetMinutes 내림차순, id 오름차순으로 반환한다. 처음에는 3일 전 한 행이며 활성 규칙이 없으면 빈 목록이다. 현재 관리자 공통 정책의 작은 집합이므로 사용자 공고 page와 별도의 pagination 체계를 만들지 않는다.

규칙 응답: id, value, unit, offsetMinutes, effectiveFrom, revision, createdAt, updatedAt. 삭제된 규칙은 활성 목록에서 제외하며 별도의 삭제 이력 조회 API는 추가하지 않는다.

입력 예시:

    POST { "value": 30, "unit": "MINUTE" }
    PUT  { "value": 6, "unit": "DAY", "expectedRevision": 1 }

모든 응답은 CommonResponse로 감싼다. 삭제는 body 없는 성공으로 반환하되 기존 wrapper를 유지하기 위해 204 대신 200을 사용한다. 삭제 완료 행의 중복 DELETE는 no-op 성공이며 존재한 적 없는 ID는 404다. 활성 행의 revision이 다르면 삭제·수정하지 않고 409로 응답한다. 수정하려는 행이 삭제됐으면 404다.

BidDeadlineReminderErrorCode를 새로 두어 잘못된 간격 BDR001(400), 규칙 미존재 BDR002(404), 동일 활성 간격 BDR003(409), 수정 충돌 BDR004(409)을 구분한다. 기존 전역 ErrorCode에서 BDR prefix 미사용을 확인했다. JSON binding·필수값·양수 ID/revision 같은 일반 입력 오류는 기존 GlobalErrorCode 계약을 유지한다. 메시지에 SQL, 원문, token을 넣지 않는다. 저장 계층은 해당 unique constraint 충돌만 간격 중복으로 바꾸며 관련 없는 DB 장애를 입력 오류로 숨기지 않는다.

관리자 인증은 기존 /api/v1/admin/**의 INTERNAL_API 권한 경계를 재사용한다. 일반 사용자 JWT만으로 정책을 읽거나 바꾸지 못한다. 새 관리자 JWT나 회사 권한 모델을 만들지 않는다. HTTP가 인증한 변경 주체를 기존 resolver로 application command에 전달하고 application은 필드·revision·주체의 유효성을 검증한다.

## 책임과 클래스 경계

새 namespace는 biddeadlinereminder로 통일한다. 기존 공고 목록 및 정정 사건 service에 마감 스케줄링을 섞지 않는다.

- domain/biddeadlinereminder: BidDeadlineReminderInterval, BidDeadlineReminderUnit, BidDeadlineReminderEligibilityPolicy. 환산·같은 간격의 의미·시간 경계를 소유한다.
- adapter/input/web/biddeadlinereminder: BidDeadlineReminderRuleController와 request/response DTO. HTTP binding, validation, status와 인증 주체 전달만 담당한다.
- application/port/input/biddeadlinereminder: BidDeadlineReminderRuleUseCase, ProcessBidDeadlineRemindersUseCase 및 command/result.
- application/service/biddeadlinereminder: BidDeadlineReminderRuleService, ProcessBidDeadlineRemindersService, BidDeadlineReminderDeliveryService. Clock, 단위 작업, 재확인 순서와 transaction을 조정한다.
- application/port/out/biddeadlinereminder: 규칙 저장·후보 조회·잠금 후 읽기·원자적 전달 저장 계약과 read model. jOOQ record를 노출하지 않는다.
- adapter/out/persistence/biddeadlinereminder: 규칙, 후보 조회, 전달 저장 adapter. SQL 조건·index·행 잠금·unique 충돌 처리를 소유한다.
- adapter/input/scheduler/biddeadlinereminder: BidDeadlineReminderScheduler. ShedLock을 획득한 실행에서만 처리 use case를 호출하고 안전한 실행 결과를 남긴다.
- global/config/properties/BidDeadlineReminderProperties: 실행 간격, 처리량·시간 제한, enable 설정 검증.
- 기존 BidNoticePersistenceAdapter: 실제 마감 값 변경에서만 알림 적용 기준을 갱신한다. 일반 공고 조회 응답에는 새 내부 필드를 노출하지 않는다.

주요 입력 계약 예시:

    rules.list(): List<BidDeadlineReminderRuleResult>
    rules.create(command: CreateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult
    rules.update(command: UpdateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult
    rules.delete(command: DeleteBidDeadlineReminderRuleCommand): Unit
    worker.processDue(): BidDeadlineReminderRunResult

처리 결과에는 확인한 후보 수·새로 저장한 알림 수·재확인으로 제외한 수·실패 batch 수만 둔다. 운영 로그에 계정 목록, 공고명, 이메일, 알림 본문, 인증값을 남기지 않는다.

## 스케줄러와 실행 제한

기존 PostgreSQL ShedLock provider와 usingDbTime 설정을 재사용한다. 모든 서버에서 같은 잠금 이름 bidDeadlineReminderWorkerLock을 사용한다. 별도 Redis나 broker를 추가하지 않는다.

- 기본 fixed-delay 10초. 작업이 끝난 뒤의 대기 간격이며 10초 이내 전달 SLA를 의미하지 않는다.
- 초기 운영값: lockAtLeastFor 1초, lockAtMostFor 5분.
- 한 실행은 후보 최대 50개, 한 전달 transaction은 수신자 최대 200명으로 제한한다.
- 실행은 약 20초의 경과 시간 예산 안에서 새 batch 시작을 멈추며, 이미 시작한 transaction은 10초 제한으로 끝낸다. DB 조회·잠금 대기도 유한 timeout으로 제한한다.
- 실행 간격·batch·시간 예산은 양수, lock 최소 시간은 최대 시간보다 작아야 한다. 정상 실행 예산과 단일 transaction 종료 여유보다 lockAtMostFor가 충분히 길도록 검증한다.
- 잠금을 얻지 못한 서버는 이번 실행을 건너뛴다. 정상 실행과 중복 실행 감소는 ShedLock이 맡고, 만료 후 중첩·직접 use case 재호출·재시도에서의 저장 정확성은 DB가 맡는다.
- scheduler-enabled 설정으로 실행을 중단할 수 있다. 운영 기본은 활성이고 자동 tick이 필요 없는 통합 테스트는 이 worker를 명시적으로 비활성화한다.

ShedLock의 lockAtMostFor는 작업 강제 종료 장치가 아니다. 잠금 유효 시간을 넘긴 기존 실행을 자동 중단한다고 가정하지 않는다. 실제 PostgreSQL 공유 잠금을 사용하는 두 실행의 경쟁과, lock 만료를 가정한 동시 저장 모두 검증한다.

## 한 batch의 실제 저장 흐름

1. 마감이 아직 남았고 예정 시각이 지난 활성 규칙·공개 공고 중, 자격 있는 미전달 사용자가 있는 후보를 제한된 수로 조회한다. 마감이 가까운 공고부터 처리하고 같은 시각의 순서를 공고·규칙 ID로 고정한다.
2. 한 공고·규칙의 수신 후보 계정 ID를 최대 200개만 고른다. 이 목록은 확정 수신자가 아니라 잠금·재확인 대상이다.
3. 별도 delivery service의 짧은 transaction에서 계정 FK 보호 잠금, 규칙 잠금, 공고 잠금, 등록 행 잠금을 일관된 순서로 얻는다.
4. 잠금 후 Clock을 다시 읽고 최신 규칙 값·적용 시작·공고 마감·공개·취소·삭제·현재 등록 시작·해제·계정 활성 상태를 재확인한다. 규칙/마감이 후보 조회 이후 달라지면 오래된 후보로 저장하지 않는다.
5. 전달 기록을 다시 확인하고 새로운 사용자 알림을 batch 저장한 뒤 해당 notification ID들과 전달 기록을 같은 transaction에 저장한다. expected unique 충돌은 기존 동일 알림을 유지하며, 예상하지 못한 불일치·저장 실패는 전체 batch를 rollback한다.
6. commit 뒤 기존 PostgreSQL trigger가 사용자 알림 변경 신호를 낸다. 이 worker는 STOMP나 외부 네트워크를 직접 호출하지 않는다.
7. 남은 미전달 사용자는 다음 batch/tick에서 찾는다. 중간 실패한 후보는 그 실행 안에서 무한 반복하지 않고 다른 후보를 처리한 뒤 다음 tick에서 다시 확인한다. 실패 후보가 뒤 후보를 영구히 가리는 구조를 피한다.

### 잠금 순서와 경합

기존 알림 등록 요청은 account FOR UPDATE 뒤 notice와 alert를 잠근다. 새 알림 INSERT의 account FK 잠금과 이 순서가 역전되지 않도록, 전달 후보 계정을 ID 순으로 먼저 FOR KEY SHARE 잠금한다. 이는 계정 상태를 FOR UPDATE로 고정하는 정책이 아니라 FK 충돌 순서를 맞추는 수단이다.

그다음 rule FOR SHARE, notice FOR UPDATE, alert를 account ID 순 FOR UPDATE로 잠근다. rule 변경·삭제는 rule FOR UPDATE를 사용하고 공고나 등록 행을 잠그지 않는다. 수신자의 활성·미삭제 판정은 마지막 수신 조회 시점에 수행하며, 이후 동시 상태 변경이 이미 진행 중인 저장까지 취소한다는 보장을 추가하지 않는다.

계정·규칙·공고·등록 변경과 실제 row blocking을 관측하는 동시성 테스트로 이 순서를 확인한다. 테스트가 입증하지 못한 잠금 안전성을 계획 문장만으로 통과 처리하지 않는다.

여러 batch를 전체 run transaction으로 감싸지 않는다. 단일 후보 실패는 해당 batch만 취소하고 이미 성공한 다른 알림은 유지한다. transaction timeout·DB 오류 때문에 실패한 알림은 마감 전 재시도할 수 있으며 마감 이후에는 생성하지 않는다.

## 알림 표시

type은 BID_NOTICE_DEADLINE_REMINDER, resourceId는 공고 ID, actionPath는 서버가 만든 /bid-notices/{id}다. 입력 원문에서 외부 링크를 만들지 않는다.

제목·본문은 저장 시점의 공고명과 마감 일시를 안전한 길이로 보존한다. 지연 복구 시 실제로 20분만 남았는데 “30분 남았습니다”라고 쓰지 않는다. 예정 간격은 알림 기준으로 설명하고 정확한 마감 일시를 함께 안내한다. 화면 실시간 미읽음 수, 목록과 읽음 처리 계약은 변경하지 않는다.

## 검증 계획

새 코드 실행은 승인 후 implement/test 단계에서 한다. 지금 설계 단계에서는 Gradle이나 수신자 알림 생성을 실행하지 않는다.

| 경계 | 반드시 검증할 것 |
| --- | --- |
| 간격 | 3일 초기값, 6일/5시간/10분, 양수·정수·단위, 환산 overflow, 1일/24시간 중복 |
| 규칙 변경 | 추가·변경의 비소급, 표시 단위만 바꿀 때 시작 시각 보존, 동일 저장 no-op, 삭제 이력 보존, 빈 정책 재시작, 동시 동일 간격 추가, revision 충돌 |
| 예정 시각 | 직전 미전송, 정확한 예정 시각 전송, 14:40 복구 전송, 정확한 마감 시각 미전송, 여러 간격 개별 복구 |
| 등록·계정 | 예정 시각 전/같음/후 등록, 해제, 재등록, 비활성·삭제, 다른 계정 격리 |
| 공고 | 공개 전·삭제·취소·마감 없음 제외, 마감 변경의 새 기준, 제목만 변경 시 보존, stale/equal no-op, A→B→A 중복 방지 |
| 저장 | 계정·공고·마감·분 unique, 다른 간격/새 마감의 독립성, 알림·전달 기록 동시 rollback, 재시도 후 한 건, DB timestamp offset/precision |
| 경합 | 실제 ShedLock 2-worker 경쟁, 잠금 만료 후 중첩 가정, 등록/해제/규칙 변경/마감 변경과 발송 경합, FK 잠금 역전 방지 |
| 처리량 | 수신자 batch 경계, keyset 누락 방지, 큰 수신자 목록을 무제한 적재하지 않음, 한 후보 실패가 다른 후보를 가리지 않음 |
| HTTP·보안 | DTO·정렬·CommonResponse·상태 코드, 운영 token 필수 설정에서 미인증/일반 사용자 거절, 누락·잘못된 revision, 안전한 오류 |
| 기존 전달 | 실제 PG 저장→기존 STOMP 신호→HTTP 알림 목록/미읽음/읽음, 다른 계정 격리 |
| 주석 | 변경 production 함수 전수의 입력·반환·실패·시간 의미, 규칙 소유 위치, 복잡한 본문 흐름 주석 |

Focused 명령 대상은 BidDeadlineReminder*Test와 변경한 BidNoticePersistenceAdapterTest, 기존 알림 reader 테스트다. migration 전용 검증은 migrationTest로 실행한다. 최종 명령과 실제 허용 경로는 Linear MAT-176에서 확인한다.

새 알림 type의 응답·읽음·DB 제약, 새 migration과 index를 실제 PostgreSQL로 확인한다. mock만으로 ShedLock·unique·row lock·rollback 성공을 주장하지 않는다. 네트워크 E2E는 실제 PostgreSQL·STOMP·HTTP 검증이며 아직 없는 MAT-179/MAT-177 브라우저 화면의 완성 검증으로 부르지 않는다.

## 구현 단계와 인계

1. mat176-rule-contract: migration·간격 domain·규칙 API·보안·revision 충돌·초기값과 비소급 계약. 이 단계만 별도 PR로 내지 않고 focused 검증 후 다음 단계로 간다.
2. mat176-deadline-basis: 실제 마감 변경에만 적용 기준을 갱신하고 기존 공고 저장의 최신성·count·재공고 이력 계약을 보존한다.
3. mat176-due-delivery: 제한된 미전달 후보 조회, 잠금 후 재확인, 알림·전달 이력 원자적 저장과 오류·동시성 검증.
4. mat176-scheduler-integration: ShedLock·실행 제한·관측 결과·기존 신호 연동을 연결하고 전체 self-audit을 완료한다.

설계는 이 대화에서 직접 소유한다. 사용자의 최신 지정에 따라 구현은 GPT-6 Astra medium subagent, 독립 test는 새 GPT-6 Astra medium subagent, 독립 review는 새 GPT-6 Astra xhigh subagent로 진행하고 총괄은 단계별 피드백·책임 분리·명세·주석을 확인한다. 별도 사용자 작업을 새로 만들지 않는다. 독립 test/review 후 총괄이 inspect와 실제 네트워크 E2E 근거를 확인한다. commit·push·PR은 별도 사용자 승인 전에는 수행하지 않는다.

## 주석·문서·배포

주석은 .agents/rules/10_code_comments.md 전체를 따른다. 공개/interface 함수의 @param, non-Unit @return, 주요 실패와 private의 비자명한 시간·단위·잠금 의미를 빠짐없이 검토한다. “어떤 값을 받아 어떤 조건으로 무엇을 저장하거나 반환하는지”를 평이한 한국어로 적고, 업무 규칙과 이유는 domain/input 계약에, SQL 잠금·제약의 이유는 저장 계층에 둔다. 구현체 override에 같은 공개 계약을 복제하지 않는다.

장기 문서는 이미 합의한 기본 마감 정책을 포함한다. 장애 복구와 새 적용 기준이 추가 설명을 필요로 하는지 inspect가 최종 판단한다. 작업 현황은 Linear로만 관리하며 설계 단계에서 mate-docs에 구현 상태를 추가하지 않는다.

V104는 추가형 schema다. 이미 저장한 새 알림 enum을 모르는 구버전 reader로 단순 rollback하지 않는다. 장애 시 worker를 끄고 새 enum을 읽는 호환 reader를 유지하면서 수정 버전으로 복구한다. 기존 알림·전달 이력이나 새 table/column을 삭제해 복구하지 않는다. 외부 메일 발송은 없으며 기존 NOTIFY transaction 경계를 유지한다.
