# MAT-178 오전 8시 30분 맞춤 공고 이메일 배치

status: approved
readiness: ready
active_track: MAT-178-matched-bid-email-batch
linear_issue: MAT-178
parent_issue: MAT-166
repository: mate-backend
baseline: origin/main@cafc10d

## 범위와 승인

범위의 원천은 Linear MAT-178의 승인된 실행 계약이다. 아래 네 가지 사용자 결과 정책은 합의했으며, 사용자는 2026-09-06 '구현도 지금처럼 진행해줘. test랑 리뷰까지'라고 요청했다. 총괄은 합의 범위의 기술 설계와 파일 경계를 아래와 같이 구체화하고 구현·독립 test/review 진행 승인을 기록한다. 새로운 사용자 기능이나 다른 repository 제품 수정, commit/push/PR 승인으로 확대하지 않는다.

설계는 총괄이 이 task에서 직접 수행했다. 구현 서브에이전트는 승인된 전체 전략과 현재 coding step만 편집하며, 매 단계 실제 diff·focused validation·함수 주석을 총괄이 검토한 뒤 다음 step을 승인한다. 독립 test/review는 새 에이전트가 맡는다. 승인 기록 시점에는 Backend production 편집을 시작하지 않았다.

## 이미 합의한 사용자 결과

- 매일 KST 08:30 한 번, 전날 08:30 이상부터 당일 08:30 미만에 우리 서비스에서 사용자에게 처음 공개된 공고를 대상으로 한다. 2026-09-06 사용자 승인으로 기존 나라장터 `notice_published_at` 기준을 대체한다. 원문 게시 시각이나 공고 본문 최초 저장 시각을 최초 사용자 공개 시각으로 간주하지 않는다.
- 맞춤 이메일 기본값은 OFF. 사용자는 ON/OFF만 선택하며 발송 시각은 변경하지 않는다.
- 기존 공고번호의 단순 정정은 새 추천이 아니다. 별도 새 공고번호의 재공고는 최초 사용자 공개 시각·필터 조건을 만족하면 포함한다. 정정·재수집만으로 최초 공개 시각을 갱신하지 않는다.
- 공개 전 공고는 제외하며 사용자 목록·상세 조회와 동일한 공개 기준을 재사용한다. 추천 전용 공개 상태를 따로 만들지 않는다. 개인 저장 필터 우선, 저장값이 없으면 회사 기본값, 회사도 없으면 빈 기본값이라는 기존 의미를 재사용한다.
- 계정별 추천은 해당 회차 목록을 조회한 시점의 조건과 결과로 확정한다. 이후 개인 필터 변경은 이미 준비한 목록에 적용하지 않고 다음 회차부터 반영하며, 발송 대기·안전한 재시도 중에도 추천 조건을 다시 계산하지 않는다. 추천부터 SMTP 발송까지 사용자 필터 변경을 잠그지 않는다.
- 분류별 독립 후보를 판단하되 같은 공고는 이메일 카드 하나에 추천 분류들을 모은다. 분류 상세 링크에는 공고와 선택 분류를 유지한다.
- 추천이 없으면 빈 메일을 보내지 않는다. 각 계정은 자신의 조건과 현재 선택된 가입/인증 대체 이메일만 사용한다.
- 내부 사건 알림·WebSocket·사용자 프론트·관리자 UI·개별 공고 이메일은 이 작업에 포함하지 않는다.
- 우리 서버의 같은 일자·계정·공고 재처리 중복 방지와 외부 메일 전달의 불확실성은 구분한다. 현재 문서/issue의 '중복 발송하지 않음'이 SMTP 수신함까지의 exactly-once 보장이라는 뜻이라고 단정하지 않는다.

## 확인한 기존 코드와 재사용 경계

- notificationemail/NotificationEmailSettingService와 NotificationEmailSettingPort: 가입 당시 이메일 및 인증된 대체 이메일 선택. 계정 잠금을 사용하는 수신처 변경과 충돌하지 않게 한다.
- bid/personalfilter/PersonalBidNoticeFilterService 및 CompanyBidNoticeFilterProjector: 개인 저장 snapshot·회사 기본값·빈 기본값, 명시적 필터 비움 의미.
- bid/publiclist/PublicBidNoticeListRowQuerySpecFactory: 사용자 공개, 진행 상태, 참가 지역·업종·계약방법·일정·분류별 기초금액·공동수급의 실제 목록 조건.
- bid/classification/BidNoticeClassificationRows: 공고 전체와 분류 행의 identity. 분류 0개를 임의로 열 개처럼 만들거나 분류별 추천을 공고 단위의 금액 검사로 바꾸지 않는다.
- bid/BidNoticeUserPublicationConditionFactory와 BidNoticeUserPublicationStore: 공개 기록의 존재가 기존 사용자 조회의 공개 조건이다. 기존 `bid_notice_user_publications.published_at`은 필수 수집의 `first_attempted_at` 중 최댓값을 저장한다. 지연 반영 시 실제 사용자 공개 전환보다 과거일 수 있으므로 이 값을 검산 없이 새로운 시간 기준으로 사용하지 않는다.
- adapter/out/mail/notificationemail/NotificationEmailVerificationJavaMailAdapter 및 application-mail.yml: 기존 JavaMailSender SMTP 경계와 timeout/운영 secret 참조를 재사용한다. OTP 인증 adapter에 맞춤 추천 책임을 추가하지 않는다.
- 기존 PostgreSQL ShedLock provider는 예약 작업의 중복 실행 감소용이며, DB 발송 작업의 claim/unique 보장을 대체하지 않는다.

기존 공개 목록을 사용자마다 HTTP 재호출하거나 화면 DTO 전체를 생성해 이메일 후보를 얻지 않는다. 이메일 전용 output port/adapter가 기존 필터 조건·분류 구성요소를 재사용하고 정확한 최초 사용자 공개 시각 반개구간 및 필요한 projection만 더하는 방향이다. 현재 공개 목록의 LocalDate 입력으로 08:30 경계를 표현하지 않는다. 사용자가 별도로 저장한 입찰 시작·참가등록 마감·입찰 마감일 필터와 이메일 회차를 나누는 최초 공개 시각은 서로 다른 조건으로 유지한다.

## 확정한 API 경계

GET/PATCH `/api/v1/me/matched-bid-notice-email-settings`.

PATCH는 엄격한 boolean enabled만 받는다. 로그인 principal에서 accountId를 얻고 active/nondeleted 계정을 확인한다. 새로운 저장행이 없는 계정은 false로 조회하며 다른 사람의 accountId나 수신 이메일을 이 API로 지정하지 못한다. 같은 값의 재저장은 관찰 가능한 설정 변경을 만들지 않는다. 응답은 CommonResponse와 no-store이며 고정 발송시각을 바꾸는 입력은 제공하지 않는다. 수신 이메일 전환은 기존 notification-email-settings API가 계속 소유한다.

GET과 PATCH 성공은 HTTP200, `data: { enabled: boolean }`이다. PATCH 누락/null/문자열/숫자는 기존 C001 입력 오류, 인증 실패는 기존401, 없는/비활성 계정은 기존 AccountErrorCode를 재사용한다. request DTO의 strict JSON boolean binding은 input adapter가 소유하고 application command는 유효한 Boolean과 principal accountId만 받는다. 설정 조회·변경은 각각 `get(accountId): MatchedBidEmailSettingResult`, `change(command): MatchedBidEmailSettingResult` use case 계약으로 분리한다. 새 웹 공개 오류 코드는 필요한 업무 거절이 실제 생길 때만 추가한다.

## 확정한 책임과 처리 흐름

1. injected Clock으로 이번 발송 일자와 고정 KST 구간을 계산한다.
2. ON이며 활성인 계정을 제한된 크기로 읽고 수신 자격, 선택 수신처와 개인 필터를 준비한다.
3. 기존 사용자 공개 조건·최초 사용자 공개 시각·개인 필터·정정/재공고 의미를 적용해 추천 분류를 조회한다.
4. 계정별 발송 작업에 추천 공고·분류·표시 내용을 저장한다. 같은 작업을 다시 처리할 때 대상과 본문이 몰래 바뀌지 않게 한다.
5. 하나의 worker가 작업을 확보한 뒤 짧은 DB transaction을 끝내고 외부 메일을 발송한다.
6. 성공·안전하게 재시도 가능한 실패·최종 실패·결과 불명확을 구분해 저장하고, 한 계정의 장애가 다른 계정을 막지 않게 한다.

도메인은 시간 구간·전달 상태·동일 작업 의미, input port는 설정/배치 결과, application은 짧은 저장 경계와 외부 발송 순서, persistence adapter는 jOOQ claim/unique/index, mail adapter는 SMTP 결과 분류와 HTML/plaintext 렌더링 전송을 소유한다. rendering의 외부 제목·분류명은 HTML escape하고 링크는 설정된 서비스 origin 및 인코딩된 내부 ID/분류로 만든다. 공고 원문의 URL을 그대로 클릭 링크로 사용하지 않는다.

## 결정 상태

### 1. 발송 결과를 알 수 없을 때 — 승인됨

메일 서버가 본문을 받았지만 응답이 유실되거나, SMTP 성공 뒤 우리 DB 완료 저장 전에 process가 종료될 수 있다. DB unique나 ShedLock만으로 외부 수신함의 exactly-once 전달을 만들 수 없다.

사용자는 2026-09-06 중복 방지를 우선하는 다음 정책을 승인했다. '발송 여부 불명확'을 별도 상태로 보존하고 자동 재발송하지 않는다. 확실히 접수되지 않았다는 근거가 있는 일시 실패만 제한적으로 재시도한다. 접수 성공이 확인된 작업도 재발송하지 않는다. 불명확한 건이 실제 미발송이면 그날 이메일을 놓칠 수 있다는 단점을 수용했다.

따라서 외부 발송을 시작한 작업의 응답 유실·process 종료·오래된 처리 상태만 보고 무조건 재발송 대기로 돌리지 않는다. 성공 뒤 DB 완료 기록만 실패하면 외부 발송을 반복하지 않고 완료 기록의 재확인을 분리한다. 구체 상태 이름과 저장/claim 기술은 이 정책을 보장하도록 상세 설계한다. 이 결정 하나의 승인은 전체 MAT-178 계획 또는 제품 구현 승인이 아니다.

근거: https://docs.aws.amazon.com/ses/latest/dg/troubleshoot-error-messages.html 및 RFC 5321 section 4.5.3.2.6. 기존 SMTP 경계에 공급자 idempotency 계약이 있는 것으로 가정하지 않는다.

### 2. 오전 배치를 놓쳤을 때의 발송 일자 — 승인됨

오늘 구간의 재시도와 서버가 여러 날 꺼져 있었던 경우의 오래된 일자 복구를 구분한다. 복구일에 맞춰 기존 최초 사용자 공개 시각을 다시 쓰거나 과거 공고를 신규로 만드는 방식은 제외한다.

사용자는 2026-09-06 다음 정기 발송 시각 전까지 최신 한 회차의 아직 미발송인 작업만 복구하는 정책을 승인했다. 다음 정기 발송 시각이 되면 더 오래된 회차의 외부 발송을 새로 시작하지 않는다. 예를 들어 08:30 장애 뒤 09:00에 복구돼도 추천 구간은 여전히 전날 08:30 이상부터 당일 08:30 미만이다. 여러 날 중단됐으면 가장 최근 08:30 회차만 처리하고 과거 회차를 몰아 보내지 않는다. 오래된 회차의 추천을 놓칠 수 있다는 단점을 수용했다. 발송 결과 불명확 건의 자동 재발송 금지는 이 복구와 별개로 유지하며, 이미 시작한 외부 발송을 정기 시각에 소급 취소하는 보장은 하지 않는다.

회차의 최초 사용자 공개 시각 구간과 현재 조회 가능한 공개 상태를 모두 확인한다. 복구 시에도 08:30 구간을 늘리지 않는다. 예를 들어 오늘 08:35에 처음 공개된 공고는 오늘 회차를 09:00에 준비하더라도 내일 회차 대상이다.

### 3. 신규 추천은 우리 서비스의 최초 사용자 공개 기준 — 승인됨

2026-09-06 사용자는 공개 여부뿐 아니라 하루치 신규 추천의 시간 기준도 우리 서비스에서 사용자에게 처음 공개된 시각으로 변경하는 것을 명시적으로 승인했다. 사용자에게 아직 보이지 않는 공고를 이메일에 넣어 클릭 후 조회가 안 되는 상황을 막고, 지연 수집·공개된 공고도 해당 최초 공개 구간에서 추천할 수 있어야 한다.

예를 들어 나라장터 08:20 게시, 우리 서비스 08:35 최초 공개라면 내일 08:30 이메일의 후보가 된다. 개인 필터 등 다른 조건도 만족해야 하며, 오늘 이메일에 미리 넣거나 지연 수집이라는 이유만으로 양쪽 회차에서 빠뜨리지 않는다. 기존의 '원문 게시 구간을 유지하며 늦게 공개된 공고는 제외' 제안은 폐기한다. 다일 장애 시 지난 회차를 몰아 보내지 않는 결정 2는 그대로 유지한다.

공개 조건 자체는 바꾸지 않는다. 업무 유형별 필수 하위 수집을 한 번씩 실제 시도했다는 기존 증거로 공개하며, 성공만 요구하거나 이메일 전용 공개 판정을 추가하지 않는다. 재수집·정정으로 이미 공개된 공고의 최초 공개 시각이 바뀌어 다시 신규 추천되면 안 된다.

기술 검산 결과: 기존 `published_at`은 수집 시도 근거 시각으로 보존하고 같은 공개 기록에 `first_available_at`을 추가한다. 이 값은 공개 기록을 처음 작성하는 업무 시각이며 저장 작업이 commit된 뒤 사용자 조회와 이메일 후보에 보인다. 과거 수집 증거 시각으로 소급하지 않는다. 정확한 PostgreSQL commit wall-clock을 복원하는 필드라고 주장하지 않는다. 08:30 경계에서 아직 끝나지 않은 공개 저장을 후보 복사가 앞지르지 않도록 아래 짧은 저장 순서 보호를 사용한다. 기존 공개 행을 배포 시각으로 일괄 갱신하지 않는다.

### 4. 조회 당시 조건으로 추천을 보내기 — 승인됨

기존 `NotificationEmailSettingService.change`와 대체 이메일 인증 완료는 모두 Account 행을 먼저 잠근 뒤 수신 설정을 변경한다. 새로운 이메일 ON/OFF 변경 및 발송 시작 전 자격 확인도 이 계정별 순서를 재사용한다. SMTP 동안 계정·회사·공고 잠금을 유지하는 긴 transaction을 만들지 않는다.

2026-09-06 사용자는 'DB에서 그 시점의 조건으로 추천 목록을 조회하고, 그 결과로 이메일을 만들어 보낸다'는 흐름을 승인했다. 추천 조회 뒤 개인 필터를 바꿔도 이미 조회한 결과는 자동으로 바뀌지 않으며, 다음 회차에서 새 조건을 읽는다. 발송 대기·안전한 재시도 중에도 개인 조건을 다시 계산하지 않는다. 이를 별도 실시간 동기화 기능으로 만들거나 추천 조회부터 발송 완료까지 사용자 필터 변경을 잠그지 않는다. 정상 경로의 소요 시간을 실제로 측정한 것처럼 주장하지 않는다.

목록 조회에 적용한 개인 필터 또는 회사/빈 기본 필터와 조회 결과를 해당 회차 작업에 보존한다. 추천을 조회한 시점, 개인이 지정한 입찰 일정 필터, 회차를 나누는 최초 사용자 공개 시각은 서로 다른 의미로 구분한다.

발송을 새로 시작하기 직전의 짧은 DB 확인에서 OFF·비활성·삭제 계정이면 보내지 않고, 수신 주소는 그때 선택된 가입 이메일 또는 인증 완료된 대체 이메일로 정한다. 과거 주소로 먼저 보내고 새 주소로 추가 발송하지 않는다. 발송할 항목의 공개·삭제 상태도 재확인하여 사용자에게 더 이상 보이지 않는 항목은 제외하고, 남은 항목이 없으면 빈 메일을 보내지 않는다. 이 안전 확인은 개인 필터 전체를 새 조건으로 재계산하는 것과 다르다.

동시 변경의 보장 경계는 계정별 발송 시작 확정이다. 그 전에 완료된 OFF/수신처 변경은 반영하지만, 이미 시작한 외부 발송까지 소급 취소할 수 있다고 보장하지 않는다. 결과 불명확한 기존 시도를 주소 변경을 이유로 재발송하지 않으며, 확실히 미접수인 재시도를 새로 시작할 때도 최신 자격을 다시 확인한다. 결정 4 합의 뒤 사용자가 구현·테스트·리뷰 진행을 요청하여 현재 계획 승인을 별도로 기록했다.

이미 합의한 결과나 짧은 처리 사이의 단순 변경 상황을 다시 질문하지 않는다. 남은 저장·조회·발송 경계와 batch 크기·lease 기간 같은 기술 값은 총괄이 확정된 정책과 코드·검증 근거로 설계한다. 사용자 결과를 바꾸는 새로운 선택이 실제로 필요한 경우에만 별도로 확인한다.

## 저장·동시성 상세 설계

### 최초 공개 시각과 회차 공고 고정

`bid_notice_user_publications` 존재 여부라는 기존 공개 조건은 바꾸지 않는다. `first_available_at TIMESTAMPTZ NOT NULL` 및 `(first_available_at, bid_notice_id)` index를 추가한다. 기존 행은 보관 중인 `published_at`으로 초기화해 옛 공고가 배포 시점의 신규로 바뀌지 않게 한다. 이 초기값은 과거의 실제 commit 시각을 복원한 값이 아님을 migration에 명시한다. 구버전 writer 호환용 DB 기본값은 현재 저장 시각을 사용하며, 새 writer는 주입된 Clock의 시각을 명시한다. 이미 공개된 행은 ON CONFLICT DO NOTHING으로 두 시각 모두 보존한다.

공개 저장은 공개 테이블의 `ROW EXCLUSIVE` 잠금을 얻은 뒤 새 최초 공개 시각을 읽고 기록한다. 기존 공고·요구사항 잠금 순서는 유지한다. 일자별 최초 후보 복사는 같은 테이블에 `SHARE` 잠금을 얻은 짧은 transaction에서만 한다. 이로써 이미 공개 시각을 정한 저장의 commit을 기다린 뒤 후보를 복사하고, 복사 중 새 공개 writer는 잠금 뒤의 시각을 사용한다. 두 종류의 저장이 08:30 경계에서 엇갈려 누락되는 것을 방지하는 목적이다. 사용자 SELECT는 막지 않으며, 이 잠금 안에서는 계정 잠금·개인 필터 조회·메일 호출을 하지 않는다.

회차 공고의 FK는 공고 본문을 다시 잠그는 대신 공개 기록의 공고 ID를 참조한다. 잠금 순환을 피하도록 회차 복사에서 공고/계정 행의 FOR UPDATE를 사용하지 않는다. lock timeout·statement timeout은 transaction-local로 제한하고 실패하면 회차 복사 전체를 rollback하여 다음 실행에서 재시도한다. 긴 수집 transaction이 있으면 발송 준비가 지연될 수 있지만 미commit 공고를 메일에 먼저 넣지 않는다. 근거: [PostgreSQL table-level locks](https://www.postgresql.org/docs/current/explicit-locking.html#LOCKING-TABLES).

회차의 날짜·[시작,끝)·공고 ID 집합은 한 번만 저장한다. 후보 복사 이후의 08:35 최초 공개는 다음 회차에 속한다. 그 뒤에는 계정마다 수년치 공개 이력을 다시 조회하지 않고 고정된 하루치 ID 집합 안에서 기존 분류/필터 조건을 적용한다. 동시 서버는 회차 날짜 unique로 같은 집합을 공유한다.

신규 여부는 같은 공고번호의 최초 사용자 공개를 기준으로 검사하여, 예전에 공개한 번호의 새 정정 차수를 새 공고로 추천하지 않는다. 같은 구간에 원공고와 정정 차수가 함께 공개됐으면 기존 source key 비교 규칙으로 최신 공개 차수를 한 번 선택한다. 원공고가 그날 신규였다는 사실을 정정 때문에 없애지 않는다. 새 번호의 재공고는 독립된 번호의 최초 공개 구간으로 판단한다. 번호가 같은 다른 분류는 공고 카드 안의 독립 추천 항목이며 소실시키지 않는다.

### 테이블과 제약

V108 migration 하나에 아래 저장 기반을 추가한다. 구현 전략 조사에서 다른 MAT-208 worktree에 V107도 추가된 사실을 확인하여 최초 V107 제안을 V108로 정정했다. 다른 worktree의 V105~V107과 분리하며 기존 migration·다른 worktree를 편집하지 않는다. 이 branch의 이전 schema 기준은 실제 존재하는 V104이며, PR 전에는 최신 main과 실제 병합 순서에 맞춰 번호를 다시 확인한다. 빈 번호가 있다는 이유로 다른 branch의 migration을 가져오지 않는다.

| 저장 대상 | 주요 내용·불변식 |
| --- | --- |
| account_matched_bid_email_settings | account_id PK/FK, enabled, created_at, updated_at. 저장행 없음은 OFF, 같은 값은 no-op. |
| matched_bid_email_campaigns | 발송 KST 날짜 unique, window_start/end, 최초 준비 시각, account ID 상한/진행 cursor, 준비 완료 여부. 끝난 날짜를 복구일로 다시 쓰지 않는다. |
| matched_bid_email_campaign_notices | (campaign_id, bid_notice_id) PK, 공개 기록 FK. 날짜 후보 집합과 대표 공개 차수를 한 번 고정한다. |
| account_matched_bid_email_jobs | (campaign_id, account_id) unique, 상태, 준비 당시 필터 snapshot, claim token/lease, next_attempt_at, attempt_count, 완료/안전한 오류 종류. |
| account_matched_bid_email_items | (job_id, bid_notice_id) PK, 조회한 공고·분류별 표시 값 snapshot. 공고별 중복 카드와 임의 일부 저장을 허용하지 않는다. |
| matched_bid_email_attempts | (job_id, attempt_no) unique, token, 선택된 수신처 snapshot, 시작/결과/종료 시각. 민감값은 로그·toString에서 제외한다. |

enum 상태 CHECK, 양수 ID/count 및 시각·claim 필드 조합 CHECK, FK와 due 조회용 partial/index를 둔다. JSON snapshot은 object/array 형태와 schema version을 검증하고 application read model과 DB 직렬화 타입을 분리한다. 저장 완료 전에 외부 메일을 보내지 않는다.

### 계정별 준비·작업 확보·발송

회차 시작 때 관찰한 account ID 상한까지 keyset으로 제한된 계정 수를 읽는다. 상한은 공개 테이블 SHARE 잠금 밖에서 읽고 회차 생성 command로 전달하며 처음 성공한 회차의 저장값만 이후 사용한다. ON이며 ACTIVE/nondeleted인 현재 계정의 PENDING 작업 생성과 열거 cursor 전진을 같은 짧은 transaction에서 완료한다. cursor는 추천 성공 위치가 아니라 복구할 작업을 영구 생성한 위치다. 하나라도 작업 생성이 실패하면 해당 묶음과 cursor를 함께 rollback한다.

계정별 필터는 기존 PersonalBidNoticeFilterUseCase의 우선순위를 재사용하고 회사 기본값을 이메일용 규칙으로 복제하지 않는다. 영구 생성된 각 PENDING 작업의 후보 조회·항목 저장은 별도 계정별 transaction으로 완료한다. 실패하면 PENDING을 보존하고 rollback 밖에서 안전한 오류 종류와 실패 시각을 남긴다. 오류 없는 작업 우선, 실패 작업은 짧은 준비 재시도 간격 이후에만 선택하고 같은 실행에서 시도한 작업은 제외해 한 계정의 실패가 다른 계정을 막지 않게 한다. SMTP 시도 횟수나 다음 발송 시각을 준비 실패에 사용하지 않는다. 빈 후보도 준비 완료 결과로 남겨 반복 계산하지 않으며, READY 전달은 다른 PENDING 또는 열거 완료를 기다리지 않는다.

준비 상태와 외부 발송 상태를 구별한다. 상태 이름은 다음 의미로 고정한다.

- PENDING: 아직 추천 내용을 준비하지 않음. 준비 완료는 READY 또는 SKIPPED_EMPTY/INELIGIBLE.
- READY/RETRY_WAIT → CLAIMED: 한 worker가 현재 token과 짧은 lease를 얻음. 아직 SMTP를 시작하지 않았으므로 만료 시 안전한 재확보 가능.
- CLAIMED → SENDING: 계정 → 작업 순서로 잠그고 최신 자격·수신처·공개 항목을 확인한 뒤 attempt를 저장하여 외부 호출 시작 권한을 한 번 확정함. 오래된 token/만료 lease는 시작할 수 없음.
- SENDING → SENT, RETRY_WAIT, FAILED, UNKNOWN: 메일 경계의 확인 가능한 결과로만 전이. UNKNOWN과 SENT는 자동 재발송하지 않음.
- 오래된 SENDING은 UNKNOWN으로 보존하며 다른 worker에 새 SMTP 시도 권한을 주지 않음. 동일 attempt의 늦은 접수 성공/완료 기록 복구는 token 일치 시 SENT로 정리할 수 있으나 외부 전송은 반복하지 않음.
- 다음 회차가 오면 아직 시작하지 않은 옛 작업은 EXPIRED. 이미 시작한 SMTP를 소급 취소했다고 기록하지 않음.

각 CAS는 작업 ID·현재 상태·token을 모두 비교한다. 계정 설정 변경은 Account 행 잠금만 재사용하며 발송 transaction은 SMTP 전에 종료한다. 조회 당시 필터·추천 내용은 재시도 중 재계산하지 않지만 삭제/비공개가 된 항목은 전송 직전 제거할 수 있고 모두 제거되면 보내지 않는다. 실제 보낸 payload와 수신처는 attempt에 고정해 결과를 추적한다.

### 메일 경계와 실행 한도

`MatchedBidEmailMailPort.send(prepared): MatchedBidEmailSendOutcome`은 Accepted, TemporaryNotAccepted, PermanentNotAccepted, Unknown을 구별한다. 기존 JavaMailSender 및 SMTP 설정을 재사용하며 OTP adapter를 수정하지 않는다. generic timeout/연결 유실/해석 불가 MailSendException을 안전한 미접수로 추정하지 않는다. 명확한 미접수 일시 실패만 초기 포함 최대3회, 30초·2분 backoff 안에서 재시도하며 회차 만료가 우선한다. 예외 메시지나 전체 JavaMail 실패 맵을 로그로 출력하지 않는다.

HTML과 plaintext를 함께 만들고 제목·분류명은 escape한다. 링크는 검증된 서비스 origin 아래 기존 `/bids/{bidNoticeId}?bidClsfcNo={encoded}` 형식이며 arbitrary 원문 URL은 사용하지 않는다. 분류가 없는 공고는 없는 분류번호를 만들어내지 않는다. 렌더링과 전송을 별도 책임으로 둔다. 모든 추천을 포함하되 SMTP 한도를 넘는 payload는 일부 공고를 조용히 잘라 보내지 않고 안전한 크기 오류로 기록한다. 정확한 크기 한도는 실제 설정/전송 byte 검증에 맞추고 새 개인화 정책으로 둔갑시키지 않는다.

새 `MatchedBidEmailProperties`는 `mate.matched-bid-email` 아래 Duration/정수의 양수·상하 관계를 검증한다. 초기 작업 한도는 한 번에 계정25개/발송10개, 전체 실행 예산30초, DB statement10초/lock2초, claim lease1분으로 시작하고 focused evidence에 따라 범위 내에서 조정한다. 전체 예산은 이미 시작한 마지막 DB/SMTP 호출을 강제 취소한다는 뜻이 아니다. SMTP timeout은 기존 bounded 설정을 사용한다. 스케줄러는 고정 KST08:30 cron과 최신 회차 복구 tick을 같은 처리 use case에 연결하고 ShedLock은 중복 실행 감소용으로만 쓴다. 중복 정확성은 DB 상태·unique·token이 소유한다.

설정 기본값만 믿지 않고 application-api.yml의 test profile에서 새 scheduler-enabled:false를 명시한다. 실제 테스트/inspect에서 이 profile binding을 검증한다. 운영 설정에는 검증 가능한 서비스 origin만 추가하고 secret 값은 기존 runtime 환경을 사용한다.

### 코드 책임과 주요 계약

`matchedbidemail` feature 아래 plain Kotlin domain은 회차·전달 상태·retry와 카드 묶기의 업무 의미를 소유한다. input port는 설정 조회/변경과 `ProcessMatchedBidEmailsUseCase.processDue(): MatchedBidEmailRunResult`의 transport-independent 결과를 소유한다. application은 회차 준비, 계정 준비, 전송 시작 확인, 외부 호출과 결과 저장을 짧은 transaction 서비스로 나눈다. persistence는 설정/회차 후보/작업·시도/후보 SQL 및 snapshot 직렬화를 분리한다. controller/DTO는 boolean JSON 및 HTTP/cache만, scheduler는 실행 호출과 안전한 집계만 소유한다. 코딩 step에서 이름을 다듬더라도 이 책임 경계를 합치지 않는다.

기존 목록의 날짜 필터는 입찰 시작·참가등록 마감·입찰 마감일이다. 이를 원문 게시일 필터로 오인하지 않는다. 공개 시각 구간은 이메일 회차의 추가 조건이고 기존 목록 query spec의 날짜 필터를 덮어쓰지 않는다.

## 검증과 배포

설정, 발송 구간 작업, 계정별 발송 및 추천 항목을 별도로 두고 unique/FK/CHECK 및 due claim 조회에 맞는 index를 설계한다. 새로운 Flyway 번호는 실제 구현 시작 시 병렬 Backend 작업과 충돌하지 않게 재확인하며 기존 migration은 수정하지 않는다.

수년치 공고 전체가 아니라 최초 사용자 공개 시각 range 및 공개/분류 조건을 먼저 적용한다. 공개 시각과 공고 ID를 이용한 index 및 조회 계획을 검증한다. 계정·공고별 무제한 조회와 반복 상세 조회를 피한다. 후보를 LIMIT으로 잘라 '전체 추천 완료'라고 표시하지 않는다. MIME 크기·표시 상한은 이메일이 일부 추천을 숨기는 정책이 되지 않게 별도 근거를 둔다.

집중 검증 후보는 최초 사용자 공개 시각의 08:30 포함/제외, 08:20 원문 게시·08:35 최초 공개의 다음 회차 포함, 미공개 공고 제외 및 이메일 내부 링크의 실제 사용자 상세 조회, 지연 증거 반영과 회차 경계의 누락 방지, 공개 기록의 재처리 불변성, default OFF와 활성 계정, 필터 기본값·지역/업종/분류 금액 parity, 새 번호 재공고와 정정 제외, 같은 제목 카드 묶기, SMTP 성공/명확한 실패/모호한 응답/완료 저장 실패, 두 worker claim, 재실행 및 실제 HTML/plaintext 수신 내용이다.

inspect 문서 인계: `mate-docs/docs/domain/notification/overview.md`의 맞춤 이메일 신규 판정을 나라장터 게시 시각에서 최초 사용자 공개 시각으로 바꾼 이번 합의와 지연 공개 예시로 정정한다. 문서에는 합의와 이유만 남기며 구현 현황은 Linear가 소유한다.

최종 test matrix는 구현 완료 뒤 새 독립 테스트 에이전트가 만든다. 실제 사용자나 운영 수신함으로 테스트 메일을 보내지 않는다. test YAML에서 새 scheduler 자동 실행을 명시적으로 끄고 실제 프로필 검증을 포함한다.

## 승인된 실행 순서

1. `email-foundation`: 설정 API·회차/전달 도메인·V108 저장 기반. scheduler/SMTP 호출은 아직 연결하지 않는다. focused compile/test로 입력·기본 OFF·no-op·schema 기반을 확인한다.
2. `email-candidates`: 최초 공개 시각 기록/짧은 회차 후보 복사, 기존 필터 재사용·분류 카드·계정별 원자적 준비. 기존 공개 흐름 및 필터 parity focused 검증.
3. `email-delivery`: 작업 확보·token/lease·발송 직전 자격·SMTP outcome·결과 저장/제한 재시도. 준비된 내용이 바뀌지 않음과 불명확 결과를 재전송하지 않음을 focused 검증.
4. `email-scheduler-audit`: 고정08:30/복구 실행·설정/test profile·집계·운영 한도 연결, 전체 구현 self-audit. 미해결 FAIL이면 독립 test에 넘기지 않는다.

전체 구현 및 각 coding step의 전략은 총괄이 검토한다. 구현·독립 test는 각각 GPT-6 Astra medium, 독립 review는 GPT-6 Astra xhigh subagent, 마지막 inspect와 인수 설명은 총괄이 직접 수행한다. 사용자에게 보이는 별도 task를 subagent 대신 만들지 않는다.

모든 Backend Gradle 실행은 repository root의 `.agents/bin/gradle-safe`로만 수행한다. lock owner를 종료하지 않으며 MAT-179 프론트 검증과 Backend Gradle 병렬 실행을 혼동하지 않는다. PR은 MAT-178 한 개이며 다른 repo 변경은 섞지 않는다. commit/push/PR은 별도 사용자 승인 이후에만 수행한다.

롤백은 새 scheduler를 비활성화하고 기존 API/공개 테이블을 유지하는 방식이다. 새 장부를 삭제하거나 SENT/UNKNOWN을 READY로 일괄 초기화하지 않는다. 기존 published_at과 구버전 writer용 새 컬럼 기본값을 보존해 migration과 rolling writer 교체를 분리할 수 있다. DB migration·publication writer 반영을 확인한 뒤 이 기능 발송을 활성화한다.

사용자의 ELI5 생략 요청을 유지한다. 최종 인수는 코드 책임·비즈니스 규칙·실제 흐름·검증 근거와 남은 위험으로 보고한다. 실제 SMTP 수신함 및 사용자 상세 API 연결은 총괄 inspect에서 검증하며 mock만으로 실제 연동 완료라고 보고하지 않는다.

## 구현 전략과 1단계 총괄 승인

총괄은 구현 agent가 제출한 `matched-bid-email-strategy`와 `email-foundation` 상세 전략을 확인하고 승인했다. 기존 수신 이메일 adapter를 변경하지 않는 기능별 책임 분리, 엄격한 boolean/no-store 실패 응답, 없는 OFF 행을 만들지 않는 no-op, Account 잠금 순서, 현재 schema V104에서 V108로의 migration 검증, 상태·claim 필드 CHECK를 적용한다. 최초 공개 저장 경계는 step2까지 완료해야 보장되며 step1 완료만으로 보장됐다고 보고하지 않는다. 신규 의존성과 scheduler/SMTP 호출·공개 writer 변경은 step1에서 승인하지 않는다.

MAT-179 검증용 baseline JAR 빌드는 공유 lock 아래 완료되었고 서버는 lock 밖의 별도 process로 실행 중이다. 구현 agent는 부모 소유 plan을 편집하지 않고 현재 step의 제품 경로만 편집한다. 다음 step은 결과·diff·focused validation을 받은 뒤 새로 승인한다.

### 공용 migration 테스트 준비의 최소 수정 승인

사용자는 2026-09-06 공용 테스트 준비 코드의 최소 수정과 Linear MAT-178·179의 범위·진행 현황 기록을 승인했다. 실제 Linear allowed_files에 `mate-api/src/test/java/kr/co/mate/mate_api/SharedPostgresTestServers.kt`를 추가했다. 현존 migration 버전의 연속 번호를 요구하는 검사만 제거하며, Flyway 검증·실제 이관·요청 버전 존재 검사·DB 제약 검증은 유지한다. 공용 snapshot 생성은 실제 존재하는 하위 버전에서 target으로 이관하므로 중간 번호의 유무를 조건으로 삼지 않는다. 새 V104→V108 검증과 기존 migration 회귀를 실행하고 통과 전 step1을 완료 처리하지 않는다.

MAT-179의 독립 검증과 총괄 실제 UI/Backend/격리DB 검증은 완료했고 해당 임시 서비스는 종료했다. 기존 사용자 서비스는 유지했다. 이 사실은 MAT-178 전체 구현·독립 test/review 완료를 뜻하지 않는다. commit/push/PR은 별도 승인 전 수행하지 않는다.

### 1단계 확인과 2단계 총괄 승인

총괄은 step1의 실제 port/service/HTTP binding/cache/설정 SQL/시간·전달 상태와 함수별 주석을 확인했다. 집중12개, V104→V108 신규 이관7개, 기존 이관172개 통과 및 공용 fixture 최소 diff를 확인했다. 새 테스트의 과도한 공고번호 길이만 정상 데이터로 수정했고 기존 schema·기대조건은 유지했다. 현재 step self-check에 미해결 FAIL이 없고 email-foundation gate는 완료됐다. 전체 구현과 독립 test/review 완료를 뜻하지 않는다.

email-candidates 전략을 승인한다. 공개 writer의 잠금 뒤 Clock, SHARE 밖 계정 상한 조회, 회차/후보 원자 저장, 영구 PENDING 생성과 cursor, 계정별 독립 준비·공정한 실패 재시도, 기존 필터·분류 의미 재사용 및 실제 SQL 범위 검산을 구현한다. 공개 시각이 같은 회차인 원공고·정정은 구간 종료 전 공개된 차수 안에서 대표를 고르고, 복구 시각에 맞춰 구간 밖 신규 공개를 끌어오지 않는다. 기존 classification 공용 파일의 범위 추가는 실제 실행계획 근거와 최소 제안을 확인한 뒤 별도로 판단하며 아직 편집 승인하지 않는다. scheduler·메일 전송과 새 의존성은 이 단계에 포함하지 않는다.

### 2단계 분류 조회의 최소 범위 보완 승인

총괄은 실제 후보 조회 SQL의 EXPLAIN에서 후보 4개·분류 20행과 달리 내부 catalog 집계가 전체 관찰 10,000행을 읽는 것을 확인했다. `BidNoticeClassificationRowSource.kt`의 후보 ID를 받는 internal 진입점과 공유 생성 경로를 승인하며 Linear allowed_files에도 추가했다. 기존 무인자 create()의 의미·호출부는 유지하고 기존 ObservationRelation.table(ids)를 재사용한다. 공고 원천과 분류 합집합·최신 결과 집계 전에 동일 후보 ID를 적용하며 관찰 원천 파일은 수정하지 않는다. 빈 ID 집합은 전체 조회로 바꾸지 않는다. 기존 조건·정렬·기초금액·분류 수의 의미를 유지하고 같은 fixture의 결과 동일성·집계 입력 범위 및 기존 분류/공개 목록 회귀를 검증한다. 소규모 격리 실행시간을 운영 성능 보장으로 보고하지 않는다. 이 승인은 email-candidates에 한정한다.

후속 실제 실행계획에서 분류 관찰 입력은20행으로 좁혀졌으나 내부 활성 공고 확인이 전체2,000행을 읽는 것을 확인했다. 이를 근거로 `BidNoticeClassificationObservationRelation.kt`도 최소 범위에 추가한다. 이미 받은 후보 ID를 세 원천의 내부 활성 공고 확인에 전달해 동일한 ID 제한을 넣으며 무인자 전체 조회·분류 합집합·최초 시각·최신 결과와 정렬은 바꾸지 않는다. 앞 문단의 관찰 원천 파일 수정 금지는 이 최소 보완에 한해 해제하며 Linear에도 동일 범위를 기록했다. 결과 동일성과 실제 원천 읽기 범위를 재검증하고 테스트 기준을 약하게 바꿔 통과시키지 않는다. 시간 값의 DB binding 오류와 이 실행계획 회귀가 남아 있으므로 아직 2단계 완료가 아니다.

### 2단계 확인과 3단계 총괄 승인

총괄은 email-candidates의 실제 SQL·회차/계정 저장 순서·typed timeout·공유 deadline·snapshot·함수별 주석을 확인했다. 기존 조회/분류/공개/필터/architecture 포함155개와 마지막 준비 transaction guard 이후46개가 통과했다. 앞선 실패를 숨기지 않고 원천20행·내부 활성 공고4행으로 제한한 동일 fixture 검증 및 timestamp binding 수정을 확인했다. 대표 차수는 숫자로 비교하고 같은 숫자는 원문 게시시각→ID로 결정하며 숫자로 확인할 수 없는 차수는 대표로 추측하지 않는다. 원문 게시시각은 동등 차수 비교에만 쓰고 최초 공개 구간은 바꾸지 않는다. email-candidates gate가 완료됐고 현재 step 미해결 FAIL은 없다. 전체 기능·독립 test/review 완료는 아니다.

email-delivery 전략을 승인한다. 확보·시작 확인·SMTP·결과 기록 책임을 분리하고 Account→작업 잠금, 현재 token/lease/회차, 현재 수신 자격·주소·공개 항목과 저장 snapshot을 결합한 뒤 시도를 저장해 commit한다. 외부 호출은 그 이후 한 번만 수행한다. 접수 성공 뒤 기록 실패는 같은 시도의 완료 저장만 제한 재시도하며 SMTP는 반복하지 않는다. 모호한 SMTP 결과와 오래된 SENDING은 UNKNOWN으로 닫고 자동 재발송하지 않는다. 같은 token의 늦은 성공만 SENT로 정리한다.

발송 입력에는 검증된 origin·실제 인코딩 MIME byte 한도·DB/lease·공유 deadline을 사용하고 properties/scheduler 연결은 다음 단계까지 하지 않는다. MIME 한도는 초기5MiB로 정하고 실제 직렬화 크기를 전송 전에 확인한다. 모든 카드를 포함하며 초과 시 일부를 잘라 성공 처리하지 않는다. 오래된 SENDING 확인 기준은 초기2분으로 하되 미접수의 증거가 아니라 자동 재발송을 금지한 UNKNOWN 정리 기준이다. 이 기준은 진행 중 외부 호출을 취소하지 않는다. 회차가 바뀐 뒤에도 오래된 SENDING/미시작 작업의 제한된 상태 정리를 수행할 수 있어야 한다.

다음 단계의 전체 실행은 하나의 deadline을 공유하되 느린 신규 추천 준비가 기존 READY 전달 기회를 계속 빼앗지 않도록 기존 준비 완료 작업을 먼저 처리한다. 신규 준비 후 남은 예산·발송 수 안에서 추가 전달할 수 있다. 이 순서의 binding은 email-scheduler-audit 승인에서 검산한다. step3는 격리 DB의 경쟁·자격 확인·transaction 밖 전송·확인된 실패/불확실 결과·완료 기록 복구·MIME 링크/escape/byte 검증을 완료한 뒤 결과와 step4 전략을 제출한다. 새 의존성·migration·기존 OTP/수신처 코드 변경은 별도 근거 없이 수행하지 않는다.

발송 use case는 기존 transaction 안의 호출을 시작 전에 거부하는 경계(Propagation.NEVER)를 둔다. 상위 transaction을 단순 suspend하는 NOT_SUPPORTED는 그 transaction의 실제 잠금을 해제하지 않으므로 외부 메일 동안 DB 잠금을 유지하지 않는다는 보장의 근거로 사용하지 않는다. 정상 호출자는 transaction 밖에서 진입하고 내부 확보·시작·완료 저장만 REQUIRES_NEW로 각각 끝낸다. 실제 Spring proxy를 통한 기존 transaction 호출 거부와 정상 전송 시 활성 transaction 부재를 검증한다.

### 3단계 기존 메일 구현체의 컴파일 참조 승인

실제 compile 오류와 로컬 Spring Boot mail/BOM을 확인했다. 현재 runtime에는 Boot4.0.6이 관리하는 Angus Mail2.0.5가 이미 있지만 compile 경로에는 없다. SMTP 단계·응답 코드의 실제 타입을 사용하기 위해 `mate-api/build.gradle.kts`의 기존 mail starter 옆에 버전 없는 `implementation("org.eclipse.angus:angus-mail")` 한 줄과 이유 주석을 추가하는 최소 범위를 승인하고 Linear allowed_files에도 반영했다. 새 provider/artifact 도입이나 버전 override는 승인하지 않는다. 기존 runtime2.0.5 유지와 compile 가시성을 확인하고 전달/기존 수신처 회귀를 실행한다. 리플렉션이나 예외 문자열 파싱으로 이 경계를 우회하지 않는다. V108의 추가 변경은 아직 승인하지 않았으며 실제 조회 계획 근거를 별도로 확인한다.

### 3단계 확인과 4단계 총괄 승인

총괄은 전달 단계 실제 코드와 함수별 audit, 최종 집중98개 PASS(feature49·기존 수신처30·architecture19)를 확인했다. 최초 cleanup 조회가 완료 이력20,000행까지 읽던 문제는 기존 partial index 조건과 같은 의미의 상태별 OR로 보완했고, 동일 fixture에서 확보3행·정리5행을 검사했다. V108 추가 변경 없이 검증했다. 실제 SMTP 수신함·HTTP, 전체 QC와 독립 test/review는 아직 남아 있다.

`email-scheduler-audit` 전략을 승인한다. typed 실행 command와 안전한 집계 결과를 정의하고 process도 NEVER로 기존 transaction 호출을 먼저 거부한다. 한 번 정한 deadline 아래 기존 준비 완료 작업 전달 → 신규 추천 준비 → 남은 발송 수·시간 안의 추가 전달 순서로 연결한다. 발송10개·정리25개 한도는 앞 단계 결과를 차감하여 실행 전체가 공유한다. 두 번째 전달에서 남은 정리 한도가 0이면 DB 정리를 호출하지 않는 국소 계약 보완을 허용한다. 준비 실패를 안전한 집계로 기록하되 남은 시간에 이미 준비된 작업의 전달을 막지 않는다. 기록 성공 수는 SMTP 접수 성공 수와 구별한다.

기존 승인 초기값에 candidate chunk100·cleanup25·복구 fixed delay1분을 연결한다. `MatchedBidEmailProperties`는 양수/상한과 DB lock≤statement≤실행 예산 등 시간 관계를 검증하며 configuration→typed 입력 변환은 scheduler 입력 경계가 소유한다. scheduler는 명시적으로 활성화한 경우에만 생성하고, 고정 KST08:30 cron과 복구 진입점은 같은 ShedLock 이름을 사용한다. disabled 환경은 새 필수 origin 누락만으로 시작을 깨뜨리지 않되 활성화 시 origin과 기존 발신 주소는 검증한다. test profile은 application-api.yml 안에서 scheduler-enabled:false를 명시한다. 자동 운영 발송 활성화·새 provider·추가 migration·기존 worker 변경은 수행하지 않는다.

실제 Spring proxy·설정 binding·고정 시간과 공유 한도 및 기존 회귀를 집중 검증하고 전체 구현 self-audit를 완료한다. 미해결 FAIL이 없을 때만 새 독립 medium test agent에 인계한다. PR·push·commit은 별도 승인 전 수행하지 않는다.

### 독립 테스트 P1 — 미확인 기초금액 보존 보완 승인

독립 test의 실제 DB 반례에서 기초금액이 없는 공고·분류가 이메일 후보에서는0으로 반환되는 것을 확인했다. 같은 fixture의 사용자 공개 목록은 null을 보존한다. 원인은 MatchedBidEmailCandidatePersistenceAdapter의 `email_base_amount` 결과를 primitive Long 타입으로 변환하는 경계다. null과 실제0원은 서로 다른 기존 계약이며 새 정책 결정이 아니다.

총괄은 `email-null-amount-fix` 한 step 전략과 편집을 승인한다. 제품 변경은 `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/matchedbidemail/MatchedBidEmailCandidatePersistenceAdapter.kt` 한 파일에서 해당 조회만 `Long::class.javaObjectType`으로 바꾸고, 값이 없는 금액을 실제0원으로 바꾸지 않는다는 쉬운 한국어 이유 주석을 남기는 범위다. SQL·필터·그룹화·nonnull ID/count/cursor·기존 공고 목록 코드·테스트 코드·migration은 수정하지 않는다. 같은 새 persistence subtree의 다른 숫자 조회를 읽기 감사했고 추가 nullable 변환 결함은 확인하지 못했다.

focused validation은 기존 독립 테스트를 약화하지 않고 `.agents/bin/gradle-safe test --tests '*MatchedBidEmailFilterParityIntegrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`로 수행한다. 없는 금액은 null, 실제0원은0이라는 불변식을 유지한다. 독립 test 에이전트는 수정 동안 편집/실행하지 않으며, 기존 대기 wrapper의 종료를 먼저 확인했다. 수정된 find 함수와 소유 타입 전체의 책임·계약·주석 및 기존 전체 self-audit를 재검산한다. 성공한 뒤 독립 test workflow와 동일 승인 matrix를 복구하고 미완료 SnapshotFlow 및 테스트 자원 정리·migration 검증을 이어간다. 이 승인은 commit/push/PR 권한으로 확대하지 않는다.
