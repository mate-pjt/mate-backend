# MAT-181 관리자 직접 사용자 알림

status: approved
readiness: ready
active_track: MAT-181-admin-direct-notifications
linear_issue: MAT-181
parent_issue: MAT-166
repository: mate-backend
baseline: origin/main@bdb30f9

## 승인과 범위 원천

실행 범위의 원천은 Linear MAT-181의 '실행 계약 — 전체 계획 승인됨'다. goal/done_when/non_goals/allowed_files/risk_checks/validation_commands의 권위 있는 사본은 Linear 한 곳에 둔다. 이 계획서는 그 계약을 구현하는 구조·순서·검산을 설명한다.

2026-09-07 사용자는 직접 작성과 템플릿 불러오기를 모두 지원하고, 이번 발송 내용을 고쳐도 원본 템플릿을 바꾸지 않는 작성 방식을 승인했다. 그 뒤 총괄이 Linear 실행 계약과 전체 계획을 제시하고 구현 진행을 물었으며, 사용자는 다시 '좋아'라고 승인했다. 전체 계획과 총괄의 단계별 전략·피드백 위임은 승인됐고 commit/push/PR은 포함하지 않는다.

총괄이 이 task에서 design workflow를 직접 수행했다. 기본 repository의 최신 main에서 MAT-181 branch를 만들었으며 새 사용자 task나 worktree는 만들지 않았다. 이전 MAT-178 계획은 병합된 Git 이력에 보존돼 있다. 구현/독립 test는 각각 새 GPT-6 Astra medium 서브에이전트, review는 새 GPT-6 Astra xhigh, 단계별 전략·결과 피드백과 inspect는 총괄 소유다.

결과는 Backend 한 개 PR이다. MAT-182 관리자 UI, MAT-177 사용자 UI는 수정하지 않는다. 이메일·외부 Push·예약·발송 취소/회수·개인화 변수·HTML 편집기·첨부파일·새 관리자 인증은 만들지 않는다. 장기 문서는 inspect에서만 갱신 여부를 판정한다.

## 기존 계약을 확인한 결과

- AccountNotificationPort와 V100: 계정+deduplication_key 고유 제약, title/body/actionPath snapshot, 기존 사건·읽음 보존.
- AccountNotificationController: /api/v1/me/notifications 및 unread-count/read에서 기존 CommonResponse/no-store·소유 계정 검증. type 추가 이외 HTTP 모양을 바꾸지 않는다.
- V101: 실제 알림 INSERT/최초 읽음 commit 뒤 PostgreSQL NOTIFY. 기존 STOMP는 변경 신호만 전달한다. 새 발송용 브로커나 WebSocket 연결을 만들지 않는다.
- InternalApiSecurityConfigurer/AdminRequestActorResolver: /api/v1/admin/**는 INTERNAL_API 권한이며 현재 실제 principal은 internal-api, operatorId는 null일 수 있다. 관리자 개인 이름·ID를 추정하지 않는다.
- CompanyMemberships: ACTIVE 소속, Account ACTIVE/deleted_at 없음. 회사에는 일반 ACTIVE status 열이 없으므로 companies.deleted_at으로 회사 존재/활성을 확인한다.
- CompanySearchPersistenceAdapter.joinableCondition은 가입 대상 정책으로 인증 회사에 가려진 미인증 회사를 제외한다. 관리자 안내의 대상 정책이 아니므로 이 조회를 재사용하지 않는다. 동일 사업자번호의 다른 실제 회사도 회사 ID로 선택할 수 있어야 한다.
- 기존 AdminAuditAction/TargetType는 수집 재실행 전용이다. 이를 광범위하게 확장하지 않고 새 템플릿/발송/재처리 데이터에 실제 인증 주체와 시각을 기록한다.
- 기존 마감 worker의 제한된 묶음·ShedLock·독립 트랜잭션 형태를 참고하되 그 패키지에 직접 발송 로직을 추가하지 않는다.
- 현재 Web Reference는 알 수 없는 알림 종류에도 제목·본문을 표시하는 fallback이 있다. 이동 경로 클릭과 관리자 직접 알림 전용 표시는 MAT-177의 계약이다. 이 Backend 작업만으로 새 화면의 브라우저 E2E 완료를 주장하지 않는다.

## 사용자에게 보이는 흐름

1. 내용을 직접 쓰거나 템플릿을 불러온다. 템플릿 사용 시에도 이번에 보낼 최종 내용을 명시하며 원본 변경 요청과 분리한다.
2. 전체/한 회사/한 사용자를 선택한다. 예상 수신자 수와 정규화된 제목·본문·연결 정보를 확인한다. 미리보기는 어떤 알림이나 명단도 저장하지 않는다.
3. 발송 확정 요청 때 현재 자격으로 대상 명단과 실제 내용을 원자적으로 보존한다. 예상 인원과 실제 확정 인원은 시점 차이로 다를 수 있다. 확정 인원이 0이면 접수하지 않는다.
4. 202는 발송 작업의 접수이지 모든 사용자 전달 완료가 아니다. 서버가 확정된 명단을 최대 200명씩 처리하며 이력에서 상태·건수를 조회한다.
5. 완료되지 않은 수신자만 자동 재시도하고, 한도 이후 실패한 대상은 관리자가 동일 발송 안에서 재처리한다. 성공한 알림·읽음 시각·기존 내용은 그대로다.

발송 뒤 가입·소속·계정 상태 변경은 확정 명단을 다시 계산하는 근거가 아니다. 비활성 계정이 자기 알림에 접근할 수 있는지는 기존 사용자 인증이 계속 차단한다. 다른 회사나 이후 가입자에게 대상을 재할당하지 않는다. 서버에 개인 알림이 저장되면 전달 완료이며 접속·STOMP 수신·읽음을 기다리지 않는다.

## 도메인과 입력 모델

adminnotification 안에 책임별 독립 타입을 둔다.

- AdminNotificationTarget: ALL_ACTIVE_ACCOUNTS, COMPANY_ACTIVE_MEMBERS(companyId), ACCOUNT(accountId). 하나의 선택만 유효하고 ID는 양수다.
- AdminNotificationContent: title, body, actionPath?. 공백만 있는 제목/본문을 거부한다. 제목은 1~300자, 본문 1~5000자, 경로는 최대 1000자다. UTF-16 code unit과 PostgreSQL char_length 차이를 검증하고 짝이 없는 surrogate/NUL을 거부한다.
- 제목은 한 줄, 본문은 평문·개행을 지원한다. CRLF는 LF로 정규화하고 양끝 공백을 정리한다. 본문 개행/탭 외 제어문자는 거부한다. HTML은 실행하는 콘텐츠 형식으로 지원하지 않는다.
- actionPath는 null 또는 앱 내부 절대 경로다. 외부 URL, //, 역슬래시, 제어/공백, slash/backslash의 인코딩 우회 등 기존 V100 저장 제약을 만족해야 한다. 경로 존재나 각 수신자의 실제 자원 접근 권한을 이 발송 API가 대신 보장하지는 않는다. 연결 화면의 API가 기존 권한을 검사한다.
- AdminNotificationTemplateReference: templateId + expectedRevision. 둘 다 없으면 직접 작성, 하나만 있으면 오류다. 템플릿 내용과 달라진 최종 문구도 허용한다.
- AdminNotificationActor: 신뢰한 인증 경계에서 전달한 principal, 확인된 경우만 operatorId. request body의 작성자 값을 사용하지 않는다.
- Template: name 1~100자, content, revision, disabledAt?. 비활성 템플릿은 과거 참조와 조회만 유지하고 새 발송에는 사용하지 않는다.
- Dispatch: 확정 요청, 실제 내용, 대상 방식·ID·표시 요약, 템플릿 출처·이름·버전, 생성 주체·시각, 총/전달/실패 수, 현재 상태를 소유한다.
- Recipient: 확정된 accountId, PENDING/PROCESSING/RETRY_WAIT/DELIVERED/FAILED, 시도 횟수·처리권·다음 시각·안전한 실패 이유·notificationId.
- RetryRequest: 어떤 관리자 요청이 어느 발송의 실패 대상을 다시 처리하게 했는지 기록한다.

동일 requestKey의 관찰 결과와 재처리 의미는 input use case 계약에 둔다. DB unique/행 잠금/claim token 비교 이유는 persistence 경계에 둔다. 주석은 .agents/rules/10_code_comments.md의 입력·반환·규칙 소유·흐름·전수 검토 기준을 따른다.

## HTTP 계약

모든 경로는 /api/v1/admin 아래이며, CommonResponse와 Cache-Control: no-store를 사용한다. 인증/인가 실패는 기존 필터의 계약을 유지한다. 엄격한 정수·enum·필수 필드 조합과 길이를 HTTP 및 application 경계에서 검사한다.

| 메서드와 경로(공통 prefix 제외) | 입력 | 반환/의미 |
| --- | --- | --- |
| GET /notification-templates | activeOnly 기본 true, page=0, size=20(최대 50) | 200, 이름·내용·revision·비활성/생성/수정 정보와 page |
| GET /notification-templates/{templateId} | 양수 ID | 200, 비활성 포함 저장된 템플릿 |
| POST /notification-templates | name, title, body, actionPath? | 201, revision 1 |
| PUT /notification-templates/{templateId} | name, content, expectedRevision | 200, 새 revision. 동일 내용은 no-op |
| DELETE /notification-templates/{templateId} | expectedRevision query | 200, data 없는 비활성화 성공. 기대 revision 검사를 생략하지 않음 |
| GET /notification-targets/companies | query, page=0, size=20(최대 50) | 200, companyId/companyName/businessNumber/verificationStatus만 |
| GET /notification-targets/accounts | query, page=0, size=20(최대 50) | 200, accountId/name/가입 이메일만 |
| POST /notification-previews | target, 최종 content, templateReference? | 200, 실제 표시 내용·대상 요약·예상 인원·checkedAt. 저장 없음 |
| POST /notification-dispatches | UUID requestKey, target, 최종 content, templateReference? | 새 접수 202와 Location, 동일 요청 재전송 200 기존 발송 |
| GET /notification-dispatches | status?, page=0, size=20(최대 50) | 200, 최신 생성 시각·ID 내림차순 page. 긴 본문/명단 제외 |
| GET /notification-dispatches/{dispatchId} | 양수 ID | 200, 당시 내용·대상·출처·주체·시각·revision·건수·상태 |
| GET /notification-dispatches/{dispatchId}/recipients | status?, afterAccountId?, size=50(최대 100) | 200, 계정 ID 오름차순 cursor page·처리 상태·시도·안전한 실패 코드 |
| POST /notification-dispatches/{dispatchId}/retries | UUID requestKey, expectedRevision | 새 재처리 202, 동일 요청 재전송 200. 실패 대상만 재개 |

회사 검색은 2자 이상 회사명 부분 검색 또는 숫자 10자리 사업자번호 정확 검색을 사용한다. 가입용 company search와 달리 동일 사업자번호의 인증/미인증 회사를 모두 구분한다. 계정은 2자 이상 이름 부분 검색 또는 가입 이메일 정확 검색을 사용한다. 빈 검색으로 전체 계정/개인정보를 열거하지 않는다. 검색어 길이·page 곱셈/offset에 상한을 두고 SQL 패턴 문자를 escape한다. 제한 시간 초과를 '검색 결과 없음'으로 반환하지 않는다. 가입 이메일은 검색 식별 보조이지 로그인 identity나 직접 알림 전송 경로가 아니다.

미리보기 인원은 예약된 수신자 수가 아니다. 발송 확정 API는 클라이언트가 보낸 예상 인원이나 수신자 ID 배열을 진실로 취급하지 않는다. 템플릿 참조를 보낼 때 최종 content를 생략해 서버가 나중에 최신 본문을 임의 선택하는 모드를 두지 않는다.

오류 초안:
- ADN001 400: 내용·대상·경로 등 업무 입력이 유효하지 않음.
- ADN002 404: 템플릿 없음.
- ADN003 409: 비활성 템플릿을 새 발송/수정에 사용.
- ADN004 409: template/dispatch expectedRevision 충돌.
- ADN005 404: 선택할 수 없는 회사·계정.
- ADN006 409: 확정 대상 0명.
- ADN007 409: 같은 requestKey에 다른 정규화 입력.
- ADN008 404: 발송 없음.
- ADN009 409: 아직 진행 중이거나 실패 대상이 없는 발송의 수동 재처리.
- JSON 문법·타입·필수 query 오류는 기존 공통 C001 경계를 유지. 예상하지 못한 DB 실패는 일반 5xx이며 정상 충돌로 숨기지 않는다.

## 저장 구조와 원자성

최신 main의 MAT-213 V109를 보존하고, 미병합 관리자 migration은 V110__admin_direct_notifications.sql로 이어 적용한다. 구현 직전 최신 main의 번호를 다시 확인한다. 이전 migration은 수정하지 않는다.

| 테이블 | 핵심 저장값/제약 |
| --- | --- |
| admin_notification_templates | 이름·content·revision>0·disabled_at·실제 생성/변경 principal/operator ID·시각 |
| admin_notification_dispatches | UUID request_key unique·정규화 request_hash·대상 방식/선택 ID/표시 요약·실제 content·nullable source template ID/name/revision·확정 시각·주체·불변 recipient_count·delivered_count/failed_count·state/revision·next_process_at |
| admin_notification_recipients | PK(dispatch_id, account_id), 처리 상태·attempt_count/total_attempt_count·claim_token/lease_expires_at·next_attempt_at·안전한 failure_code·notification_id/delivered_at |
| admin_notification_retry_requests | PK 또는 unique(dispatch_id, request_key), 요청 hash·expectedRevision·수락한 실패 대상 수·재처리 회차·실제 요청 주체·시각 |

account_notifications에는 새 열 대신 ADMIN_DIRECT_NOTIFICATION enum 허용 값을 추가한다. resource_id는 dispatchId이며 deduplication_key는 ADMIN_DIRECT_NOTIFICATION:{dispatchId}다. 기존 모든 enum 값을 유지한다. 내용과 actionPath 저장 제약, 양수 ID, 시간/상태 일치, count 범위, template reference의 둘 다 null/둘 다 존재, target 필드의 배타 조합을 DB에서도 검사한다.

발송·수신자·재처리의 FK는 기존 계정/회사/템플릿과 이력을 함부로 지우지 않도록 RESTRICT를 기본으로 한다. 개별 회사 소속 행을 수신자 이력의 소유자로 사용하지 않는다. 소속 변경 이후에도 확정 계정 ID는 유지한다.

명단 확정:
1. 입력을 정규화하고 requestKey를 조회한다. 이미 접수한 키는 저장된 hash를 비교한 뒤 현재 상태를 반환한다. 이후 템플릿 비활성이나 계정 변화로 원래 성공 결과를 뒤집지 않는다.
2. 새 요청이면 요청 행의 unique 보장을 획득하고, 선택 템플릿의 최신 revision/활성을 같은 짧은 거래에서 잠가 확인한다.
3. 한 INSERT SELECT에서 확정 당시 조건에 맞는 accountId 전체를 DB 명단으로 저장한다. 회사 존재·소속·계정 자격을 이 단일 대상 조회에 함께 반영한다. Java 메모리에 전체 명단을 올리거나 live 명단을 여러 페이지로 다시 읽지 않는다.
4. SQL이 실제 저장한 인원으로 recipient_count와 대상 요약을 확정한다. 대상 0명·제약·시간 제한 실패이면 요청 행과 명단 전체를 롤백한다.
5. content/출처/명단/접수 상태가 함께 commit된 뒤 202를 반환한다. 응답 유실은 같은 키로 재조회한다. UI가 누른 wall-clock이나 DB commit 시각을 정밀 복원한 필드라고 주장하지 않는다.

'발송 확정 당시'는 서버가 이 원자적 명단 확정을 위해 읽은 일관된 DB 상태를 뜻한다. 그 조회 이후 commit된 가입·소속 변경을 retroactively 반영하지 않는다. PostgreSQL READ COMMITTED의 일반 SELECT는 문장 시작 시점 snapshot을 보지만, 여러 문장은 서로 다른 상태를 볼 수 있으므로 대상을 단일 SELECT로 복사한다. [PostgreSQL transaction isolation](https://www.postgresql.org/docs/current/transaction-iso.html)

## 분할 처리·동시성·재시도

3가지 거래를 구분한다. 전체 실행에는 긴 거래를 열지 않는다.

A. 처리권 확보: 처리 가능한 발송 한 행을 잠그고, 다음 처리 시각이 된 수신자 최대 200명을 accountId의 안정 순서로 선택한다. 각각 PROCESSING·새 claimToken·leaseExpiresAt·시도 횟수를 기록하고 commit한다. 잠긴 작업을 건너뛰는 SKIP LOCKED는 이 worker 후보 확보에만 사용하고 '전체 대상 확정'에는 쓰지 않는다. [PostgreSQL SELECT locking clause](https://www.postgresql.org/docs/current/sql-select.html)

B. 실제 전달: 같은 dispatch→recipient 순서로 잠근 뒤 현재 claim token과 상태를 다시 비교한다. 보유한 수신자에게 당시 content로 account_notifications를 INSERT하고 notificationId와 DELIVERED 상태·전달 수를 같은 거래에서 기록한다. 정상 중복은 같은 발송·계정·내용·notificationId 계약을 확인한 경우만 인정한다. 다른 DB 오류나 내용 불일치를 ON CONFLICT 성공처럼 삼키지 않는다. commit 이전에는 완료 건수나 실시간 전달 성공을 보고하지 않는다.

C. 실패/복구 기록: B가 롤백되면 별도 짧은 거래에서 아직 같은 claim token을 소유한 PROCESSING 행에만 retry/failed를 기록한다. B의 commit은 성공했지만 응답이 유실됐다면 DELIVERED 행은 일치하지 않으므로 실패로 되돌리지 않는다. 다른 worker가 회수한 처리권에 늦게 도착한 성공/실패 역시 무시한다.

expired lease는 DB의 현재 상태와 token을 확인해 다시 처리 가능한 상태로 전환한다. 회수와 늦은 worker의 전달은 같은 잠금 순서와 조건부 갱신으로 직렬화한다. 과거 token으로 미완료 상태를 덮지 못하며 전달 당시 DB unique가 최종 중복을 방어한다. 내부 DB 알림만 기록하므로 SMTP 같은 외부 접수 불명확 상태를 새로 만들지 않는다.

자동 시도는 회복 회차당 최대 5회, 30/60/120/240초 등 지수 증가 및 최대 5분 cap이다. 장기 DB 장애로 실패 기록 자체가 안 되면 lease 회수 경로가 복구한다. 처리권 만료도 횟수 한도를 적용한다. 오류 메시지/원문 SQL 대신 제한된 실패 코드와 exception 종류만 기록한다.

수동 재처리는 terminal PARTIALLY_FAILED/FAILED의 FAILED 수신자만 PENDING으로 되돌린다. requestKey·expectedRevision 검사, 변경 인원·주체·시각 기록, failed_count 감소와 새 회차의 attempt 초기화를 같은 거래에 둔다. total_attempt_count는 보존한다. DELIVERED·내용·원래 명단·읽음 상태는 손대지 않는다. 같은 재처리 키의 재전송은 실제 재처리를 또 하지 않고 저장된 재처리 결과를 반환한다.

발송 상태는 다음 의미로 유지한다:
- ACCEPTED: 명단 저장 완료, 아직 처리 시작 전.
- PROCESSING: 미완료 수신자가 남음. 재시도 대기·유효 처리권 보유도 포함.
- COMPLETED: 모두 DELIVERED.
- PARTIALLY_FAILED: 미완료 0, DELIVERED와 FAILED가 모두 있음.
- FAILED: 미완료 0, 전원이 FAILED.

총원은 불변이다. delivered_count/failed_count는 동일 거래에서 실제 상태 전이한 행 수로만 증가/감소시킨다. outstanding은 총원-전달-실패다. 발송 row lock으로 카운터 전이와 재처리를 직렬화해 매번 전체 명단 COUNT를 반복하지 않는다. 후속 처리 시각은 미완료/만료 index에서 가장 이른 값만 조회한다.

## 조회 비용과 실행 한도

- dispatch의 처리 가능 state + next_process_at,id 부분 index, 최신 이력 confirmed_at,id index.
- recipient의 (dispatch_id,next_attempt_at,account_id) 부분 index와 PROCESSING lease expiry index, 관리자 상태별 cursor 조회용 index.
- 기존 계정 활성/회사 소속 index를 확인하고 실제 SQL 실행 계획에 근거해 필요한 최소 대상 조회 index를 새 migration에 추가한다. LIMIT만으로 부분 문자열 검색·대상 명단 복사 비용이 작다고 가정하지 않는다.
- 기본 scheduler delay 10초, 후보 최대 50건, 묶음 최대 200명, 한 실행 예산 20초. 한 후보의 큰 명단이 다른 발송을 영구히 굶기지 않게 후보별 첫 묶음을 순환한다.
- DB 거래 최대 10초, lock wait 최대 2초, claim lease 기본 60초. 실행 예산·단일 거래 종료 여유보다 긴 ShedLock atMost 기본 5분, atLeast 기본 1초. 값 관계는 AdminNotificationProperties에서 검사한다.
- API 명단 확정도 유한 거래/statement timeout을 사용한다. 아주 큰 명단이 예산을 넘으면 접수 전체가 실패할 수 있음을 명시하고, 임의 수신자 cap으로 일부만 성공시켜서는 안 된다.
- 기본 automatic scheduler ON, test profile에는 명시적 scheduler-enabled:false. OFF에서는 자동 실행이 없으며 기존 접수 작업을 완료로 오인하지 않는다. 직접 use case 테스트와 공식 격리 연동에서만 의도적으로 처리한다.
- 구성은 mate.admin-notification 아래 typed properties와 기존 설정 스캔을 사용한다. 공통 application나 타 기능의 conditional 설정을 변경하지 않는다.

## 클래스와 책임 방향

입력 adapter → input use case → application service → domain/output port → persistence 순서를 지킨다.

| 경계 | 주요 타입과 계약 |
| --- | --- |
| domain/adminnotification | Target, Content, TemplateReference, RecipientStatus, DispatchStatus, RetryPolicy |
| input port | AdminNotificationTemplateUseCase(list/find/create/update/disable), AdminNotificationTargetUseCase(searchCompanies/searchAccounts/preview), AdminNotificationDispatchUseCase(confirm/findPage/find/recipients/retry), ProcessAdminNotificationsUseCase(processDue) |
| application | TemplateService는 버전·수정 조합, TargetQueryService는 검색·미리보기, DispatchService는 확정/재처리/조회, ProcessAdminNotificationsService는 제한된 실행, AdminNotificationDeliveryService는 현재 처리권의 전달 거래 |
| output port | TemplatePort, TargetQueryPort, DispatchPort, RecipientDeliveryPort, RetryRequestPort. 입력/결과는 별도 command/result/read model |
| persistence | 포트별 adapter와 가까운 target SQL/content mapper/bulk writer. generated jOOQ 타입은 여기에서만 사용 |
| web | 템플릿·대상·발송 Controller, 전용 request/response, 요청 actor 변환·no-store |
| scheduler/config | AdminNotificationScheduler + AdminNotificationProperties. 새 ShedLock 이름 adminNotificationWorkerLock |

주요 메서드는 다음 의도를 가진다. 실제 파일 쪼개기는 승인된 allowed_files 안에서 cohesive responsibility에 맞추되 범용 Manager/Helper 패키지를 만들지 않는다.

- confirm(command: ConfirmAdminNotificationCommand): AdminNotificationDispatchAcceptanceResult
- preview(query: PreviewAdminNotificationQuery): AdminNotificationPreviewResult
- retry(command: RetryAdminNotificationCommand): AdminNotificationRetryResult
- processDue(): AdminNotificationRunResult
- claim(command: ClaimAdminNotificationRecipientsCommand): AdminNotificationClaimResult
- deliver(command: DeliverAdminNotificationClaimCommand): AdminNotificationDeliveryResult

타 기능 서비스나 HTTP를 호출해 데이터를 우회 수집하지 않는다. template 수정과 dispatch 확정은 같은 template row에 대한 현재 상태 확인을 사용하되 대상 전체의 account/company 행을 장시간 FOR UPDATE로 잠그지 않는다. 구현 시 FK 잠금·bulk 순서·다른 기능의 account 잠금과 실제 경쟁을 테스트한다.

## 검증 전략과 구현 coding steps

1. domain/DB: 4개 테이블·enum·제약·index·정규화·상태/재시도 규칙. 빈 DB 이관과 V108 기준 상향 이관·replay, 기존 알림 종류와 기존 데이터 보존.
2. template/target: 템플릿 CRUD·revision·원본 보존, 회사/계정 검색·권한·미리보기. 같은 번호의 인증/미인증 회사, 종료된 소속·비활성/삭제 계정, 길이·Unicode·경로 입력.
3. dispatch acceptance/read/retry: 요청 중복·상이 payload, 명단 확정/0명/실패 rollback, 가입/탈퇴 경쟁, 상태/집계/이력, 실패 대상 재처리 멱등성.
4. delivery/scheduler: claim·lease·bulk notification 원자성, 두 worker·늦은 성공/실패·commit 불명확 복구·재시도 한도·공정성, 실제 NOTIFY와 계정별 REST·읽음 보존.
5. 총괄 self-audit 피드백과 새 독립 test/review, 전체 inspect 및 격리 연동. 후속 UI가 없는 범위는 HTTP/STOMP 실제 연동으로 명명한다.

매 step에서 구현 서브에이전트가 상세 전략과 대상 파일을 먼저 제시한다. 총괄이 승인 범위와 책임/함수 주석/명세를 검토한 뒤 그 step만 허용하고 focused 결과를 확인한다. 전략 승인 없이 다음 step으로 자동 전진하지 않는다. 사용자와 다시 합의해야 하는 제품 결과 변경은 총괄도 임의 승인하지 않는다.

정확한 validation_commands와 허용 경로는 Linear에 둔다. focused adminnotification domain/application/HTTP/persistence 테스트, 기존 notification 회귀, 별도 migrationTest 후 전체 clean build + JaCoCo를 공식 gradle-safe로 수행한다. 결과는 코드 검토와 별개로 기록하고 기존 테스트 기대값을 삭제해 통과시키지 않는다. 여러 단계에서 공통 Gradle lock을 우회하거나 타 작업 JVM/컨테이너를 종료하지 않는다.

inspect의 격리 연동은 synthetic 관리자/사용자·PostgreSQL·기존 STOMP/HTTP로 수행한다:
- 세 대상 방식의 실제 수신자와 다른 계정의 부재.
- 201명 이상 대상의 200명 묶음 경계, 재시작·중복 요청·부분 실패 재처리.
- 직접 작성과 템플릿 수정 후에도 이전 내용·원본 템플릿·읽음 유지.
- 실제 NOTIFY commit 이후 해당 사용자 신호와 REST 미읽음/내용/읽음.
- 실제 대량 계정/소속 fixture의 EXPLAIN (ANALYZE, BUFFERS), 명단 확정과 거의 완료된 작업의 반복 조회 비용. 운영 SLA로 확대 해석하지 않는다.
- 공개적으로 실제 사용자/운영 계정에게 테스트 안내를 발송하지 않는다.

## 운영·보안·롤백·인계

개인 명단·본문·검색어·이메일·token은 로그에 출력하지 않는다. 관리자는 필요한 대상 선택 필드만 조회하고 사용자 응답에는 자신에게 생성된 알림만 보인다. 모든 새로운 관리자 API에 무인증/일반 JWT 거절을 독립 검증한다.

개별 관리자 identity 한계: 현재 Backend는 internal-api principal을 알 뿐 실제 운영자 개인을 항상 구분하지 못한다. 감사 기록은 확인한 값만 저장하고 미래 resolver의 operatorId를 수용하는 경계를 유지한다. 개인별 관리자 인증·실명 발송 이력을 보장한다고 보고하지 않는다.

새 enum 알림을 쓴 뒤 예전 reader로 즉시 binary rollback하지 않는다. 사고 시 새 발송 접수 경로를 운영 접근 제어로 막고 worker를 OFF한 뒤 호환 reader/DB/이력을 보존해 수정 배포한다. 이전 버전으로 돌리기 위해 발송·사용자 이력을 삭제하지 않는다. 실제 신규 발송이 없는 상태의 초기 rollback은 새 실행을 비활성화하면 기존 기능과 독립적이다.

후속 MAT-182는 승인된 DTO/오류/202 접수 의미/인원 시점 차이/부분 실패·재처리 계약을 따라 UI를 만든다. MAT-177은 ADMIN_DIRECT_NOTIFICATION과 title/body/actionPath를 기존 사건 알림과 함께 표시하고 자원별 권한을 유지한다.

장기 문서 영향 후보는 직접 작성/템플릿 불러오기와 재처리 시 원래 대상·내용 보존이다. inspect final QC 통과 후 Wiki Update Check로 필요 여부를 판정한다. 작업 현황이나 검증 횟수를 mate-docs에 옮기지 않는다.

## 승인 게이트

2026-09-07 사용자가 제시된 전체 계획과 구현 진행을 승인했다. Linear를 In Progress로 맞추고 workflow approve plan을 기록한 뒤 implement에 진입한다. 총괄은 전체 전략 및 매 step 상세 전략을 검토하고 승인 범위 내에서 구현 에이전트에 단계별 편집 권한을 부여한다. 제품 결과/허용 범위 변경은 사용자 재승인이 필요하며 commit/push/PR은 승인 범위에 없다.

구현 착수 시 main에 추가된 MAT-209 검증 커밋을 확인했다. 제품/DB 변경 없이 검증과 해당 이슈 계획만 추가돼 있어 기준을 4908ccb로 fast-forward했다. MAT-181 계획은 보존 후 복원했고 다른 작업의 테스트는 수정하지 않는다.

## 재개 시 기준과 추가 승인 — 2026-09-08

사용자는 로컬 로그 설정의 두 줄 수정에 명시적으로 승인했다. 추가 허용 파일은 mate-api/src/main/resources/logback-spring.xml이며 local profile의 root와 org.jooq.tools.LoggerListener만 DEBUG에서 INFO로 바꾼다. kr.co.mate DEBUG 및 dev·prod 설정은 유지한다. 검색어·본문 등의 정상 요청/조회 로그 노출 경로를 줄이기 위한 변경이며 실제 비노출 검증은 별도 테스트가 소유한다. Linear 반영 전까지 이 절은 현재 대화의 명시적 추가 승인을 기록하며, 다른 전역 설정이나 기능 범위를 확장하지 않는다.

재개 시 최신 main cdb16f0의 MAT-210/211/212 검증 변경을 확인했다. 제품·DB·하네스 변경 없이 회사 합치기/초대 경계 테스트와 각 계획서만 바뀌었으므로 작업 파일과 MAT-181 계획을 보존한 채 fast-forward했다. 기존 G1/G2/G3 및 교정 근거는 과거 기준의 결과로 보존하고 최종 검증은 새 기준에서 수행한다. commit/push/PR 승인은 여전히 포함하지 않는다.

## 예외 로그 책임 교정 추가 승인 — 2026-09-08

사용자는 새 관리자 알림 오류 처리 AOP가 불필요하다는 검토 결과와 공통 예외 로그 보완안을 확인한 뒤 진행을 명시적으로 승인했다. 기존 GlobalExceptionHandler의 HTTP 상태·오류 코드·메시지·헤더 분류는 그대로 유지한다. 새 AdminNotificationHttpFailureBoundary만 제거하며 @Transactional, ShedLock 등 다른 프록시와 거래 경계는 제거하지 않는다.

추가 허용 경로는 아래로 한정한다. 이 절은 현재 대화의 명시적 로컬 변경 승인을 기록하며 Linear가 이미 갱신됐다는 뜻이 아니다.

- mate-api/src/main/java/kr/co/mate/mate_api/global/logging/AppLog.kt: businessException/unhandledException의 로그 수준·안전한 예외 요약·해당 KDoc만 수정. 다른 기존 helper는 유지한다.
- mate-api/src/main/java/kr/co/mate/mate_api/global/logging/ExceptionLogSummary.kt: 원문 없이 예외 종류와 제한된 발생 위치를 만드는 internal 전용 타입.
- mate-api/src/test/java/kr/co/mate/mate_api/global/logging/AppLogTest.kt: 공통 예외 로그의 독립 검증.
- mate-api/src/test/java/kr/co/mate/mate_api/global/exception/GlobalExceptionHandlerTest.kt: 기존 응답 계약과 보안 회귀 검증.
- 기존 허용된 관리자 알림 HTTP 테스트 경로 안에서 AOP 존재 자체를 검사하던 assertion을 교정하고 실제 확정/오류/민감 원문 비노출/재요청 보존 기대값을 유지한다.

교정 step은 mat181-aop-removal-safe-logging 하나다. AppLog는 알려진 4xx를 WARN, 5xx와 미처리 예외를 ERROR로 기록한다. 원본 Throwable 또는 message/cause 원문을 logger에 넘기지 않는다. businessException의 message는 현재 호출자가 공급하는 신뢰한 ErrorCode 고정 메시지만 허용한다. 기존 MDC traceId는 유지한다. 요약 타입은 예외 종류·클래스/메서드/줄번호를 선별하며 파일 경로·임의 메시지·module/classloader 정보는 제외한다. cause 개수/stack 개수/문자열 길이에 상한을 두고 원인 고리를 감지하며 suppressed를 재귀 탐색하지 않는다. 긴 상세 메시지가 없어지는 디버깅 비용을 감수하되 제한된 실제 발생 위치는 남긴다.

구현 에이전트가 이 범위만 수정하고 공식 gradle-safe compileKotlin/ktlintMainSourceSetCheck와 책임·함수 주석 자체감사를 수행한다. 독립 test/review는 실제 코드와 승인 계약에서 다시 판단하며 기존 실패 검사를 삭제하거나 기대값을 완화하지 않는다. 총괄은 최종 inspect를 맡는다. 회사 합치기의 시각 순서 제약 실패는 별도 진단 대상으로 유지하며 해당 코드·테스트·공통 Clock 수정은 이 승인에 포함되지 않는다. 이전 전체 검사 실패 증거를 보존하고 중복된 네 번째 전체 검사를 자동 실행하지 않는다. commit/push/PR 및 외부 Linear 쓰기 승인도 포함하지 않는다.

## 회사 합치기 테스트 시각 기준 추가 승인 — 2026-09-09

사용자는 전체 검증을 막는 회사 합치기 테스트의 시각 기준 수정 범위를 확인하고 “좋아 진행해줘”라고 승인했다. 추가 허용 파일은 `mate-api/src/test/java/kr/co/mate/mate_api/application/service/companymerge/CompanyMergeRepresentativeEligibilityIntegrationTest.kt` 하나다. 이 절은 대화에서 승인된 로컬 범위를 기록하며 Linear 계약이 이미 갱신됐다는 뜻이 아니다.

`nextCase`가 다음 합치기 사건을 준비할 때 DB의 `CURRENT_TIMESTAMP`와 애플리케이션의 주입된 `Clock`을 섞지 않도록 한다. 해당 준비 과정에서 같은 Clock의 기준 시각을 한 번 얻어 가입·생성·수정·검토 요청 시각과 30일 기한에 전달한다. PostgreSQL의 마이크로초 저장 정밀도에서 미래로 반올림되지 않도록 정밀도를 맞추는 것은 허용하지만 임의로 과거로 돌리는 보정값·대기·재시도는 넣지 않는다. 기존 실제 서비스·HTTP·권한·상태·원자성 assertion과 모든 테스트 사례를 유지한다.

제품 코드, 업무 규칙, DB 제약·migration, 공통 Clock과 공유 fixture는 수정하지 않는다. 테스트 코드 교정은 서브에이전트가 test workflow와 좁은 matrix 승인으로 수행하며 총괄이 전략과 diff를 검토한다. 별도 독립 test 및 GPT-6 Astra xhigh review 후 총괄 inspect를 재개한다.

과거 전체 QC 세 번과 D1 실패 원본은 그대로 보존한다. 이번 명시적 추가 승인에 따른 새 교정에서 먼저 실패했던 두 매개변수 사례와 테스트 lint를 확인하고 독립 검증 후 전체 QC를 한 번 실행한다. 실패한 검사를 수정 없이 반복해 통과시키지 않으며 다른 범위의 결함이 나오면 추가 수정을 중단하고 보고한다. 이 승인은 commit/push/PR 생성·병합 또는 외부 Linear 쓰기를 포함하지 않는다.

## 최신 main 통합과 알림 종류 보존 승인 — 2026-09-09

사용자는 최종 확인에서 발견한 MAT-213과의 migration 번호·알림 종류 충돌 설명을 확인하고, 최신 main 반영 → 번호·알림 종류 충돌 해소 → 재검증을 “오케이”로 승인했다. 부모가 현재 변경88경로를 별도 백업하고 겹치는 enum 하나만 복구 가능한 stash에 보관한 뒤, main `bdb30f9938eab811ee894bed30fdf45ad303996a`로 fast-forward했다. 나머지87개 변경 파일은 해시가 동일하며 index는 비어 있다. enum의 관리자 알림 추가는 아래 구현 단계에서 main 종류와 함께 복원한다.

이번 교정은 업무 흐름·HTTP·권한·개인정보·로그 계약을 바꾸지 않는다. 같은 MAT-181 slice의 병합 호환성 보완이며 새 issue나 사용자 task를 만들지 않는다. 원래 Linear의 V109 허용 경로를 대신해 미병합 `mate-api/src/main/resources/db/migration/V110__admin_direct_notifications.sql`을 허용한다. main의 `V109__company_membership_change_requests.sql` 및 적용된 과거 migration은 수정하지 않는다. 이 절은 대화 승인 기록이며 Linear가 이미 갱신됐다는 뜻은 아니다.

구현 step `mat181-main-compatibility`는 관리자 migration만 다음 버전으로 옮기고, 기존 main의 `COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED`와 `ADMIN_DIRECT_NOTIFICATION`를 enum/새 DB CHECK에 함께 보존한다. 원래 관리자 테이블·제약·index·업무 처리 코드는 그대로 둔다. 구현은 GPT-6 Astra medium 서브에이전트가 맡고, 부모가 상세 전략과 diff를 검토한다. focused 검증은 공식 `gradle-safe compileKotlin ktlintMainSourceSetCheck -Pkotlin.daemon.jvmargs=-Xmx4g`다.

새 독립 test 에이전트는 기존 관리자 migration 테스트의 V108 이력 보존 검사를 유지하며, MAT-213 V109에서 새 종류의 알림·읽음 이력을 준비한 뒤 V110 상향 적용·재실행 후 보존과 신규 저장을 확인한다. 빈 DB의 최종 버전과 명시 target을 맞추고, 새 종류가 있는 enum과 DB 제약의 정합성 및 관련 알림/회사 변경 회귀를 검증한다. 테스트 변경은 원래 허용된 adminnotification 테스트 경계에 한정한다. 타 기능 코드·테스트 기대값·공용 테스트 인프라를 임의로 바꾸지 않는다.

기존 cdb16f0 기준4511건 전체 QC와 실제 HTTP/PostgreSQL/STOMP 검증 원본은 보존한다. 이 결과를 통합한 새 소스의 PASS로 재사용하지 않는다. 독립 테스트(GPT-6 Astra medium)와 새 리뷰(GPT-6 Astra xhigh) 이후 부모가 최종 소스로 공식 전체 QC를 한 번 수행한다. 모든 Gradle은 공유 잠금을 준수하고 장기 서버는 공식 launcher를 사용한다. 이전 합성 DB 덤프는 과거 관리자V109 재현 전용이며, 새 main 통합 검증에는 새 격리 DB를 사용한다. Flyway 이력 repair·검증 비활성화로 통과시키지 않는다. commit/push/PR·병합·외부 Linear 쓰기는 별도 승인이다.
