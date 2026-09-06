---
status: approved
readiness: ready
active_track: MAT-208-company-membership-separation
linear_issue: MAT-208
repository: mate-backend
parent_issue: MAT-198
---

# MAT-208 회사 분리와 합치기 제안·응답 기한

범위 원천은 [MAT-208](https://linear.app/mate-pjt/issue/MAT-208)의 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands다. 이 계획은 책임·데이터·API와 coding step을 설명한다.

## 승인 상태와 기준

- 사용자는 양방향 합치기 제안, 수락 시 검토 개시, 거절 후 3일 내 이의제기 시 삭제 보류·심사, 미이의 시 정리, 제안 후 7일 무응답 시 검토만 자동 개시를 명시 승인했다. 업무 정책의 이전 질문은 종료했다.
- 2026-09-06 사용자가 이 계획의 전체 전략과 1단계 구현 승인 요청에 “좋아 진행해줘”라고 답했다. 계획·전체 전략·MAT-208-step-1은 승인되었다. 이후 사용자가 2단계 상세 전략 제시에 “다 진행해줘”라고 지시하여 남은 2·3단계와 필요한 독립 test/review·inspect까지 연속 진행을 승인했다. 총괄이 각 단계의 결과를 확인하고 피드백하며 같은 범위의 단계별 재승인을 요구하지 않는다.
- 기준 branch는 codex/MAT-208-company-membership-separation, base는 main cafc10d 위에 MAT-197을 보존한 fe21fe7이다. 기존 MAT-197 PR #89와 다른 작업 경로를 바꾸지 않는다.
- 승인된 1·2·3단계 구현과 구현자 자체 감사를 완료했다. 신규 제안·기한·알림·DB 전환·가입 경계의 독립 테스트를 수행하고, 새 독립 리뷰와 총괄 inspect로 이어간다. 실제 실행 결과와 결함 처리 상태의 원본은 Linear에 남긴다.

## 사용자에게 제공할 동작

| 사건 | 검토·소속 결과 | 기한 처리 |
| --- | --- | --- |
| 외부 인증 후 합치기 제안 | 별도 인증 회사 생성, source에 제안 알림, 아직 검토 미개시 | 제안 시점부터 7일 응답 대기 |
| source가 먼저 합치기 신청 | 인증 회사 검토 개시 | 기존 신청 흐름 유지 |
| source가 제안 수락 | 검토 개시, 실제 가입은 미반영 | 응답 대기 종료 |
| source가 제안 거절 | 검토 중단, 거절 사유 기록 | 거절부터 3일 이의제기 기회 |
| 기한 내 이의제기 | 삭제 보류, 운영 심사 | 이의제기 상태를 기한 worker가 정리하지 않음 |
| 거절 후 기한 내 이의 없음 | 기존 cleanup 절차 | 원자적 정리 시작 후 재시도 가능한 purge |
| 제안 후 7일 무응답 | 검토만 자동 개시 | 실제 신청/수락과 다른 개시 사유 기록 |
| 검토자가 개별 결정 후 최종화 | 승인 구성원과 허용 데이터만 이전 | 기존 대표자 동의·최소 ADMIN 유지 검사 |

외부 인증과 자기 회사 인증을 구분한다. 기존 구성원이 자기 회사를 정상 인증할 때에는 ID와 구성원·권한을 보존한다. 새 target의 정상 가입자는 정상 권한을 갖고 source 초안은 target 권한이 아니다.

'새 인증 회사 만들기'만 선택하여 제안을 보내지 않은 case는 기존 source 신청 보호 기간을 유지한다. 제안 후 무응답 정책을 제안 없는 case까지 확대하지 않는다. target은 그 보호 기간 안에서 최초 제안을 나중에 보낼 수 있으며, 이때 응답 기한은 제안 시점부터 7일이다. 동일 제안을 재요청해 기한을 계속 연장하지 않는다.

## 도메인과 저장 책임

기존 CROSS_COMPANY case, source snapshot, 구성원별 draft, 수동 설정 allowlist, 대표자 동의, 최종화와 cleanup을 재사용한다. 같은 ID에 예외를 누적하는 방식으로 신규 외부 인증을 구현하지 않는다.

case에 다음 nullable 묶음을 추가한다.

- 제안: 제안자 account/membership, proposed_at, proposal_response_due_at.
- source 응답: ACCEPT/DECLINE, 응답자 account/membership, 응답 시각, 거절 사유.
- 검토 개시: review_opened_at, review_open_origin. SOURCE_REQUEST, SOURCE_ACCEPTED, TARGET_PROPOSAL_TIMEOUT, IN_PLACE_REGISTRATION, ADMIN_REVIEW_REQUIRED를 구분한다.
- 거절 주체: rejection_origin. source의 제안 거절과 target의 검토 거절을 운영 화면이 혼동하지 않도록 한다.

review_requested_*는 실제 source 신청만 기록한다. timeout에 사람의 ID나 동의 시각을 만들어 넣지 않는다. 운영 재검토는 운영 판정 감사 기록을 근거로 개시한다. source DECLINE 이력은 운영 재검토/최종화 후에도 과거 응답으로 해석하며 현재 status=REJECTED에 강하게 결합하지 않는다.

7일/3일 계산과 기한 경계의 원본은 순수 도메인 정책과 주입 Clock이다. DB는 null 묶음, 회사·계정·소속 참조, 응답 시각/기한의 정합성을 검사한다. 실제 권한과 현재 ACTIVE 상태는 transaction 안에서 재검증한다. 응답은 기한 미만, timeout은 기한 이상으로 상보적으로 판단한다.

기존 review_requested_at이 있는 CROSS case 및 기존 IN_PLACE의 개시 사실만 backfill한다. 신규 필드를 null로 두는 구버전 writer와 기존 request/status CHECK를 깨지 않는다. 구버전 writer가 migration 후 저장한 실제 신청도 호환 reader가 해석한다.

## API와 application 경계

기존 /api/v1/companies/{companyId}/merge-cases/{caseId} 자원과 request/rejection/appeal/개별 결정/finalization endpoint를 유지한다. 새 endpoint는 CommonResponse<CompanyMergeCaseResponse>와 HTTP 200으로 기존 mutation 응답 방식에 맞춘다.

| API | 입력 | application 책임 |
| --- | --- | --- |
| POST .../proposals | expectedRevision > 0, message 최대 1000자(선택) | ProposeCompanyMergeUseCase.propose(command): target의 최초 제안 |
| POST .../proposal-responses | expectedRevision > 0, decision ACCEPT/DECLINE, DECLINE이면 공백 아닌 reason 최대 500자 | RespondToCompanyMergeProposalUseCase.respond(command): source 수락/거절 |
| 기존 GET/current | 형태 유지, additive proposal/response/reviewOpening 및 canPropose/canRespondToProposal | 사람의 신청·수락과 자동 개시를 명시적으로 반환 |
| 기존 등록 확정 | REUSE_EXISTING enum 유지 | 외부이면 새 회사·CROSS case·최초 제안, 기존 구성원이면 자기 회사 인증 |

외부 등록 결과는 CREATED와 새로운 companyId/membershipId다. 자기 회사 인증은 CONVERTED와 기존 ID다. 등록 충돌 응답의 REUSE 의미를 클라이언트가 구분할 명시적 reuseMode(VERIFY_CURRENT_COMPANY/PROPOSE_MERGE)를 additive로 제공한다. enum 값만으로 회사 ID 재사용을 추측하지 않게 한다.

target 제안자는 실제 target ACTIVE 구성원이며 COMPANY_MERGE_REVIEW leaf를 가져야 한다. source 응답자는 실제 source ACTIVE 구성원이며 COMPANY_MERGE_REQUEST leaf를 가져야 한다. 일반 권한 변경 actor loader로 source 합치기 절차를 잠그지 않는다.

기존 오류 CASE_NOT_FOUND(404), REVIEW_FORBIDDEN(403), REVISION_CONFLICT/STATE_CONFLICT(409)와 입력 검증(400)을 재사용한다. 미래·과거 revision으로 경계를 우회하지 않으며, 이미 처리된 새 proposal 요청의 stale 재전송은 409로 끝나도 추가 저장/알림/기한 연장을 하지 않는다. 등록 전체 재시도는 기존 idempotency 결과를 유지한다.

Controller는 DTO 변환만 하고 service는 인증·orchestration, 순수 domain은 기한/상태 판단, persistence writer는 회사→case lock 아래 저장·알림 transaction을 맡는다. 기존 거대 writer에 독립적인 제안 수명주기를 모두 섞지 않는다.

## 알림·기한 worker·운영 판정

- 제안과 내부 알림을 함께 commit한다. 수신자는 snapshot 전체가 아니라 실제 활성 source 구성원 중 COMPANY_MERGE_REQUEST 보유자다.
- 기존 AccountNotificationPort의 dedup/actionPath와 commit 후 realtime 신호를 재사용한다. 새 notification type은 enum과 DB CHECK를 함께 확장한다.
- 제안 알림은 응답 기한과 7일 무응답 시 검토만 자동 개시됨을 알려준다. 수락/자동 개시 시 target 검토자에게 검토 가능 상태를 알리되 사람의 신청으로 표현하지 않는다.
- 기존 expiry worker가 후보 선정 뒤 회사→case를 잠그고 현재 상태를 다시 확인한다. 미응답 제안이면 검토 개시, 제안 없는 미신청이면 기존 cleanup, 거절 후 미이의이면 기존 cleanup으로 분기한다.
- timeout은 membership/permission/member decision/manual setting/finalized 값을 바꾸지 않는다.
- reviewRequestedAt 대신 명시적 개시 사실을 review/query/finalize policy와 service/adapter에서 사용한다. API는 과거 실제 신청과 개시를 분리한다.
- Admin 분쟁 목록의 검토 지연 필터와 overview/detail/decision도 개시 사실을 읽는다. source 거절→이의제기→운영 재검토 요구에서는 ADMIN_REVIEW_REQUIRED로 검토를 열어 다시 미신청 cleanup으로 떨어지지 않게 한다.
- 운영 재검토 후 새 거절은 새 이의제기 기회를 갖는다. 기존 contact를 보존하며 사건 전체의 APPEAL 1회 유일성은 현재 거절에 대한 중복 방지와 구분한다. 회사→case lock, REJECTED→APPEAL_SUBMITTED CAS와 actor/idempotency key 검사를 유지해 같은 거절에 이의제기가 중복 접수되지 않게 한다. 과거 이의제기 재시도는 새 거절에 대한 새 접수로 해석하지 않는다.

## 가입 검색·소속 보안

같은 사업자번호의 활성 인증 회사가 있으면 source 미인증 회사를 일반 가입 검색에서 제외한다. content/count에 같은 조건을 적용한다. 직접 source 회사 ID로 신청하는 경로와 승인 직전의 상태를 같이 검사한다.

상세 검토 미개시 상태에서 target의 source 구성원·자료 검토와 최종화를 차단한다. source는 자신의 합치기·이의제기 화면에 접근할 수 있다. 정상 target 가입자의 실제 권한 사용과 source draft의 권한 미반영을 검증한다. source가 target의 일반 변경/내보내기 대상이 아님을 유지한다.

## 전체 구현 전략과 coding steps

### MAT-208-step-1 — 저장 구조와 순수 기한·개시 정책

- 결과: 새 제안·응답·개시 사실을 기존 데이터와 구분해 저장할 기반. 제품 흐름은 아직 전환하지 않는다.
- 파일: 신규 V105__company_merge_proposal_review_opening.sql, domain/companymerge/CompanyMergeProposalPolicy.kt, CompanyMergeReviewOpening.kt. migration 번호는 병행 작업 때문에 실제 편집 직전 재확인한다.
- 방식: nullable 필드·참조/shape CHECK·만료 조회 index, 입증된 기존 개시 사실만 backfill. V92/V95의 기존 request/status 계약을 보존한다.
- 위험: false human consent, 기존 row/구버전 write와 충돌, 과거 응답 이력 유실, DB에 기한 규칙 중복 소유.
- 실제 검증: .agents/bin/gradle-safe compileKotlin이 Kotlin daemon OOM 뒤 Gradle 자체 fallback으로 8m 17s에 성공했다. 4GB로 재실행하지 않았다. 이후 focused 검증에는 -Pkotlin.daemon.jvmargs=-Xmx4g를 적용한다. PostgreSQL Testcontainers에서 Flyway 전체 적용→jOOQ 생성→기존 코드 compile을 확인한다. 이것이 기존 row backfill/제약 동작의 완전한 검증을 대신하지는 않는다.

### MAT-208-step-2 — 등록·제안/응답·알림과 검토 API 연결

- 결과: 외부 등록과 뒤늦은 최초 제안, source 수락/거절, source 신청, 조회 capability가 명시적 개시 사실을 공유한다.
- 파일: registration domain/service/adapter, 신규 proposal use case/port/service/writer, merge request/review/query/finalize, web DTO/controller, notification type/writer와 CHECK migration, 관련 OpenAPI.
- 방식: registration과 후속 제안에 동일한 proposal 저장 경계를 재사용하고 새 회사/소속 생성과 제안/알림을 각각 기존 transaction에 결합한다. target 권한과 source 응답 권한을 구분한다.
- focused validation: registration/merge/notification의 영향받은 기존 tests와 compile. 전체 파일·검증 목록은 이 step 시작 시 실제 직전 diff를 기준으로 제시한다.

### MAT-208-step-3 — 기한 자동 개시·운영 심사·가입 경계 완성

- 결과: 7일 timeout은 검토만 개시하고 3일 미이의 cleanup/운영 재검토는 올바르게 분리된다. 정상 target 가입·검색과 source 접근 경계를 완성한다.
- 파일: expiry/policy, companyregistrationdispute query/detail/decision, companysearch, membershiprequest와 필요한 관련 read model/response, 재검토 후 새 거절의 이의제기를 지원하는 contact 제약 migration과 저장 경계.
- 방식: 같은 lock/revision 아래 현재 상태를 재확인하고 반복 worker가 정리·개시·알림을 중복 반영하지 않게 한다. 운영 재검토 개시와 일반 source 신청을 같은 사건으로 위조하지 않는다.
- focused validation: 영향받은 CompanyMerge/CompanyRegistrationDispute/CompanySearch/CompanyMembershipRequest tests. 이후 implementation-self-audit으로 승인 계약과 최종 diff를 대조한다.

총괄의 코드 대조에서 기존 uq_company_merge_contacts_case_appeal이 사건당 APPEAL 1개만 허용해 재검토 후 새 거절의 이의제기가 실패하는 결함을 발견했다. 승인된 거절→3일 이의제기 보호 흐름을 완성하기 위해 V107에서 해당 제약만 제거하고 회사→case lock·상태 CAS·actor/idempotency key로 현재 거절의 중복 접수를 막았다. 기존 contact/운영 판정 이력은 보존한다. 이 보완을 포함한 구현자 최종 focused 170개 검증과 자체 감사는 통과했으며 독립 검증은 별도로 판정한다.

제품 편집은 GPT-6 medium 구현 서브에이전트가 수행하고 총괄이 각 단계에 피드백한다. 새 GPT-6 medium 테스트 에이전트가 독립 matrix와 검증을 담당하며, 새 GPT-6 xhigh 리뷰 에이전트가 독립 review를 한다. 최종 inspect는 총괄이 직접 수행한다. 남은 단계의 승인 기록은 사용자의 “다 진행해줘” 지시에 근거해 각 단계 진입 시 남긴다. 승인된 범위 안의 수정·검증·리뷰 피드백은 총괄이 이어서 처리한다. 새로운 업무 정책이나 publish 승인으로 확대 해석하지 않는다.

## 검증·배포·rollback·inspect 인계

Focused/full QC의 범위 원천은 MAT-208이다. 모든 Backend Gradle은 .agents/bin/gradle-safe만 사용한다. 테스트 담당은 신규/기존 row migration, 실제 DB rollback, 권한/회사 경계, 7일/3일 직전·정각·직후, timeout과 수락/거절/이의제기 동시 실행, 정상 가입→권한 사용, 최종화 후 관리자를 독립 검증한다.

step 1만 완료한 상태는 제품 전달 완료가 아니다. 새 제안 writer와 reader·expiry·운영 판정 전환을 모두 마치기 전 신규 제안을 활성화/배포하지 않는다. 구버전 scheduler가 신규 제안을 옛 미신청 cleanup 대상으로 처리하지 않도록 배포 때 구 worker 정지를 확인한다. 신규 제안 데이터가 존재한 뒤에는 코드만 구버전으로 되돌리는 rollback을 허용하지 않고 forward fix 또는 worker를 멈춘 호환 복구 절차를 사용한다. schema 변경 자체는 additive로 유지한다.

Web Reference [MAT-215](https://linear.app/mate-pjt/issue/MAT-215)는 optional 신규 계약을 소비하고 구 API를 유지하는 호환 화면을 준비했다. 총괄의 실제 서버·브라우저 검증에서 제안·알림 진입·수락·최종화·거절·이의제기·무응답 개시·권한 회수 후 차단을 확인했다. 운영 Admin UI는 새 제안·응답·개시 기록을 아직 타임라인에 소비하지 않으므로 승인된 별도 slice 원칙에 따라 [MAT-217](https://linear.app/mate-pjt/issue/MAT-217)에 코드 근거·완료조건·위험을 등록했다. 신규 제안 배포 준비 시 이 화면 의존성도 확인한다.

신규 외부 인증에서 IN_PLACE 생성은 중단한다. 기존 case·소속·문서·identity를 임의 삭제/재배치하지 않는다. 미종결 IN_PLACE가 있는 환경은 별도 안전한 전환 절차를 확정하기 전 배포 완료로 판정하지 않는다. 이 설계에서 운영 DB를 읽거나 변경하지 않는다.

장기 문서 영향 후보: 외부 인증의 회사/소속 경계, 합치기 제안과 source 응답·7일/3일 처리, 가입 검색. final QC 후 inspect가 문서 갱신 여부를 판정한다. 진행 현황·결함·완료조건은 Linear에 유지한다.

총괄 전체 QC에서 새 notification enum 때문에 V103→104 마이그레이션 테스트가 V103에서 지원하지 않은 값을 삽입하는 fixture 결합을 확인했다. 승인된 신규 알림과 기존 데이터 호환 검증을 완성하기 위해 BidDeadlineReminderMigrationTest.kt의 역사적 알림 종류 목록만 V103 기준으로 고정한다. DB 제약과 기존 행 보존 assertion은 유지한다. 이 파일을 Linear allowed_files에 명시했으며, 새 테스트의 wildcard import와 알림 문구의 줄 길이 위반도 같은 review-fixes 범위에서 보완한다.

두 번째 전체 QC의 클래스별 coverage 검사에 따라 전환 후 참조가 없는 ExistingCompanyAdminMembershipWriter를 제거한다. 신규 외부 인증은 별도 인증 회사의 초기 관리자 writer를 쓰고 기존 in-place 사건 처리에는 이 writer 호출이 없음을 저장소 전체 참조로 검산한다. 실제 제안 조회 결과·서비스 오류와 입력 경계의 테스트 공백도 보완한다. coverage 제외나 임계값 변경, getter만 실행하는 테스트는 추가하지 않는다.
