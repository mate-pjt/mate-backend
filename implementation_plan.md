---
status: approved
readiness: ready
active_track: MAT-278-lower-bound-rate-100
linear_issue: MAT-278
repository: mate-backend
parent_issue: MAT-276
---

# MAT-278 — backend: 하한율 100 저장 범위 정합성 수정

## 승인과 실행 경계
2026-10-26 사용자 승인(MAT-276 및 총괄 전달): 세 수정의 설계 확정→구현→독립 테스트·리뷰→commit·PR·dev 병합까지 단계별 재승인 없이 진행한다. dev 테스트환경 자동 배포 포함, main·운영 배포 제외. 범위 밖 변경은 이 승인에 포함하지 않는다. 이 채팅은 design만 수행했다. 제품 코드/테스트/commit/push/PR/병합은 수행하지 않았다.
이 계획은 위 승인 안의 세부 설계로 approved/ready다. 구현 채팅은 workflow implement 시작 후 전략·step 기록을 승인 근거와 연결하고 각 step 검증/완료 및 self-audit를 생략하지 않는다.

- worktree: /Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat278
- branch: codex/MAT-278-lower-bound-rate-100
- 최초 설계 조사 base: f3e8f8d55a4827230269d5a0e5f6da195deebd2d (origin/dev)
- 병렬 구현 시작 HEAD/base: 98314a1ba31c0086a31b2cf44ddf2148b070afdd (MAT-277 PR123, 아직 dev 미병합)
- migration 예약: V131__widen_bid_notice_lower_bound_rate.sql; V130 및 V130.1(MAT-277)→V131(MAT-278)→V132(MAT-279) 순서로 dev 병합.
- 기능 dependency 없음. 2026-10-26 총괄의 승인 범위 내 실행순서 조정에 따라, MAT-278과 MAT-279는 MAT-277 코드 기반의 별도 worktree에서 병행 구현·독립 검증할 수 있다. 실제 미병합 branch 동시 작업을 위한 분리다.
- 배포 순서는 MAT-277 실제 테스트 배포 완료 → MAT-278 dev 병합 및 실제 테스트 배포 완료 → MAT-279 dev 병합 및 실제 테스트 배포다. PR도 MAT-277→278→279 순서를 유지한다. 구현 READY는 PR/병합/배포 gate 통과를 의미하지 않는다.
- 각 child PR 전에 앞 child가 반영된 최신 dev를 통합하고 실제 base SHA, 해당 child만의 diff 범위와 필요한 회귀 검증을 다시 확인한다. MAT-279는 MAT-278의 V131도 통합한 상태에서 migration 및 필요한 회귀를 재검증해야 한다.
- V131은 MAT-278, V132는 MAT-279로 고정한다. MAT-254의 V133은 그 뒤 예약이며, 번호를 임의 변경하거나 먼저 적용하지 않는다.
- 중단 배포 도구/Infra 설치를 선행 조건으로 삼던 계약은 폐기한다. 최종 MAT-277의 V130.1 provenance snapshot과 코드 소유 Hikari `autosave=conservative`를 통합하고 아래 최종 통합 검증 gate를 충족해야 한다. 전역 연결 정책의 구현·설정 책임은 MAT-277에 있으며 이 child에서 중복 구현하거나 외부 설정을 추가하지 않는다.
- primary SES 및 MAT-277 worktree의 파일·계획·workflow state는 수정하지 않는다. 이 worktree의 root implementation_plan.md만 해당 child 계획으로 활성화했다. 다른 child 계획과 MAT-277 변경을 현재 child PR의 고유 변경으로 포함하지 않는다.
- Gradle은 여러 worktree에서도 공통 gradle-safe로 직렬 실행한다. 계획 활성화 시점에는 MAT-254 QC가 실행 중이므로 빌드·테스트를 실행하지 않는다. 구현 검증 시에도 공통 lock을 기다리며 다른 작업의 process/container를 건드리지 않는다.

## 최종 통합 및 배포 검증 계약 (2026-10-27 갱신)
이 절이 이전 base 및 검증 인계 기록보다 우선한다. 과거 TEST/REVIEW PASS는 해당 당시 코드와 실행 범위의 증거이며 최종 통합본의 배포 호환성 PASS를 뜻하지 않는다.

- 최종 통합 base SHA는 아직 미확정이다. 실제 dev 통합 시 SHA와 child-only diff를 기록한다. 초기 `98314a1` 및 이전 로컬 통합 SHA를 최종 MAT-277 기준으로 간주하지 않는다.
- 실제 배포 비교쌍은 `f3e8f8d55a4827230269d5a0e5f6da195deebd2d` → 최종 MAT-277, 최종 MAT-277 → MAT-278, MAT-278 → MAT-279다.
- 최종 MAT-277의 V130.1 provenance snapshot 및 코드 소유 Hikari `autosave=conservative`를 포함해야 한다. MAT-278은 이를 통합한 상태에서 V131을, MAT-279는 MAT-278까지 통합한 상태에서 V132를 검증한다. V131/MAT-278, V132/MAT-279, V133/MAT-254 예약은 변경하지 않는다.
- 로컬 JDBC 후보 주입 테스트는 정책 후보의 효과를 확인한 증거다. 실제 애플리케이션 DataSource의 최초 연결 및 교체 연결에 정책이 적용되는지, 동일 물리 연결의 warmed prepared SQL이 실제 후속 migration 이후에도 동작하는지는 최종 MAT-277 통합본에서 별도로 입증해야 한다. 후보 주입 결과로 제품 정책 적용을 추정하지 않는다.
- 기본 `autosave=NEVER`의 실패를 예상대로 검출한 결과는 재현 검증 PASS일 뿐 업무 호환성 PASS가 아니다. 최종 gate에는 실제 DataSource 경로의 조회/쓰기 결과, 트랜잭션 무결성, 각 child의 저장 계약 유지가 필요하다.
- 추가 회귀는 기존 allowlist의 migration/persistence/parser 테스트 클래스 안에서 수행한다. 새 제품 코드·전역 설정·공용 테스트 인프라 경로로 범위를 넓히지 않는다. 전역 정책의 구현 및 최초/교체 연결 자체 검증은 MAT-277 책임이며 후속 child는 통합 증거를 확인하고 자기 migration 회귀를 검증한다.
- 기존 done_when과 non_goals는 유지한다. MAT-278의 100 무손실 저장 및 기존 parser 경계, MAT-279의 정규화 이후 긴 규격 전체 저장과 무잘림, 과거 재처리·대량 재수집·삭제·운영 배포·권한 변경 제외 및 업종보류 18개 정책 유지에 변화가 없다.

- 전달받은 독립 테스트 근거: V131 이전 warmed old SQL 두 projection의 기본 NEVER/readOnly transaction은 `0A000` → `25P02`로 실패했다. `conservative` 후보는 READ COMMITTED/REPEATABLE READ 및 일반 `23505` 전파·전체 rollback 검증을 포함해 6건 PASS다. 이는 로컬 JDBC 후보 주입 결과이며 최종 제품 DataSource 검증은 미완료다.

## 실제 Linear 계약과 대조
범위 원천은 [MAT-278](https://linear.app/mate-pjt/issue/MAT-278) 및 parent다. 이 문서는 내부 파일·명령 세부사항을 위임받은 실행 계약이다. 외부 이슈에는 기능·진행 요약만 남기라는 사용자 지침에 따라 내부 상세 정보는 여기만 기록한다.

| 실제 이슈 항목 | 로컬 구체화 |
| --- | --- |
| goal / done_when | 아래 저장 계약을 만족하고 독립 test/review 통과 |
| non_goals | 과거 실패 재처리·대량 재수집, DB 초기화·이력 삭제, 업종보류 18개 정상정책 변경, 권한/운영설정, main/운영배포, API/Frontend 변경 제외 |
| allowed_files | 아래 파일 allowlist로 한정 |
| risk_checks | 아래 경계/왕복/보존 검증 |
| validation_commands | 공식 gradle-safe 집중 검증 및 inspect full QC |
| dependency | 기능상 독립, migration 및 dev 병합은 MAT-277→278→279 |

## 저장 계약과 책임
새 migration에서 bid_notices.lower_bound_rate NUMERIC(5,3)를 NUMERIC(6,3)으로 확장. 기존 parser 범위와 stripTrailingZeros scale<=3 계약 유지. 기존 값/null 보존. V2와 V56은 checksum 불변이며 새 backfill 없음. V56 내부 numeric(5,3) cast는 후속 migration으로 고칠 수 없으므로 V56 미적용 populated DB의 100 입력 업그레이드는 지원하지 않는다. 현재 V129 적용 DB와 빈 DB부터 전체 migration을 지원/검증한다.

정규화 책임은 기존 optionalPercentage에 남긴다. 확대는 PostgreSQL 저장 폭에만 적용하고 parser나 공개 API 범위를 완화하지 않는다. 새 DB CHECK나 과거 데이터 재검증 정책은 추가하지 않는다.

## 허용 파일
- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V131__widen_bid_notice_lower_bound_rate.sql`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/parser/NaraBidNoticeListDisplayMetadataNormalizerTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeLowerBoundRateMigrationTest.kt`

해당 이슈 계획 파일 자체의 수정은 허용한다. jOOQ 생성물은 기존 build 경로에서만 생성하고 수동 편집/별도 커밋하지 않는다. 테스트 supporting fixture가 반드시 필요하면 위 경로의 테스트 안에 synthetic 데이터로 작성한다. 광범위 format이나 주변 코드 정리는 제외한다.

## Coding steps
1. 새 migration만 추가해 저장 타입을 확장하고 기존 이력 및 데이터 보존을 확인한다.
2. 집중 경계/실제 PostgreSQL 회귀 테스트를 구현·실행하고 지원 업그레이드 경로를 검증한다.
3. migration 주석과 generated mapping 호환을 확인하고 implementation self-audit PASS/FAIL/N/A를 작성한다.
각 step의 상세 전략·focused validation·완료 기록을 남긴 뒤 다음 step으로 간다. 테스트 채팅은 구현자의 설명과 별개로 diff를 분석하여 자체 matrix를 작성한다.

## 위험과 검증
0/99.999/100/100.0/100.000/후행0/null 성공. 음수/100.001/유효4자리 거절. 실제 insert/update/read 값 비교로 반올림 손실 없음. V129→최신 업그레이드 기존 값 보존 및 빈 DB migration.

집중 명령(repository root에서 실행):
```bash
.agents/bin/gradle-safe test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*BidNoticePersistenceAdapterTest'
.agents/bin/gradle-safe migrationTest --tests '*BidNoticeLowerBoundRateMigrationTest'
git diff --check
```
신규 migration 테스트 클래스는 step에서 실제 생성한 뒤 실행하며 다른 이름을 선택하면 계획/명령을 같이 맞춘다. 계획에 테스트 이름이 있다고 실행/통과했다고 간주하지 않는다.

inspect full QC:
```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```
모든 Gradle/compile/codegen은 gradle-safe만 사용한다. 공통 lock이 사용 중이면 기다리며 기존 JVM/container/잠금 파일은 건드리지 않는다. 격리 Testcontainers DB만 사용한다. design에서는 Gradle을 실행하지 않았다.

## 실패·재시도·동시성·보안·rollback
기존 작업 claim/token/재시도/실패 evidence/원자적 저장 계약 유지. 과거 실패를 자동 재처리하거나 기존 이력을 수정하지 않는다. migration은 additive/widening만 수행한다. application revert 시 확장 schema를 남긴다. 저장된 긴 값/100/등급을 삭제하거나 축소하는 down migration은 금지한다. revert 후 원래 입력 실패가 다시 발생할 수 있으므로 무손실 schema 유지 후 수정 배포가 기본이다.
DDL lock과 table rewrite 가능성은 test 환경 검증 및 inspect에서 확인한다. 운영 적용은 이 승인 밖이다. 외부 원문·개인정보·비밀은 새 로그/fixture/이슈에 복제하지 않는다. raw 값은 공개 DTO에 추가하지 않는다. 기존 권한 경계 변경 없음.

## 설계 검산 및 인계
- design-first-gate/backend-architect/mate-conventions-check: 기존 계층 안에서 저장 계약만 변경. 별도 서비스/경쟁 정책/분산 경계 추가 불필요.
- api-design-principles: N/A — HTTP endpoint/DTO/error contract 변경 없음.
- security-auditor: 입력 수용 범위를 명시적으로 제한, synthetic test, 비밀/원문 비노출, 권한 변경 없음.
- grill-me: 코드 조사와 이미 승인된 범위로 결정 가능하여 새 사용자 질문 없음.
- to-issues: 독립 결과와 테스트·review·application revert 가능, migration 오름차순 병합.
- 필요한 장기 문서만 source-payload-processing.md를 참조했다. 문서 업데이트 후보는 입력 정규화/저장 계약이며 최종 Wiki Update Check는 inspect가 판정한다.
- 검증 상태: 설계 계약 대조 PASS, 제품 구현/실행 테스트/독립 review/inspect는 미실행.
- 총괄이 사용자에게 보이는 별도 implement→test→review 채팅을 생성한다. 이 채팅에서 다른 채팅에 메시지를 보내지 않는다.

## Implement 실행 기록 (2026-10-26)
- 실행자: MAT-278 implement 채팅. 일괄 승인(위 승인과 실행 경계 및 총괄 전달)을 전체 전략과 각 coding step의 승인 근거로 적용한다. 별도 재승인을 요청하지 않는다.
- 전략 승인 label: `mat278-storage-width`. Step labels: `widen-storage` → `verify-rate-boundaries` → `audit-storage-contract`.
- 최초 상태: 지정 branch/HEAD 일치, 기존 사용자 변경은 이 child의 승인 계획뿐. Linear In Progress 전환 완료. Linear shared notes 조회는 tool not found로 사용할 수 없어 승인 계획과 실제 코드를 근거로 진행.
- Step 1: V131 SQL만 추가, NUMERIC(6,3)로 precision 확대. 기존 이력/parser/adapter는 변경하지 않음. 기존 parser/persistence 집중 테스트 실행으로 빈 DB migration과 generated mapping compile을 함께 확인.
- 검증 명령 보정: build.gradle.kts의 `test`가 `*MigrationTest`를 제외하므로 migration 검증은 `.agents/bin/gradle-safe migrationTest --tests '*BidNoticeLowerBoundRateMigrationTest'`로 별도 실행한다. 기존 계획의 단일 test 명령만으로 migration 통과를 주장하지 않는다.
- 총괄 진행 조정: 첫 단계는 기존 migration 바이트 불변/DDL 범위·타입·원자성/매핑 호환 정적 검증으로 완료하고 테스트 작성을 진행하도록 승인. 실행 대기 중인 wrapper는 그대로 보존한다.
- Step 1 정적 검증 PASS: V2/V56 HEAD 대비 diff 없음, V131은 단일 ALTER COLUMN TYPE NUMERIC(6,3) 문장(별도 backfill/transaction 해제 없음), 기존 port/domain BigDecimal 및 adapter insert/update 직접 binding 유지, diff whitespace 검사 통과. 실제 DB 검증은 아직 대기 중으로 최종 단계에서 확인.

- Step 2 전략/구현: 승인된 세 테스트 경로만 사용. normalizer 문자열·숫자 입력의 경계/후행0/null/범위·scale 거절, adapter insert/update에서 JDBC 값과 조회 domain 비교, V129 기존 행·이력 보존과 빈 DB migration을 검증한다. synthetic fixture와 기존 shared PostgreSQL 수명 모델을 사용한다. 실행 결과는 아직 대기 중이다.
- 환경 진단: 최초 sandbox 실행은 Gradle cache lock 접근 거부로 wrapper bootstrap에서 종료. 권한 보완 뒤 실행은 jooqCodegen의 Docker 자동탐지에서 종료. 두 번 모두 제품 테스트 실행 전 환경 실패이며 제품 검증 결과로 계산하지 않는다. 실제 Docker context(OrbStack)의 정상 응답을 확인하고 해당 wrapper 호출에만 DOCKER_HOST를 지정해 재실행했다. 전역 설정/다른 process/container/lock을 변경하지 않았다.
- Step 2 집중 검증 PASS: OrbStack 소켓을 호출 단위로 지정하고 `gradle-safe test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*BidNoticePersistenceAdapterTest' migrationTest --tests '*BidNoticeLowerBoundRateMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g` 실행. BUILD SUCCESSFUL (8m12s, 실제 Gradle 실행 시간; 앞선 공통 lock 대기 제외).
- XML 결과: normalizer 44건, persistence 68건, selector에 함께 포함된 related persistence 5건과 architecture 19건, migration 2건. 합계 138건, failures/errors/skipped 모두 0. 신규 경계 입력과 DB insert/update/read, V129 기존 행/이력 보존, 빈 DB V131 완료 모두 실행됨.
- 비차단 관찰: 기존 Spring 종료 시 ACCOUNT_NOTIFICATION_LISTENER_STOP_TIMEOUT warning 1건. 테스트 실패는 없었으며 이 slice의 제품 변경 범위 밖이라 수정하지 않음.
- Step 2 범위/규칙 검산: 승인한 테스트 세 파일만 수정. 기존 assertion/production 입력 정책을 약화하지 않음. 공용 PostgreSQL migration snapshot과 Spring Testcontainers 수명 재사용, 임의 container 생성 없음. 계획 대비 차이는 migrationTest task 분리와 호출 단위 Docker socket 지정뿐.

## Implementation self-audit — PASS (2026-10-26)
이 판정은 구현과 집중 검증의 완료 판정이다. Linear done_when의 독립 TEST/REVIEW 및 inspect full QC는 후속 별도 채팅의 책임이며 아직 완료로 주장하지 않는다.

| Area | 판정과 구체적 근거 |
| --- | --- |
| Approved contract | PASS — V131 단일 ALTER로 lower_bound_rate NUMERIC(6,3). 입력 코드 불변, normalizer 경계/scale 검증과 실제 PostgreSQL 왕복 통과. 기능 추가 없이 기존 100 입력의 저장 불일치 해소. |
| Scope | PASS — 제품 변경은 V131 1개, 테스트는 승인 세 파일, 기록은 implementation_plan.md. git status의 untracked V131/신규 migration test까지 포함해 5개 허용 경로 대조. V2/V56 HEAD diff 없음. MAT-277 기반 변경은 이 child의 고유 변경이 아님. |
| Responsibilities | PASS — 정규화 정책은 optionalPercentage에 그대로 남고 저장 폭만 SQL이 소유. application/service/domain 타입 변경 없음. |
| Dependency direction | PASS — 계층 import/호출/port/generated mapping 경계 변경 없음. 테스트는 기존 parser와 persistence 및 shared PostgreSQL 패턴 사용. |
| Data and invariants | PASS — 허용값 0/99.999/100/후행0/null 보존, 음수/100 초과/유효 소수4자리 거절을 실행 확인. V129 행의 기존 모든 컬럼과 checksum 보존 및 재실행 no-op 확인. 새 CHECK/backfill/재처리 없음. |
| Failure and lifecycle | PASS — SQL은 Flyway의 단일 transactional DDL이며 transaction 해제 없음. 기존 upsert/rollback/freshness 테스트 포함 통과. 공용 container/lock 수명 유지. 새로운 retry/claim/권한/timeout 정책은 없음. |
| External and framework contract | PASS — 빈 DB V131 migration 및 V129→131 실행, 실제 JDBC와 domain BigDecimal 수치 비교. build/generated-sources/jooq/.../tables/BidNotices.kt:252에서 BigDecimal? + SQLDataType.NUMERIC(6,3) 생성 확인. compileKotlin/compileTestKotlin 통과. |
| Function documentation | N/A (production 함수) — 새로 만들거나 의미를 바꾼 production 함수 목록은 공집합. 10_code_comments 전체와 comment-function-contract/rule-ownership/flow/audit 검토. SQL 주석은 PASS: 100 저장에 필요한 폭/정밀도 의미를 소유 migration에 설명했고 입력 정책을 재정의하지 않음. |
| Maintainability | PASS — 단일 ALTER만으로 해결, 주변 refactor/추상화 없음. 기존 공용 fixture 패턴과 한 테스트 helper 사용. 제품 타입 전체 검토 대상은 없음(SQL만 변경). |
| Validation integrity | PASS — Gradle 공식 lock wrapper만 사용. 138건 XML failure/error/skipped 0, BUILD SUCCESSFUL. migrationTest 별도 task 실행을 확인했고 assertion/기존 기대값 약화 없음. 환경 시작 실패와 제품 실행 결과 구분. |
| Residual risk | PASS (명시 완료) — V56 미적용 populated DB의 100 backfill 업그레이드는 승인 설계상 미지원. DDL의 실제 test 서버 대용량 lock/rewrite 비용은 미측정, 운영 적용 범위 밖. 독립 TEST/REVIEW/inspect 및 최신 dev 통합 뒤 검증은 총괄 책임. application revert 시 widened schema 유지. 기존 종료 listener warning은 관찰 사항으로 인계. |

- Step 3 focused verification: 최종 path-scoped diff/신규 파일 직접 확인, git diff --check PASS, V2/V56 byte diff 없음, generated mapping NUMERIC(6,3)/BigDecimal? 확인. Step 2 이후 제품/테스트 변경 없음으로 성공한 집중 검증 결과를 재사용한다.
- 인계 상태: implement READY, 미해결 audit FAIL 없음. Linear In Progress 유지. commit/push/PR/merge/server 작업 없음. 총괄이 별도 TEST/REVIEW에 전달한다.
- 장기 문서 영향 후보: 입력 정규화와 PostgreSQL 저장 폭의 정합성. Wiki Update Check 최종 판정은 inspect에 위임한다.

## Independent TEST matrix (2026-10-26)
- 승인 근거: 총괄이 전달한 사용자 일괄 승인. label `mat278-independent-boundaries`; test workflow/check/approve/guard 완료. 지정 worktree의 HEAD 98314a1에서 실제 tracked/untracked diff와 Linear 계약을 독립 대조했다.
- P1 입력 허용: 문자열/숫자 0, 99.999, 100, 100.0, 100.000, 100.0000, 87.745000을 수치 손실 없이 허용. null/빈 문자열/공백은 null.
- P1 입력 거절: 문자열/숫자 -0.001, 100.001, 99.9999, 0.0001은 INVALID_LOWER_BOUND_RATE와 원인 필드를 확인. 기존 parser 정책 코드는 변경 없음.
- P1 저장 왕복: null 및 위 허용 숫자를 실제 PostgreSQL insert와 최신 sourceVersion update 후 JDBC와 port domain 양쪽에서 비교. null 갱신은 기존 42.123 제거까지 검증.
- P1 migration: V129의 null/0/87.745/99.999 행 전체 컬럼과 기존 history version/checksum 보존, 기존 타입의 100 실패, V130/V131 적용 뒤 100 저장, precision6/scale3/nullable 유지. 재실행 0건 및 전체 행 불변.
- P1 초기 구축: 빈 DB부터 V131까지 migrate/validate 및 100 저장. V2/V56은 base 대비 diff 없음.
- N/A: HTTP/권한/외부 retry/새 동시성 정책은 제품 변경 없음. V56 이전 populated100 복구는 승인 범위 밖.
- QA 검산: 실제 normalizer/port/JDBC/Flyway를 사용하고 mock 없음. 성공만 보지 않고 도메인 값/오류 코드/전체 행/이력 assertion 확인. 기존 테스트로 matrix를 충족하므로 불필요한 테스트 중복 추가 없음.
- 실행 명령: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --rerun --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*BidNoticePersistenceAdapterTest' migrationTest --rerun --tests '*BidNoticeLowerBoundRateMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`. 두 테스트 task는 강제 재실행하고 dependency는 정상 증분 빌드 허용. 공통 lock 대기 중, 결과는 아직 미확정.
- Linear shared field notes API는 Tool not found로 조회 불가. 실제 이슈/계획/코드를 근거로 판단했다.

### Independent TEST 결과 및 self-audit — PASS
- 최초 sandbox 시도는 공통 lock 대기 후 Gradle wrapper cache 파일 접근 거부로 테스트 시작 전 종료했다. 제품 실패가 아닌 환경 실패로 분류하고 같은 공식 명령에 실행 권한을 보완했다. 코드/전역 Docker 설정/다른 프로세스/lock 변경 없음.
- 독립 재실행 BUILD SUCCESSFUL in 3m15s, test/migrationTest 2 task 실제 실행, dependency 7 task up-to-date. 새 XML timestamp는 2026-10-26T12:19:58Z~12:22:32Z로 구현 실행 결과와 구분했다.
- 실제 결과: normalizer 44건 + persistence 68건 + 함께 선택된 related persistence 5건 + architecture 19건 = test 136건, migrationTest 2건. 총 138건, failures/errors/skipped 전부 0. 주요 대상은 114건이며 추가 회귀 24건을 합계에 명시했다.
- PASS 계약/위험: matrix의 허용·거절/insert-update-read/null 제거/기존 전체 행과 history 보존/V129→V131/빈 DB/재실행 no-op를 실제 assertion과 실행 결과로 확인. V2/V56 및 parser production base diff 없음.
- PASS 테스트 무결성: SUT 실제 구현과 PostgreSQL16/Flyway 사용. JDBC와 domain 이중 수치 비교, 오류 코드·필드 비교, 행 전체 비교. 테스트 기대값 약화/skip/선택 누락 없음. 기존 테스트가 matrix를 충족하여 추가 테스트 변경 없음.
- PASS 범위: 이 TEST 채팅은 implementation_plan.md에 matrix/결과만 추가. 제품/테스트 파일은 구현 인계 상태 유지. primary checkout/다른 worktree/commit/push/PR/server/외부 상태 변경 없음. Linear In Progress 확인.
- PASS 실행 규칙: 지정 worktree/branch/base, test launcher/check/approval/edit guard, 공통 gradle-safe 잠금만 사용. git diff --check 성공(계획 파일의 기존 CRLF 저장 정책 안내만 있음).
- N/A HTTP/권한/신규 concurrency/retry: 해당 제품 변경 없음. 별도 테스트를 추가하지 않았다.
- 남은 공백: V56 이전 populated100 경로는 승인상 제외. 실제 대용량 DDL lock/rewrite 시간과 배포 검증은 미실행. 최신 dev 통합 후 회귀 및 전체 QC는 총괄 inspect 책임. 독립 REVIEW는 별도 채팅에서 수행해야 한다.
- inspect 명령: `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g` (필요 시 호출 단위 DOCKER_HOST 지정).
- Production finding 없음. 미해결 TEST FAIL 없음. 독립 TEST READY, REVIEW 인계 가능.

## Independent REVIEW — PASS (2026-10-26)

- 근거: Linear MAT-278 실제 계약, 승인 계획, base `98314a1ba31c0086a31b2cf44ddf2148b070afdd` 대비 tracked/untracked diff, 관련 production 경로, 독립 TEST assertion 및 XML을 직접 대조했다. 구현자의 self-audit를 독립 결론의 대체 근거로 사용하지 않았다.
- 결론: P0/P1 0건, 기타 actionable finding 0건. finding 처리표는 N/A(반영/거절 대상 없음). REVIEW PASS이며 inspect 인계 가능하다.

| 필수 관점 | 판정 및 검토 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS — `V131__widen_bid_notice_lower_bound_rate.sql:1-3`의 단일 ALTER가 NUMERIC(5,3)을 (6,3)으로 확대한다. parser의 `optionalPercentage` 범위/유효 scale 검사는 불변이고 adapter insert/update는 BigDecimal을 직접 전달한다. 생성 `BidNotices.kt:252`도 BigDecimal? / NUMERIC(6,3)이다. |
| code-refactoring-refactor-clean | PASS — 변경된 production Kotlin 타입/함수는 없으며 전체 타입 책임 재분류 대상은 N/A. 변경 SQL의 책임은 저장 폭 확대 하나이고, 정규화 정책은 기존 parser에 남는다. 주변 refactor나 새 결합 없음. |
| mate-conventions-check | PASS — 새 migration, jOOQ 경계, shared PostgreSQL fixture 및 migrationTest 순차 실행 규칙을 따른다. 10_code_comments 전체 검토: production 함수 계약/흐름 변경은 N/A, SQL 주석은 저장 폭의 이유를 소유 위치에서 설명한다. |
| api-design-principles | N/A — HTTP URI/DTO/오류/페이지 계약 변경 없음. |
| security-auditor | PASS — 권한/외부 호출/로그/비밀 노출 변화 없음. V2/V56 불변, backfill/이력 수정 없음. DB에는 0..100 CHECK가 없으며 NUMERIC(6,3) 자체가 입력 범위를 강제하지 않는다. 기존 parser 검증을 유지하고 새 CHECK를 추가하지 않는 승인 계약과 일치한다. |
| qa-test-reviewer | PASS — parser 허용/거절과 오류 필드, 실제 insert/update/read의 JDBC·domain 수치 비교, null 갱신, migration 전후 기존 컬럼 및 history version/checksum 비교, 빈 DB·재실행 assertion 확인. mock/skip/기대값 약화/coverage 설정 변경 없음. |

- done_when/risk_checks PASS: 0/99.999/100/후행0/null 저장 및 잘못된 범위·유효 소수4자리 거절을 보호한다. `BidNoticePersistenceAdapterTest.kt:98-131`, `NaraBidNoticeListDisplayMetadataNormalizerTest.kt:198-238`, `BidNoticeLowerBoundRateMigrationTest.kt:15-73`에서 경계값/왕복/정밀도/보존을 확인했다. 보존 검증은 synthetic fixture의 기존 모든 컬럼 비교이며, 실제 운영 데이터 전체를 조사했다는 뜻은 아니다.
- 독립 TEST 증거 재확인: XML timestamp 2026-10-26T12:19:58Z~12:22:32Z, normalizer44 + persistence68 + related5 + architecture19 + migration2 = 138건, failures/errors/skipped 모두 0. REVIEW에서 Gradle을 추가 실행하지 않았다. finding 수정이 없어 재실행할 focused validation도 없다.
- non_goals PASS: 과거 실패 재처리, 운영 배포, 권한 변경, 과거 migration 변경 없음. V56 이전 populated100 업그레이드는 명시적 지원 제외다. 이는 아래 성능 미측정과 다른 경계다.
- residual risk / inspect 인계: 실제 규모의 DDL lock/rewrite 비용과 배포 검증은 미측정이다. ALTER TYPE은 ACCESS EXCLUSIVE 잠금 영향을 고려해야 하며 무중단/무잠금으로 간주하지 않는다([PostgreSQL16 ALTER TABLE](https://www.postgresql.org/docs/16/sql-altertable.html)). application revert 시 widened schema를 남기고 100 저장 후 축소 migration은 하지 않는다. 최신 dev 통합과 child-only diff 확인, 전체 QC 및 Wiki Update Check는 총괄 inspect 책임이다.
- 실행/기록 경계: 최초 기록 시 총괄의 inspect 전환으로 guard가 거절하여 파일을 수정하지 않았다. 총괄의 명시적 재개 요청 후 review launcher/refresh-rules/check를 다시 실행하고 `mat278-review-record` 승인 label 및 edit guard를 통과했다. 이 후속 작업은 완료한 결론을 본 계획에 기록하는 데 한정했으며 코드 검토/Gradle을 반복하지 않았다. 제품·테스트 수정, commit/push/PR/서버접근/Linear 변경 없음. 총괄은 기록 완료 후 inspect를 재개한다.


## Inspect 후 좁은 ktlint 수정 시도 (2026-10-26)
- 총괄 지시 및 기존 일괄 승인 근거로 implement 재진입, strategy `mat278-approved-chain-format`, step `migration-chain-newlines`, guard edit 수행.
- 허용 범위: 신규 migration test의 52행 한 문장 줄바꿈과 이 기록만. 제품/기대값/전체 포맷 변경 금지, 주석/문자열 제외 Kotlin 토큰 동일성 요구.
- 1차: 체인과 괄호를 여러 줄로 분리. Kotlin token 및 비공백 byte 동일 PASS. 공식 `gradle-safe ktlintTestSourceSetCheck -Pkotlin.daemon.jvmargs=-Xmx4g` 실패: `standard:trailing-comma-on-call-site`가 마지막 인자 뒤 쉼표를 요구.
- 2차: 원래 괄호 위치를 유지하고 지적된 세 체인 위치만 줄바꿈. 비공백 byte 동일 PASS. 같은 공식 검사 실패: `multiline-expression-wrapping`과 `wrapping`이 여는 괄호 뒤/닫는 괄호 앞 줄바꿈을 요구.
- 결론: 현재 ktlint 규칙을 함께 만족하려면 줄바꿈 외에 후행 쉼표 1개가 필요하므로 엄격한 token 동일성 조건과 충돌. 재시도/제품 테스트 실행 중단, migration test는 시도 전 snapshot과 byte 단위 동일하게 복원. 제품/테스트 의미 변경 없음.
- 인계: 후행 쉼표 1개만 token 동일성의 예외로 허용할지 총괄 판단 필요. 이 fix는 미완료이고 ktlint PASS/step 완료/self-audit PASS로 보고하지 않음. commit/push/PR/외부 DB 작업 없음.


### 좁은 ktlint 수정 최종 완료
- 총괄 명시 지시로 ktlint가 요구하는 후행 쉼표 1개를 형식상 예외로 허용. 기존 토큰 동일성 조건의 형식 정규화 방식만 구체화했으며 제품/테스트 의미 범위는 동일하다.
- BidNoticeLowerBoundRateMigrationTest.kt 기존 52행 assertion을 52~57행으로 줄바꿈하고 마지막 인자 뒤 후행 쉼표 1개만 추가. 문자열/호출/순서/기대값/조건 동일.
- 검증 PASS: 추가된 쉼표가 정확히 1개임을 확인하고 그 위치의 쉼표만 제거한 뒤 기존 snapshot과 Kotlin token 목록 및 전체 비공백 byte가 동일함을 확인. 원문 문자열까지 동일하게 비교하는 더 강한 조건으로 통과.
- 공식 `.agents/bin/gradle-safe ktlintTestSourceSetCheck -Pkotlin.daemon.jvmargs=-Xmx4g` 최종 BUILD SUCCESSFUL (33s), exit 0. 전체 formatter 및 full test 재실행 없음. 결과 로그: /private/tmp/mat278-chain-ktlint.log.
- Self-audit: 승인 범위/유지보수/검증 무결성 PASS. 실제 동작·데이터 불변식·실패·의존·책임은 token 대조상 변화 없음으로 기존 audit 유지. production 함수/주석 변경 N/A. 미해결 FAIL 없음, 앞 절의 형식 제약 충돌은 해소됨. 부모의 독립 review 및 최종 검사에 인계 가능. commit/push/PR/외부 DB 실행 없음.


## V131 실제 production 정책 acceptance 준비 (2026-10-27)
- 최신 사용자 승인 및 총괄 명시 지시 적용: MAT-277 신구 동시 실행 호환 수정 후 독립 TEST/REVIEW와 277→278→279 dev 순서. 중단 배포 스크립트 설치와 main/운영 배포 금지. 위 2026-10-27 통합 계약이 이전 cutover prerequisite/과거 READY 기록보다 우선한다.
- 시작 시 dirty 두 파일(plan, BidNoticeLowerBoundRateMigrationTest.kt)을 보존해 이어 수정했다. 부모 RuntimeJdbcPreparedStatementPolicy/JdbcSchemaCompatibilityMigrationTest는 지정된 부모 worktree에서 읽기만 했고 복사하지 않았다.
- workflow implement/refresh/check, strategy `mat278-runtime-policy-acceptance`, step `finalize-baseline-policy-acceptance`, guard edit 수행. 이번 승인 단계의 결과는 테스트 소스 준비 및 정적 검산이며 Gradle 실행 단계가 아니다.
- baseline: NEVER + 실제 old MAT-277 두 projection을 각각 RC/RR에서 server prepare(기본 threshold 5, 6회 실행)까지 예열하고 실제 V131을 적용한다. 0A000과 cached-plan 메시지, 이어지는 25P02를 무조건 요구한다. 의도적 no-exception 최종 assertion 및 실패 시에만 검사하던 분기는 제거했다. 동일 PID/rollback 후 재조회/autocommit/새 연결 대조는 유지했다. baseline PASS는 재현 성공일 뿐 호환성 PASS가 아니다.
- 성공 경로: 단일 연결 HikariDataSource를 Spring AnnotationConfigApplicationContext Bean으로 등록하고 실제 부모 RuntimeJdbcPreparedStatementPolicy BeanPostProcessor가 초기화 전에 정책을 적용한다. 테스트의 driver.autosave setter/테스트 전용 autosave property는 없다. DataSourceTransactionManager + TransactionTemplate + DataSourceUtils로 Spring-bound connection을 사용하고 context/use와 releaseConnection으로 수명을 닫는다.
- 실제 이전 schema: reset V129 후 Flyway target 130.1을 적용·확인하고 그 시점 컬럼 순서로 old MAT-277 projection 2개를 고정한다. 후속 migrate target131은 정확히 1개를 요구한다. 보존 테스트의 V129→131 총 migration 기대는 V130/V130.1/V131의 3개로 갱신했고 history 버전 비교는 decimal 130.1에 안전한 numeric cast로 변경했다. 원래 행/값/checksum/빈DB assertion은 보존했다.
- 성공 acceptance: 두 projection × RC/RR readOnly에서 동일 physical PID·실제 server-prepared 예열·V131 후 100 조회·두 Spring transaction 정상 반환(commit)을 확인하도록 구성했다. RC/RR 일반 23505는 먼저 쓴 synthetic 업무 행을 가진 transaction 안에서 DDL 복구 후 발생시키고, 25P02 및 Spring 경계의 원인 SQLState 전파/전체 rollback/동일 PID 재사용을 요구한다.

### 준비 단계 정적 self-audit
| 항목 | 판정/근거 |
| --- | --- |
| 승인 계약 | PASS(정적) — baseline 실패와 실제 production 정책 성공을 서로 다른 assertion으로 분리. 기존 실패를 성공으로 숨기지 않음. |
| 범위 | PASS — 이번 편집은 두 허용 파일뿐. V131 SQL/parser/rate boundary/다른 worktree/부모 정책 소스 불변. |
| 책임 | PASS — 전역 autosave 설정은 부모 production Bean 소유, 이 테스트는 해당 Bean을 등록할 뿐 재구현하지 않음. |
| 의존 방향 | PASS(정적) — 테스트→production 정책 참조. 부모 통합 전 unresolved 의존을 테스트 내 복사로 우회하지 않음. |
| 데이터/불변식 | PASS(정적) — SQLState, 동일 PID, prepared 증거, 100 비교, 전체 rollback assertion 유지·명시. 원래 빈DB 테스트 동일 및 기존 보존 테스트의 count/cast 두 변경 외 동일성을 snapshot으로 확인. |
| 실패/수명 | PASS(정적) — Spring transaction이 checked SQLException을 감싼 원인까지 검사, 23505 후 정상 재사용 확인. pool/context와 연결 release 보유자 명확. |
| 실제 framework 계약 | 실행 보류 — 부모 소스의 Hikari BeanPostProcessor 및 Spring transaction 경로와 대조. 실제 compile/runtime 결과는 부모 최종 commit 통합 후 확인 필요. |
| 함수 주석 | N/A — production 함수 변경 없음. 테스트에 policy 초기화/DDL 잠금/old projection 소유 이유 주석 유지. |
| 유지보수 | PASS(정적) — schema 준비/old query/정책 context/transaction helper 분리, 공용 테스트 인프라 변경 없음. |
| 검증 무결성 | PASS(정적) — autosave 직접 주입 부재와 실제 policy 등록, SQLState/130.1 target을 검사. git diff --check 통과. Gradle/compile/ktlint는 명시 지시로 미실행. |
| 잔여 위험 | 명시 — 부모 최종 commit 및 V130.1/generated mapping 미통합 상태. 신규 acceptance compile/실행/ktlint PASS를 주장하지 않음. 기존 실행 결과는 현재 소스 결과가 아님. |

- 인계: 소스 준비 완료, 실행 gate 미완료. 부모 최종 commit 통합 후 총괄의 focused 실행 지시를 기다린다. 전역 정책의 최초/보충 연결 검증은 부모 책임이며 이 child의 한 연결 검증으로 대체하지 않는다.
- 금지 작업 준수: 이번 턴 Gradle/compile/stash/merge/commit/push/PR/서버/외부 DB/다른 채팅 메시지/Linear 변경 없음.


## Old NUMERIC(5,3) writer acceptance 준비 (2026-10-27)
- 총괄 추가 지시 및 기존 일괄 승인에 따라 허용 두 파일만 편집. strategy `mat278-old-typed-writer-evidence`, step `prepare-old-typed-dml-acceptance`, implement/refresh/check/guard 수행. 기존 dirty baseline/production policy acceptance를 보존했다.
- 공백 발견: 기존 V131 후 100 쓰기는 JdbcTemplate SQL 또는 새 generated field를 쓰는 경로였다. 구버전 NUMERIC(5,3) jOOQ field로 생성된 DML의 100 저장 증거로 간주할 수 없다.
- 소스 대조(현재 worktree만): BidNoticePersistenceAdapter.toInsertQuery는 insertInto/set(lowerBoundRate)/onConflict-doNothing, toUpdateQuery는 update/set(lowerBoundRate)/identity·active·bidType·sourceVersion freshness 조건을 사용한다. 하한율에 명시 cast는 없다. 실제 실행은 executeExactBatch의 `dsl.batch(List<Query>).execute()`이며 단일 Query.execute와 다른 overload다. 로컬 jOOQ 3.21.7 source의 BatchMultiple은 쿼리별 SQL render 뒤 addBatch(String) 경로를 사용하고 DefaultBigDecimalBinding은 setBigDecimal을 사용한다. 다중 쿼리 batch를 server-prepared DML이라고 주장하지 않는다. 최종 부모 통합 runtime 버전·설정은 후속 실행에서 확인해야 한다.
- 신규 최소 사례(INSERT/UPDATE × RC/RR): V130.1 실제 DB metadata에서 precision5/scale3을 읽고 검증, 그 DataType으로 기존 field를 coerce하여 SQL 명시 CAST 없이 옛 qualified name/BigDecimal 타입을 고정한다. INSERT와 UPDATE 각각의 Query parameter precision/scale도 5/3임을 검사하여 새 generated (6,3) param으로 대체되는 것을 차단한다.
- 같은 production policy Spring/Hikari 연결에서 옛 typed DML을 6회 실행해 server prepare 증거 확보 → commit → 실제 V131 → 같은 PID에서 같은 old typed Query.execute로 100.000 저장 → Spring commit 후 별도 JDBC 연결로 실제 값 비교. 별도로 production과 같은 List<Query> batch에서 100과 99.999를 쓰고 commit 후 각각의 실제 값을 비교한다. SQL 문자열 대소문자/공백 일치로 호환성을 판정하지 않는다.
- INSERT/UPDATE를 분리한 이유: jOOQ가 DML 문맥에 따라 bind/cast를 다르게 렌더링할 가능성을 DB 실행으로 잡는다. 수동 SQL/preparedStatement.setBigDecimal로 생성 쿼리를 대체하지 않으며, cast 결과가 100을 거절하면 이 acceptance는 실패해야 한다.
- 정확한 범위 한계: 전체 구버전 binary/adapter를 로드한 테스트가 아니다. 현재 worktree production DML의 하한율 관련 생성·충돌·갱신 형태와 실제 V130.1 metadata를 보존한 최소 fixture다. 주변 수십 컬럼, application orchestration, provenance 및 전체 구버전 바이너리 호환성까지 증명했다고 주장하지 않는다. 부모 최종 소스/설정 통합 및 독립 검토·실행이 필요하다.
- 정적 self-audit: 승인 범위 PASS(두 파일); 책임/의존 PASS(실제 부모 정책 사용, 제품 변경 없음); 데이터 PASS(정적: old field/param 고정 및 commit 뒤 값 assertion); 검증 무결성 PASS(기존 baseline·read·23505 기대 유지); 함수 주석 N/A(production 함수 변경 없음); 수명 PASS(기존 context/transaction/connection helper 사용). framework/runtime 결과는 미검증으로 보류, 전체 self-audit 실행 PASS를 주장하지 않는다.
- 이번 턴 Gradle/compile/Git 명령/서버/다른 worktree 접근/다른 채팅 메시지/외부 상태 변경 없음. 부모 통합 후 focused 실행 예정이며 이 기록은 테스트 준비의 근거다.

## 최종 MAT-277 통합 실행 재개 (2026-10-27)
- 실제 HEAD 082cb4ed297d577840b2ca30fd4dfcc035c305c8, parent/base 484c78d8fc315eef4db22f7ba204aa3bc6b57332 확인. 총괄이 rebase/복원한 두 파일은 manifest SHA256과 일치했다. 이 채팅은 stash/rebase/commit/push를 수행하지 않는다.
- 사용자 일괄 승인과 총괄 실행 지시를 근거로 strategy `mat278-final-parent-integration`, step `validate-integrated-acceptance` 승인 기록. 실제 부모 정책과 V130.1을 사용하여 기존 parser/persistence, baseline/정책 적용 read, 23505 rollback, old typed INSERT/UPDATE/batch를 집중 검증하고 self-audit를 갱신한다.
- Gradle은 호출 단위 DOCKER_HOST와 공식 gradle-safe, --max-workers=1 및 Kotlin heap 옵션만 사용한다. 실패 시 테스트 의미/기대 약화 없이 원인을 분류하고 승인된 5파일 안에서 수정한다. 전체 QC/독립 TEST/REVIEW/dev 배포 gate는 총괄 책임이다.


### 최종 통합 집중 실행 결과 — PASS (2026-10-27)
- 실제 기준은 HEAD `082cb4ed297d577840b2ca30fd4dfcc035c305c8`, parent `484c78d8fc315eef4db22f7ba204aa3bc6b57332`다. 이전 정적 준비/미통합 보류 기록을 본 실행 결과로 갱신한다. 이후 별도 코드 변경 시 재검증 필요.
- 최초 실행: compileKotlin/compileTestKotlin 성공. 일반 test 136건 PASS. migration 16건 중 old writer 4건은 fixture 공고번호가 VARCHAR(20)을 넘는 오류(22001)로 실패했다. V2 컬럼 정의와 실패 위치를 대조해 공고번호만 MAT278-PREP/BATCH/CONTROL/UPD-CONTROL로 축약했다. 하한율 값·타입·DML·assertion·schema는 변경하지 않았다.
- 두 번째 실행: migration 16건 모두 PASS. ktlint가 신규 migration test의 expression/chain 줄바꿈 세 곳을 지적했다. 비공백 byte 동일성 검사로 동작 토큰/문자열이 동일한 줄바꿈만 수정한 뒤 ktlint만 재검사했다.
- 최종 ktlintTestSourceSetCheck BUILD SUCCESSFUL (29s, exit0). 실제 test/migration 실행 후 마지막 변경은 위 공백 변경뿐이므로 불필요하게 전체 테스트를 반복하지 않았다. 실패한 build 명령 전체를 성공했다고 기록하지 않으며, 일반 test 성공 + migration 재실행 성공 + 최종 ktlint 성공을 각각 근거로 사용한다.
- 실행 명령 공통 prefix: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe`; 옵션 `--max-workers=1 -Pkotlin.daemon.jvmargs=-Xmx4g`.
  - 최초 task: `test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*BidNoticePersistenceAdapterTest' migrationTest --tests '*BidNoticeLowerBoundRateMigrationTest' ktlintTestSourceSetCheck`.
  - fixture 수정 후: `migrationTest --tests '*BidNoticeLowerBoundRateMigrationTest' ktlintTestSourceSetCheck`.
  - 공백 수정 후: `ktlintTestSourceSetCheck`.
- 최종 XML: normalizer44 + persistence68 + related5 + architecture19 = test136 (2026-10-27T10:38:57Z~10:39:36Z); migration16 (2026-10-27T10:41:10.675Z). 합계152, failures/errors/skipped 모두0. migration 구성은 보존/빈DB2 + NEVER baseline4 + production-policy read4 + 일반23505 rollback2 + old typed writer4.
- 실제 엔진: PostgreSQL16/pgJDBC42.7.10 assertion 통과, 실제 jOOQ runtime `3.19.32`(실행 stack/version 증거). 이전 준비 단계의 3.21.7 캐시 source 참조는 runtime 증거가 아니며 최종 판정은 이번 3.19.32 실행에 근거한다.
- 실제 입증: V130.1에서 예열한 두 old MAT-277 projection의 NEVER는 0A000→25P02 대조군을 재현. 실제 부모 BeanPostProcessor가 적용된 Hikari/Spring DataSource는 같은 PID/prepareThreshold5/server-prepared 상태에서 V131 이후 RC/RR readOnly 조회 및 commit 성공. 일반23505를 숨기지 않고 25P02와 Spring 경계의 원인 오류 전파/선행 쓰기 전체 rollback/동일 PID 재사용 확인.
- old writer 실제 입증: V130.1 metadata precision5/scale3 및 Query parameter5/3 확인 후 같은 field와 PID의 prepared INSERT/UPDATE에서 V131 이후100.000 저장·commit·별도 연결 조회 성공. production과 같은 List<Query> batch에서100/99.999 각각 commit 뒤 수치 보존. 이 테스트는 SQL 공백/대소문자 assertion을 사용하지 않는다.
- 로그: /private/tmp/mat278-integrated-focused.log (최초 fixture 실패 포함), /private/tmp/mat278-integrated-recheck.log (migration 성공/ktlint 실패 포함), /private/tmp/mat278-integrated-ktlint.log (최종 ktlint 성공).

### 최종 통합 implementation self-audit
| Area | 결과 및 근거 |
| --- | --- |
| Approved contract | PASS — V131 저장 폭 확대와 입력 정책 유지, 최신 승인 신구 호환성 acceptance152건 통과. 중단 배포 설치/운영 변경 없음. |
| Scope | PASS — parent 대비 child-only 경로는 plan/V131/승인 테스트3개로 5개 allowlist에 일치. 이번 실행 수정은 plan과 migration test뿐. 부모 정책과 V2/V56/V130/V130.1 이력 변경 없음. |
| Responsibilities | PASS — autosave는 통합된 부모 production BeanPostProcessor 소유. 테스트에서 setter/property로 성공을 주입하지 않음. |
| Dependency direction | PASS — 테스트가 production policy를 사용하며 새 제품 의존/계층 변경 없음. 컴파일로 통합 dependency 확인. |
| Data and invariants | PASS — 기존 parser 범위·null·소수점, 실제 rate 왕복/이력 보존과 old field5/3의 INSERT/UPDATE/batch100 무손실 commit 확인. |
| Failure and lifecycle | PASS — baseline SQLState 및 실제 정책의 cached-plan 복구와 일반23505 전파/전체 rollback을 분리. Spring/context/connection 수명 종료, 동일 PID 증거로 연결 교체 은폐 없음. |
| External/framework contract | PASS — 실제 PostgreSQL/pgJDBC/jOOQ 및 Hikari/Spring BPP/transaction 경로로 실행. 단일 prepared와 production List<Query> batch를 별도로 검증. |
| Function documentation | N/A(production 함수) — 이번 child의 production 함수 추가/변경 없음. V131 SQL 이유 주석 PASS, 테스트 정책·old projection·최소 DML 한계 주석 유지. |
| Maintainability | PASS — 데이터 준비/old query/old DML/policy context/transaction helper 분리. fixture 길이와 공백만 복구 수정, 주변 제품 refactor 없음. |
| Validation integrity | PASS — test136/migration16 0fail/error/skip, 최종 ktlint PASS. 기대 완화/엔진 변경/테스트 생략 없음. baseline 예상 실패는 재현 증거로만 분류. |
| Residual risk | PASS(명시) — 전체 old binary/adapter를 실행한 것은 아니다. current final-parent 쿼리 형태+V130.1 metadata 기반 최소 old typed DML 검증이며 주변 모든 컬럼/orchestration까지 증명하지 않는다. 대용량 DDL lock 시간, 배포/전체 QC, 독립 TEST/REVIEW는 총괄 gate에 남는다. V56 이전 populated100 업그레이드는 기존 승인상 제외. |

- 최종 SHA256: migration test `e8ed42463fd5b83cc84a1889ed0783de881c3351a5604a141b079b5bac0a9396`; V131 `6328e68e8372947d70988a7e99c5d3d5d7af0d36b921bcda885d54477a9ffc1b`; inherited policy `15869dec26df534629545bb8765fb4b87efd20c80c8e4a73819585d01fd81d63`.
- implement 인계 READY, 미해결 FAIL 없음. 독립 TEST/REVIEW 및 full QC/배포 완료를 의미하지 않는다. own stash 보존, commit/push/PR/서버/다른worktree/state/외부 상태 변경 없음.


## 최종 부모 통합본 독립 TEST matrix (2026-10-27)
- 기준 HEAD `082cb4ed297d577840b2ca30fd4dfcc035c305c8`, 실제 parent `484c78d8fc315eef4db22f7ba204aa3bc6b57332`. 현재 작업 사본의 migration test를 포함한 child-only 5경로를 조사했다. 시작 시 plan/migration test dirty는 인계 변경으로 보존한다.
- 최신 사용자 승인/총괄 지시로 matrix `mat278-final-parent-independent` 승인. test launcher/refresh/check/guard 완료. unit-testing-test-generate 및 qa-test-reviewer로 실제 테스트와 부모 제품 경계를 직접 대조했다.

| 위험 | 독립 matrix 및 evidence 요구 |
| --- | --- |
| P1 입력/왕복 | 문자열·숫자 0/99.999/100/후행0/null 허용, 음수/100초과/유효4자리 거절과 코드·필드 확인. 실제 adapter insert/update 뒤 JDBC와 domain 값 비교. |
| P1 이전 행/이력 | V129 모든 기존 행/컬럼/null 및 checksum 보존, V130/V130.1/V131 3개 적용, 빈DB/validate/재실행0건 확인. |
| P1 cached plan control | V130.1 projection2 × RC/RR, NEVER/threshold5/서버 준비문 예열, V131 후 0A000→25P02 및 rollback/새연결/autocommit 대조. 이 4건의 PASS는 실패 재현 성공이며 호환 성공이 아니다. |
| P1 실제 정책 read | 부모 RuntimeJdbcPreparedStatementPolicy를 실제 Spring BPP로 등록한 Hikari, Spring transaction/connection binding, 동일 PID/prepare 증거, actual130.1→131 후100 조회 및 commit. projection2 × RC/RR 4건. |
| P1 업무 원자성 | 선행 쓰기→DDL→읽기 복구→원래23505/25P02→Spring 경계23505 원인 전파→전체 rollback/동일 PID 재사용. RC/RR 2건. |
| P1 old typed write | 실제 V130.1 metadata/field/parameter NUMERIC5,3 고정. INSERT/UPDATE × RC/RR에서 prepared 직접 실행과 production List<Query> batch를 별도 검증,100/99.999 commit 후 별도 연결 값 확인. |
| N/A | 신규 HTTP/권한/retry 변경 없음. 전체 old binary/adapter 또는 보충 pool 연결 검증으로 확대 해석하지 않는다. |

- QA 정적 검산: readRate는 매회 prepared statement를 닫고 server-prepared count를 검사. policy 직접 주입 없음. warm transaction 종료 후 별도 Flyway migration 및 같은 PID 재사용, commit 뒤 별도 JDBC 조회, 기본 실패의 무조건 assertion을 확인했다. old typed DML은 실제 최소 생성/binding 경계이며 provenance/전체 orchestration 검증을 대체하지 않는다. 추가 테스트 보강을 요구하는 결함은 정적 검토에서 발견하지 못했다.
- 실행 전 migration test SHA256 `e8ed42463fd5b83cc84a1889ed0783de881c3351a5604a141b079b5bac0a9396`로 인계 해시 일치. V131 `6328e68e8372947d70988a7e99c5d3d5d7af0d36b921bcda885d54477a9ffc1b`, 부모 정책 `15869dec26df534629545bb8765fb4b87efd20c80c8e4a73819585d01fd81d63`.
- 부모 정책/V130/V130.1은 git clean-filter를 적용한 repository blob 비교로 parent와 동일. raw checkout CRLF와 git LF 차이는 제품 변경이 아니다.
- 독립 실행 명령: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --rerun --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*BidNoticePersistenceAdapterTest' migrationTest --rerun --tests '*BidNoticeLowerBoundRateMigrationTest' --max-workers=1 -Pkotlin.daemon.jvmargs=-Xmx4g`.
- 두 test task를 강제 실행해 기존 XML/UP-TO-DATE를 새 성공으로 재사용하지 않는다. 현재 실행 중이며 최종 결과는 다음 기록에서 확정한다.


### 최종 부모 통합본 독립 TEST 결과 — PASS (2026-10-27)
- 위 독립 명령 BUILD SUCCESSFUL in 1m25s, exit0. 실제 test/migrationTest 실행 완료. 3 executed task는 compileTestKotlin/test/migrationTest이며 dependency 6개는 증분 결과를 사용했다.
- 새 XML: test136 = normalizer44 + persistence68 + related5 + architecture19 (2026-10-27T10:46:10Z~10:46:39Z), migration16 (2026-10-27T10:46:58.304Z). 합계152, failures/errors/skipped 모두0. 이전 구현 XML과 생성 시각을 구분했다.
- migration16 = 보존/빈DB2 + NEVER 재현 control4 + 실제 production policy Spring read4 + 일반23505 rollback2 + old typed writer4. NEVER의0A000→25P02 assertion PASS를 정책 호환 성공으로 합산 해석하지 않는다.
- PASS 입력/데이터: 기존 parser 허용·거절 및 최신 update/null 왕복, V129 기존 전체 행과 이력, 실제130.1→131/빈DB/재실행 검증. old5,3 typed field/parameter를 쓰는 prepared INSERT/UPDATE 및 실제 List<Query> batch에서100/99.999를 commit 뒤 별도 연결로 확인.
- PASS 정책/transaction: 실제 부모 BPP가 적용한 Hikari/Spring transaction에서 threshold5/server prepare/동일PID와 RC/RR/readOnly를 확인. DDL 뒤 조회/commit 정상. 일반23505는 Spring 경계까지 원인 유지,25P02와 선행 쓰기 전체 rollback 및 동일연결 재사용 확인.
- PASS 원래 source 동일성: 이 독립 TEST는 테스트/제품 소스를 한 바이트도 편집하지 않았다. migration test 실행 전후 SHA256 `e8ed42463fd5b83cc84a1889ed0783de881c3351a5604a141b079b5bac0a9396` 동일. V131 `6328e68e8372947d70988a7e99c5d3d5d7af0d36b921bcda885d54477a9ffc1b`, inherited policy `15869dec26df534629545bb8765fb4b87efd20c80c8e4a73819585d01fd81d63`도 동일. 부모V130/V130.1/policy repository blob 동일 유지.
- QA/self-audit PASS: 승인 matrix/범위/실제 DB와 framework/오류 전파/소스 동일성/실행 무결성 대조 완료. 추가 actionable finding 없음, 테스트 보강이나 제품 결함수정 없음. git diff --check 및 workflow check PASS. 이번 채팅 변경은 이 계획의 독립 matrix/결과 기록뿐이다.
- 한계: 전체 old binary/전체 adapter orchestration/provenance 검증 아님. old typed DML은 하한율 관련 최소 fixture이며 단일 prepared와 batch 실행을 구분한다. 부모 pool 보충 연결 정책 검증을 이 child로 대체하지 않는다. 대용량 DDL lock 시간/실제 배포/운영 검증은 수행하지 않았다. V56 이전 populated100 경로는 승인상 제외.
- ktlint는 이 독립 TEST에서 재실행하지 않았다(테스트 소스 변경 없음); 구현자의 ktlint PASS를 독립 실행 결과로 주장하지 않는다. 전체 QC는 총괄의 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`와 별도 REVIEW/CI/순차dev gate에 남긴다.
- TEST READY. 미해결 FAIL 없음. 다른worktree/외부DB/서버 접근, commit/push/PR/merge, Linear 외부 변경 없음.


## 최종 부모 통합본 독립 REVIEW — PASS (2026-10-27)

- 기준: HEAD `082cb4ed297d577840b2ca30fd4dfcc035c305c8`, parent `484c78d8fc315eef4db22f7ba204aa3bc6b57332`와 인계된 미커밋 migration test. Linear MAT-278 실제 계약/In Progress, 최신 승인 계획, 부모 대비 실제 diff, 관련 부모 코드, 실행 XML/로그를 직접 읽고 독립 판단했다. 과거 138건 리뷰를 현재 통합본의 검증으로 대체하지 않았다.
- P0=0 / P1=0 / P2=0 / P3=0. actionable finding 없음. 반영/거절 처리표 N/A(수정 권고 대상 없음). REVIEW PASS, 총괄 inspect 인계 가능.

| 필수 Skill 관점 | 독립 결론과 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS — child 제품 diff는 V131 단일 NUMERIC(6,3) 확대뿐. 생성 BidNotices.kt:254의 BigDecimal?/NUMERIC(6,3), parser optionalPercentage의 0..100 및 stripTrailingZeros scale<=3, adapter 직접 binding 유지 확인. 부모의 실제 RuntimeJdbcPreparedStatementPolicy가 초기 Hikari 설정에 conservative를 넣고 child fixture가 이 BPP를 직접 등록함을 확인. |
| code-refactoring-refactor-clean | PASS — child에서 변경된 production Kotlin 타입/함수는 공집합이므로 타입 전체 책임 재분류 N/A. SQL은 저장 폭, 부모 BPP는 연결 정책, parser는 입력 정책을 각각 소유한다. 테스트의 schema 준비/old read projection/old typed DML/policy context/transaction/관측 assertion 경계가 분리되어 있다. |
| mate-conventions-check | PASS — 기존 migration 불변 및 새 V131, shared migration PostgreSQL·순차 migrationTest, Spring DataSourceUtils get/release와 context/statement/connection 종료를 확인. 10_code_comments 기준 새 production 함수 계약/흐름 N/A, SQL 이유 주석 PASS. 테스트 수명/정책을 제품에 복제하지 않음. |
| api-design-principles | N/A — HTTP URI/DTO/오류 계약 변경 없음. |
| security-auditor | PASS — 입력 정책/권한/비밀/외부 호출 변경 없음, synthetic fixture와 bind 사용. DB 자체의 0..100 CHECK는 추가하지 않는 승인 계약 유지. 23505를 복구 성공으로 삼키지 않으며 원인 전파 및 선행 쓰기 전체 rollback을 검증. V2/V56/V130/V130.1/부모 정책 blob이 parent와 동일함을 직접 비교. |
| qa-test-reviewer | PASS — 실제 PostgreSQL16/pgJDBC42.7.10, 부모 BPP/Hikari/Spring transaction과 jOOQ DML을 사용. 숫자·오류·PID·server prepare·commit 이후 별도 연결 관측을 확인. control 실패와 호환 성공 분리, 모의 성공/skip/기대 완화 없음. |

### 호환성과 검증 무결성 근거
- `BidNoticeLowerBoundRateMigrationTest.kt:96`: NEVER control은 projection2 × RC/RR 4건. V130.1에서 6회 예열, prepareThreshold5 및 pg_prepared_statements 증거, V131 뒤 0A000과 25P02, rollback/새 연결/autocommit 비교를 요구한다. 이 PASS는 실패 재현 성공이며 구버전 호환 성공이 아니다.
- 같은 파일 `:148`, `:384`, `:425`, `:521`: production 정책 read4건은 실제 BPP를 적용한 pool의 같은 PID, 실제 server prepare, RC/RR/readOnly를 확인하고 V131 뒤 100 조회와 Spring transaction 정상 반환을 요구한다. 예열 transaction을 종료한 후 DDL을 적용하며, 새 연결로 교체해 실패를 숨기지 않는다. projection/join/bind 형태는 현재 부모의 findByBidNtceNoAndBidNtceOrd 및 findDetail/readFields와 대조했다.
- 같은 파일 `:174`: 일반23505 rollback2건은 별도 synthetic 업무 테이블의 선행 쓰기 후 DDL/조회 복구를 수행하고, 중복 오류23505와 이후25P02, Spring 경계의 원인23505, 전체 rollback 및 같은 PID 재사용을 확인한다. DDL 대상 테이블의 잠금과 선행 쓰기가 충돌하지 않도록 분리한 이유도 타당하다.
- 같은 파일 `:224`, `:300`, `:333`, `:339`: 실제 V130.1 metadata5,3과 old field/Query parameter5,3을 고정한다. INSERT/UPDATE × RC/RR에서 prepared 예열 후 같은 PID로 100.000 쓰기, commit 후 독립 JDBC 조회를 요구한다. production executeExactBatch와 동일한 List<Query> batch overload로 100/99.999를 별도 검증한다. 단일 prepared DML과 다중 쿼리 batch를 동일한 서버 준비문 경로라고 주장하지 않는다. 실제 adapter의 insert/onConflict 및 update identity/active/type/freshness 조건과 대조했다.
- 같은 파일 `:42`, `:75`: V129→V130/V130.1/V131 3개 적용, 기존 행의 모든 기존 컬럼과 version/checksum 비교, 빈DB 및 재실행0건 확인. history의 numeric cast는 130.1을 안전하게 다루며 보존 assertion을 약화하지 않는다. 보존 검증 범위는 synthetic fixture이며 운영 데이터 전수 검증은 아니다.
- 기존 parser/persistence 테스트 diff의 허용·거절·null 제거·JDBC/domain 수치 비교를 재확인했다. child 고유 경로는 plan/V131/테스트3개로 허용5파일에 일치한다.
- 최신 독립 XML 직접 집계: normalizer44 + persistence68 + related5 + architecture19 = test136, migration16, 합계152; failures/errors/skipped 전부0. XML 시각 2026-10-27T10:46:10Z~10:46:58Z. `/private/tmp/mat278-final-independent-test.log`에서 test와 migrationTest 실제 실행 및 BUILD SUCCESSFUL in 1m25s 확인. `/private/tmp/mat278-integrated-ktlint.log`의 최종 ktlint BUILD SUCCESSFUL in 29s도 확인했다. 이 REVIEW는 Gradle을 재실행하지 않았다.
- migration test SHA256 `e8ed42463fd5b83cc84a1889ed0783de881c3351a5604a141b079b5bac0a9396` 인계/실행본과 일치. generated mapping을 수동 편집하지 않았으며 부모 policy/V2/V56/V130/V130.1은 clean-filter 적용 blob으로 parent와 동일했다.

### 잔여 제약과 inspect 인계
- READ/WRITE 호환성 결론은 정책을 배포한 최종 MAT-277 기반과 V130.1→V131에 한정한다. **277 정책 배포 → 278 → 279 순차 조건을 유지한다.** 어떤 old version이든 최종279를 한 번 배포하면 안전하다는 결론은 내리지 않는다.
- 전체 old binary/전체 adapter/orchestration/provenance를 실행한 테스트가 아니다. old typed DML은 하한율 관련 최소 fixture이고 read는 부모 projection 재현이다. pool 보충 연결 검증은 부모 소유이며 이 child의 단일 연결 사례로 대체하지 않는다.
- V56 이전 populated100 업그레이드는 승인상 지원 제외. 실제 대용량 DDL lock/rewrite 비용·배포 검증은 미측정이다. application revert 시 확대 스키마를 유지한다. 중단 배포 스크립트 설치/main·운영 배포는 금지 범위다.
- 총괄은 최종 전체 QC/CI 및 순차 dev 배포 gate를 수행한다. 현재 REVIEW PASS를 full QC/배포 완료로 해석하지 않는다. 장기 문서 최종 판정은 inspect가 소유한다.
- 실행 범위: review launcher/refresh/check 및 기존 승인에 따른 `mat278-final-parent-review-record` label/guard를 통과해 이 계획만 기록했다. 제품·테스트·부모정책·기존이력·다른worktree·서버·Git 상태·Linear 외부 변경 없음. 새로운 finding 수정 단계는 필요하지 않다.
