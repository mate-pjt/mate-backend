---
status: approved
readiness: ready
active_track: MAT-246-upload-time-precision
linear_issue: MAT-246
repository: mate-backend
parent_issue: MAT-74
---

# MAT-246 업로드 시간 정밀도 핫픽스

## 승인
사용자는 기능 범위를 승인한 뒤, 제시된 전체 전략 및 단일 coding step에 대해
“좋아. 수정 작업 진행해줘.”라고 승인했다(총괄 대화에서 전달).
구현 주체는 이 구현 대화의 에이전트다. commit/push/PR/merge/deploy 승인은 없다.

## Goal / done_when
최초·교체 업로드 및 URL 갱신 기준 now를 microseconds로 통일한다.
실제 PostgreSQL 왕복 후 서명 duration이 600초를 넘지 않고 기존 1초 최소,
10분 URL 상한, 30분 세션, 동일 키 멱등 및 교체 계약을 유지한다.
실제 장애 요청 duration은 미기록이므로 이 메커니즘을 유일 원인으로 확정하지 않는다.

## 단일 coding step: upload-time-precision
- 두 CreateCompanyDocument 서비스에서 Clock의 now를 ChronoUnit.MICROS로 절삭한다.
- 생성·갱신·잔여시간 계산은 동일한 now를 사용한다.
- 대응 service tests 및 좁은 PostgreSQL integration test로 nano 반올림,
  최초·교체·renew, 기존 micro 행 재시도와 session cap을 검증한다.
- storage guard 삭제나 duration clamp는 대안에서 제외한다. 기준 시간 정규화가
  생성과 비교의 정밀도 불일치를 직접 제거하며 migration은 필요 없다.
- focused gradle-safe tests 및 ktlintCheck 후 implementation self-audit을 기록한다.

## allowed_files
- implementation_plan.md
- mate-api/src/main/java/kr/co/mate/mate_api/application/service/companydocument/CreateCompanyDocumentService.kt
- mate-api/src/main/java/kr/co/mate/mate_api/application/service/companydocument/CreateCompanyDocumentVersionService.kt
- 대응 service tests와 필요한 좁은 PostgreSQL 정밀도 integration test

## non_goals / risk_checks
API·frontend·infra·SES·OCR·DB migration/reset 변경 없음. MinIO disabled tests 전체 재활성화 없음.
기존 SES checkout 보존. 비밀값·문서·presigned URL 로그 금지.
DB rounding, strict duration 경계, 멱등성, session 상한을 확인한다.
독립 test/review와 inspect는 총괄이 별도 대화에서 이어간다.

## 구현 완료 및 검증 (2026-09-29 KST)

- branch: codex/MAT-246-upload-time-precision
- base: origin/dev, 5f8f84d2148c2ad34c52f89723376997c9361da9
- worktree: /Users/sanghoon/.codex/worktrees/upload-time-precision/mate-backend
- 변경 파일: 이 계획, 두 create 서비스, CompanyDocumentUploadTimePrecisionPostgresTest.kt (4개).
- production 동작 변경은 두 create 함수의 now.truncatedTo(ChronoUnit.MICROS)뿐이다.
  storage duration guard, policy, SQL, schema, API 및 exception 분기는 그대로다.
- 새 PostgreSQL 회귀 13건 + 기존 최초 서비스 6건 + 기존 교체 서비스 3건 +
  Gradle이 함께 포함한 ArchitectureTest 19건 = 41건. 실패/오류/skip 모두 0.
- 실제 DB/JDBC 왕복으로 정규화 전 600.000000211초를 재현했다. 정규화 후 최초/교체
  생성과 갱신은 600초 상한 이내이며 기존 micro 행 재시도와 세션 종료 cap을 유지한다.
- PostgreSQL은 SharedPostgresTestServers.application의 전용 database에서 실제
  CompanyDocumentUploadPersistenceAdapter로 검증했다. S3/MinIO 호출은 없다.

성공 명령 (위 worktree root에서 실행):

```bash
.agents/bin/gradle-safe test --tests '*CompanyDocumentUploadTimePrecisionPostgresTest' --tests '*CreateCompanyDocumentServiceTest' --tests '*CreateCompanyDocumentVersionServiceTest' ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe ktlintCheck verifyTestInfrastructureConventions -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
.agents/bin/workflow check
```

증거: /private/tmp/mat246-focused-final.log, /private/tmp/mat246-final-qc.log 및
mate-api/build/test-results/test/TEST-*.xml. 첫 명령 58초, 마지막 lint/인프라 검사 23초.
최초 기본 Kotlin daemon(2GB)은 compileKotlin Java heap space로 실패하여 4GB 실행 인자로
복구했다. 저장소 Gradle 설정은 변경하지 않았다. 다음 실행의 신규 fixture는 연·월이 빠진
storage key로 DB check 위반을 보여, 기존 schema 형식대로 fixture만 수정했다.
이 실패 이력은 /private/tmp/mat246-focused.log 및 /private/tmp/mat246-focused-retry.log에 보존했다.
마지막 production 변경은 공개 계약 중복 KDoc 태그 제거이며 동작 변경은 없다.
최종 source의 ktlintCheck와 테스트 인프라 검사는 별도 재확인했다.

## Implementation self-audit

| Area | 결과 | 최종 diff와 실행 근거 |
| --- | --- | --- |
| Approved contract | PASS | 두 create의 단일 now 정규화; PostgreSQL 13건과 기존 서비스 9건에서 최초/교체/갱신·멱등·1초/10분/30분 계약 확인. |
| Scope | PASS | 계획·서비스 2개·좁은 PG test 1개만 변경. schema, dependency, API, infra 및 기존 SES checkout 변경 없음. |
| Responsibilities | PASS | 두 production 타입 전체 확인. create는 port 조율, ensureActiveUploadWindow는 기존 수명 확인 책임이며 SQL/서명 실행은 기존 adapter에 유지. |
| Dependency direction | PASS | 추가 production 의존은 java.time.temporal.ChronoUnit뿐. Clock 주입 유지. ArchitectureTest 19건 PASS. |
| Data and invariants | PASS | 생성/갱신/잔여 계산이 같은 micro 기준 사용. 같은 version 식별자·원래 session 만료 보존, URL 및 세션 경계 확인. |
| Failure and lifecycle | PASS | 기존 exception/충돌/transaction 분기 유지. 세션 잔여 미달 시 서명 호출 없음 확인. 테스트 JDBC와 독립 DB는 AfterAll에서 정리. |
| External and framework contract | PASS | 실제 PostgreSQL timestamp(6) 및 production jOOQ adapter 왕복 검증. storage guard 원문 유지. S3 실호출은 아래 잔여 위험으로 명시. |
| Function documentation | PASS | 10_code_comments.md 전체 적용. 아래 함수별 근거 및 공개 계약 중복 태그 제거 반영. |
| Maintainability | PASS | helper/새 추상화/정책 복제 없이 entry now 두 곳만 변경. 두 타입 전체의 책임 분리 유지. |
| Validation integrity | PASS | 실제 PG 13건 포함 총 41건 실패/오류/skip 0. 기대 duration을 clamp하지 않고 독립적으로 검증. ktlint 및 인프라 검사 PASS. |
| Residual risk | PASS | 실제 장애 요청 duration은 미기록. S3/브라우저 최종 업로드, 전체 suite 및 독립 test/review/inspect는 여기서 완료로 주장하지 않음. |

함수별 주석 판정:

- CreateCompanyDocumentService.create: PASS. 기존 application override 의미 유지.
  공개 계약 태그는 복제하지 않고, DB 정밀도 정규화 이유 및 저장→검증→서명 흐름만 구현 위치에 설명.
- CreateCompanyDocumentVersionService.create: PASS. 기존 application override 의미 유지.
  신규 @param/@return/@throws 중복 태그는 소유권 지적을 반영해 제거.
  조율 책임, 단일 기준 시각과 실제 실행 단계 설명은 유지.
- CreateCompanyDocumentVersionService.ensureActiveUploadWindow: PASS. 동작은 변경하지 않았고
  전달되는 micro 기준 now와 원래 세션 종료 이내 갱신의 의미를 private helper 가까이에 설명.
- CreateCompanyDocumentService.ensureActiveUploadWindow: 기존 동작/주석 유지.
  기준 now만 호출자가 정규화하며 기존 한국어 세션/URL 수명 설명은 유효.

comment-function-contract, comment-rule-ownership, comment-flow, comment-audit를 함께 적용했다.
공개 use-case 결과·실패 정책의 신규 정의는 없고 구현체는 기술적 정밀도 보장 이유만 소유한다.

계획 차이: 기존 service test 파일을 바꾸는 대신 대응 서비스 둘을 한 좁은 실제 PG 회귀
파일에서 검증했다. 기존 서비스 테스트는 그대로 함께 실행했다. 기능·허용 범위 확대 없음.
장기 문서 영향 후보: 기존 10분/30분 계약은 동일하며 최종 Wiki Update Check는 inspect에 인계.
남은 gate: 총괄의 별도 test/review/inspect 및 commit/push/PR 승인. commit/push/PR/merge/deploy 없음.
