---
status: approved
readiness: ready
active_track: MAT-279-purchase-item-spec-text
linear_issue: MAT-279
repository: mate-backend
parent_issue: MAT-276
---

# MAT-279 — backend: 긴 구매품목 규격 무손실 저장

## 승인과 실행 경계
2026-10-26 사용자 승인(MAT-276 및 총괄 전달): 세 수정의 설계 확정→구현→독립 테스트·리뷰→commit·PR·dev 병합까지 단계별 재승인 없이 진행한다. dev 테스트환경 자동 배포 포함, main·운영 배포 제외. 범위 밖 변경은 이 승인에 포함하지 않는다. 이 채팅은 design만 수행했다. 제품 코드/테스트/commit/push/PR/병합은 수행하지 않았다.
이 계획은 위 승인 안의 세부 설계로 approved/ready다. 구현 채팅은 workflow implement 시작 후 전략·step 기록을 승인 근거와 연결하고 각 step 검증/완료 및 self-audit를 생략하지 않는다.

- worktree: /Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat279
- branch: codex/MAT-279-purchase-item-spec-text
- 최초 설계 조사 base: f3e8f8d55a4827230269d5a0e5f6da195deebd2d (origin/dev)
- 병렬 구현 시작 HEAD/base: 98314a1ba31c0086a31b2cf44ddf2148b070afdd (MAT-277 PR123, 아직 dev 미병합)
- 현재 로컬 통합 HEAD/base (2026-10-27): `26944637e911247d782327c42dbe46472ccf5d01` (MAT-278). V130+V131 포함을 확인했다. 실제 dev 병합은 아직이며 순서는 MAT-277→278→279다. 아래 2026-10-26 검증 기록은 통합 전 V130→V132 결과이고, 현재 기반의 V131→V132 집중 검증과 inspect full QC는 미실행이다.
- migration 예약: V132__purchase_item_specification_text.sql; V130(MAT-277)→V131(MAT-278)→V132(MAT-279) 순서로 dev 병합.
- 기능 dependency 없음. 2026-10-26 총괄의 승인 범위 내 실행순서 조정에 따라, MAT-278과 MAT-279는 MAT-277 코드 기반의 별도 worktree에서 병행 구현·독립 검증할 수 있다. 실제 미병합 branch 동시 작업을 위한 분리다.
- PR 생성·dev 병합·테스트서버 배포는 MAT-277→MAT-278→MAT-279 순서를 유지한다. 구현 READY는 PR/병합/배포 gate 통과를 의미하지 않는다.
- 각 child PR 전에 앞 child가 반영된 최신 dev를 통합하고 실제 base SHA, 해당 child만의 diff 범위와 필요한 회귀 검증을 다시 확인한다. MAT-279는 MAT-278의 V131도 통합한 상태에서 migration 및 필요한 회귀를 재검증해야 한다.
- V131은 MAT-278, V132는 MAT-279로 고정한다. MAT-254의 V133은 그 뒤 예약이며, 번호를 임의 변경하거나 먼저 적용하지 않는다.
- MAT-277 PR123은 신구 writer 혼재 위험으로 테스트 전용 Infra 보완의 구현·독립 검증·실제 설치 완료까지 dev 병합 보류 상태다. Infra 보완은 사용자가 별도 승인한 다른 작업이며, 이 Backend child의 허용 파일이나 기능 범위를 넓히지 않는다.
- primary SES 및 MAT-277 worktree의 파일·계획·workflow state는 수정하지 않는다. 이 worktree의 root implementation_plan.md만 해당 child 계획으로 활성화했다. 다른 child 계획과 MAT-277 변경을 현재 child PR의 고유 변경으로 포함하지 않는다.
- Gradle은 여러 worktree에서도 공통 gradle-safe로 직렬 실행한다. 계획 활성화 시점에는 MAT-254 QC가 실행 중이므로 빌드·테스트를 실행하지 않는다. 구현 검증 시에도 공통 lock을 기다리며 다른 작업의 process/container를 건드리지 않는다.

## 실제 Linear 계약과 대조
범위 원천은 [MAT-279](https://linear.app/mate-pjt/issue/MAT-279) 및 parent다. 이 문서는 내부 파일·명령 세부사항을 위임받은 실행 계약이다. 외부 이슈에는 기능·진행 요약만 남기라는 사용자 지침에 따라 내부 상세 정보는 여기만 기록한다.

| 실제 이슈 항목 | 로컬 구체화 |
| --- | --- |
| goal / done_when | 아래 저장 계약을 만족하고 독립 test/review 통과 |
| non_goals | 과거 실패 재처리·대량 재수집, DB 초기화·이력 삭제, 업종보류 18개 정상정책 변경, 권한/운영설정, main/운영배포, API/Frontend 변경 제외 |
| allowed_files | 아래 파일 allowlist로 한정 |
| risk_checks | 아래 경계/왕복/보존 검증 |
| validation_commands | 공식 gradle-safe 집중 검증 및 inspect full QC |
| dependency | 기능상 독립, migration 및 dev 병합은 MAT-277→278→279 |

## 저장 계약과 책임
새 migration 하나에서 bid_notice_purchase_item_staging_rows.specification과 bid_notice_purchase_items.specification을 VARCHAR(2000)에서 TEXT로 원자적 변경. parser의 기존 trim/빈값→null, 표시 요약 정책은 유지한다. 무손실은 기존 정규화 이후 문자열 전체 저장을 뜻하며 원래 JSON은 source payload에 보존된다. String mapper는 변경 필요 없음.

기존 parser와 staging/final persistence String mapping은 그대로 사용할 수 있다. application transaction/target publication/동일 내용 비교 및 조회 표시 정책은 변경하지 않는다.

## 허용 파일
- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V132__purchase_item_specification_text.sql`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/purchaseitem/parser/NaraBidNoticePurchaseItemPayloadParserTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemPostgresContractTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemSpecificationMigrationTest.kt`

해당 이슈 계획 파일 자체의 수정은 허용한다. jOOQ 생성물은 기존 build 경로에서만 생성하고 수동 편집/별도 커밋하지 않는다. 테스트 supporting fixture가 반드시 필요하면 위 경로의 테스트 안에 synthetic 데이터로 작성한다. 광범위 format이나 주변 코드 정리는 제외한다.

## Coding steps
1. 새 migration만 추가해 저장 타입을 확장하고 기존 이력 및 데이터 보존을 확인한다.
2. 집중 경계/실제 PostgreSQL 회귀 테스트를 구현·실행하고 지원 업그레이드 경로를 검증한다.
3. migration 주석과 generated mapping 호환을 확인하고 implementation self-audit PASS/FAIL/N/A를 작성한다.
각 step의 상세 전략·focused validation·완료 기록을 남긴 뒤 다음 step으로 간다. 테스트 채팅은 구현자의 설명과 별개로 diff를 분석하여 자체 matrix를 작성한다.

## 위험과 검증
synthetic 2000/2001/2791 및 긴 다국어 문자열 parser→staging→final→query 전체 내용 일치. update/재처리 동일성, 기존 값/null 보존, 두 테이블 변경 누락 방지. 실제 외부 원문 fixture 금지. TEXT는 무한 크기 보장이 아니며 기존 payload 제한 유지.

집중 명령(repository root에서 실행):
```bash
.agents/bin/gradle-safe test --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest'
.agents/bin/gradle-safe migrationTest --tests '*BidNoticePurchaseItemSpecificationMigrationTest'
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

## Implement 실행 기록
- 전체 전략 mat279-spec-text 및 step widen-specification: 2026-10-26 전달된 사용자 일괄 승인에 근거해 승인 기록. 코드 적용 주체는 이 implement 채팅이다.
- Step 1: V132의 두 ALTER로 타입만 확장한다. VARCHAR 상한 증가는 또 다른 길이 실패를 남기므로 승인된 TEXT를 사용한다. 기존 parser/mapper/transaction 및 표시 정책은 변경하지 않는다. 집중 검증은 기존 PurchaseItemPostgresContractTest다.

- 총괄 조정 승인: 공통 잠금 대기 중 step 1을 정적 검증으로 완료하고 step 2 테스트 구현을 진행한다. 기존 migration의 tracked diff 없음, V132 두 ALTER 외 변경 없음, 기존 staging/final/query String 매핑 호환을 확인했다. 실제 DB 실행은 아직 대기 중이며 통과로 간주하지 않는다. 대기 wrapper/process는 보존한다.
- Step 2 specification-contract-tests: 승인된 테스트 3개 파일에서 parser 경계/정규화, DB 저장·재처리·갱신·조회, 기존 행/null migration 보존을 검증한다. 사용자 일괄 승인과 총괄 실행 조정에 근거해 진행한다.

- Step 2 완료: parser 5건, PurchaseItemPostgresContractTest 24건, SpecificationMigrationTest 1건 모두 PASS(실패/오류/skip 0). 변경 테스트 3개 파일 ktlint PASS. 실제 Gradle BUILD SUCCESSFUL 5m 57s.
- 환경 복구: 처음 두 sandbox 실행은 Gradle 배포 캐시 접근 거절로 JVM 진입 전 종료. escalated 첫 실행은 Docker 자동 탐지 실패로 jOOQ 생성 전 종료. Docker context/server read-only 점검 결과 OrbStack 정상 응답을 확인해 DOCKER_HOST를 현 context socket으로 지정했고 같은 gradle-safe 집중 검증이 통과했다. 코드 실패 회차는 없으며 다른 owner/process/container는 조작하지 않았다.
- 실제 성공 명령: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe --init-script /private/tmp/mat279-focused-format.gradle runKtlintCheckOverTestSourceSet test --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest' migrationTest --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`. 임시 init script는 허용된 테스트 3개 파일만 ktlint 대상으로 한정하며 테스트 task/filter/기대값은 변경하지 않는다. 사전 format 실행도 같은 3개 파일에만 적용했다.
- Step 3 final-self-audit: 일괄 승인 근거로 최종 diff/생성 매핑/주석과 승인 계약을 대조하고 이 계획에 기록한다. 제품 추가 변경 없음. 집중 검증은 위 성공 결과와 generated String? 필드 확인, git diff --check를 근거로 사용한다.

## Implementation self-audit (2026-10-26)

이 2026-10-26 판정 범위는 당시 MAT-277 기반의 MAT-279 제품 구현과 집중 검증이다. Linear done_when의 독립 TEST/REVIEW, inspect full QC 및 앞 child 통합은 후속 workflow gate이며 완료로 주장하지 않는다.

| Area | 판정 | 실제 근거 |
| --- | --- | --- |
| Approved contract | PASS | V132가 staging/final specification을 모두 TEXT로 변경한다. parser 5건, 실제 저장·조회 계약 24건, migration 보존 1건 통과. 정규화 이후 전체 내용과 갱신·재처리 보존을 확인했다. |
| Scope | PASS | 변경은 승인 allowlist의 계획, V132, 테스트 3개뿐. 기존 migration 130개 내용 변경 0개. 다른 child/worktree/권한/API/화면/과거 실패 재처리 변경 없음. root 계획은 design에서 이미 활성화된 MAT-279 계획을 유지하고 실행 근거만 추가했다. |
| Responsibilities | PASS | 제품 변경은 SQL 저장 타입 확장만이다. parser의 정규화, adapter의 저장, query 표시 책임을 기존 소유 위치에 유지한다. |
| Dependency direction | PASS | 제품 Kotlin/import/dependency 변경 없음. 생성 jOOQ는 build 경로에만 존재한다. |
| Data and invariants | PASS | 두 열의 nullable 유지. migration 전후 null/빈 문자열/일반/2000자 행 전체 일치. 신규 2000/2001/2791자·다국어의 staging 및 final query 전체 일치, 두 번 finalize/complete 및 최신 값 갱신 후 중복 없음. |
| Failure and lifecycle | PASS | 단일 Flyway transactional migration에 두 ALTER만 존재. 애플리케이션 transaction/claim/token/retry/lifecycle 변경 없음. 기존 24건 PostgreSQL 계약 통과. DDL lock 실서비스 부하 평가는 후속 inspect 범위로 남긴다. |
| External and framework contract | PASS | 실제 PostgreSQL에서 VARCHAR→TEXT, 재실행 0 migrations 및 데이터 보존 확인. jOOQ 재생성의 두 SPECIFICATION 필드는 String? / SQLDataType.CLOB이며 제품·테스트 컴파일과 실제 adapter 왕복 통과. |
| Function documentation | PASS / N/A | V132 SQL 주석은 타입 확장의 이유와 두 저장 열의 범위를 설명한다. 새로 만들거나 의미를 바꾼 production 함수 목록은 공집합: 제품 Kotlin 함수 무변경. comment-function-contract, comment-rule-ownership, comment-flow, comment-audit 전체를 확인했으며 함수별 KDoc 추가 대상은 N/A다. |
| Maintainability | PASS | 표준 Flyway 파일과 기존 parser/DB 테스트 클래스 및 공용 migration snapshot 패턴을 사용했다. 임의 컨테이너/새 추상화/생성물 수동 편집 없음. |
| Validation integrity | PASS | 실 DB 및 실제 parser·sourcePort·collection completion·queryPort 사용. 기존 기대값/검증 설정은 약화하지 않았다. XML 결과 30 tests, 0 failures/errors/skipped; BUILD SUCCESSFUL, scoped ktlint 및 git diff --check PASS. |
| Residual risk | PASS (명시) | 이번 실제 upgrade 경로는 V130→V132. V131 통합 후 V131→V132 재검증 필수. 독립 TEST/REVIEW와 inspect full QC 미실행. 운영 적용 승인 없음. TEXT는 무한 크기 보장이 아니며 기존 payload 제한 유지. rollback은 확장 schema를 남기는 application revert로 제한한다. |

- 미해결 구현 FAIL 없음. 구현 채팅의 집중 검증과 self-audit 완료; 총괄의 독립 TEST/REVIEW 인계 가능. PR/병합/배포 readiness와는 구분한다.
- 검증 산출물: `mate-api/build/test-results/test/` 두 클래스 XML, `mate-api/build/test-results/migrationTest/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePurchaseItemSpecificationMigrationTest.xml`; 성공 로컬 로그 `/private/tmp/mat279-focused-docker.log`.
- inspect 문서 영향 후보: 기존 입력 정규화 이후 저장 계약 설명. 최종 Wiki Update Check는 inspect가 수행한다.
- commit/push/PR/병합/서버 작업 및 다른 채팅 생성·메시지 발송은 수행하지 않았다. Linear는 In Progress 유지.

## Independent TEST matrix (2026-10-26)

- 실제 Linear MAT-279 계약과 branch/HEAD 98314a1, 실제 diff를 독립 확인했다. 사용자 일괄 승인으로 matrix `mat279-independent-specification` 승인 및 edit guard 통과.
- P1 경계/정규화: 2000/2001/2791, 다국어·개행·emoji, trim/null/empty를 parser에서 확인.
- P1 왕복/재처리: 실제 parser→source/staging→final→query의 전체 문자열, 두 번 finalize/complete, 변경된 문자열과 행 수를 확인.
- P1 migration 보존: 실제 이전 schema의 두 열에서 2001자 입력 실패와 기존 전열 보존을 보강. V132 후 TEXT/nullable, 기존 null/빈값/한글/2000자 전열 보존 및 긴 다국어 UPDATE 성공을 확인.
- P1 재실행: 같은 Flyway 재실행 시 0 migration, 두 테이블 전열 유지.
- P2 기존 lifecycle: 기존 PostgreSQL 계약 클래스 전체를 함께 실행.
- N/A: HTTP/권한/외부 API retry 변경 없음. 제품 코드 변경 없이 migration 테스트만 보강.
- V131 통합 전 현재 독립 slice 검증이다. PR 전 V131 통합 후 migration 영향 재검증 필수. inspect full QC는 이 채팅에서 실행하지 않는다.

## Independent TEST 결과 / self-audit (2026-10-26)

- 판정: 현재 독립 slice TEST PASS. 제품 finding 없음. 이번 채팅의 변경은 migration 테스트의 이전 2001자 실패·실패 후 전열 보존·nullable 유지 assertion과 이 계획의 기록뿐이다.
- 실제 성공 명령(repository root):
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe --init-script /private/tmp/mat279-focused-format.gradle runKtlintCheckOverTestSourceSet test --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest' migrationTest --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```
- 실행 결과: BUILD SUCCESSFUL in 2m 46s, 4 tasks executed / 7 up-to-date. 대상 parser 5 + PostgreSQL 계약 24 + migration 1 = 30 tests, failures/errors/skipped 모두 0. test와 migrationTest는 UP-TO-DATE가 아닌 실제 실행. XML에는 별도 ArchitectureTest도 있으나 본 집중 matrix 30건에 합산하지 않는다.
- 추가 명령: `git diff --check` PASS, `.agents/bin/workflow check` PASS. scoped ktlint는 승인된 테스트 3개 파일만 확인하며 test filter/기대값/제품 경로는 변경하지 않는다.
- 실행 로그: `/private/tmp/mat279-independent-test.log`. JUnit 근거: `mate-api/build/test-results/test/TEST-kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.NaraBidNoticePurchaseItemPayloadParserTest.xml`, `mate-api/build/test-results/test/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePurchaseItemPostgresContractTest.xml`, `mate-api/build/test-results/migrationTest/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePurchaseItemSpecificationMigrationTest.xml`.
- 환경 분류: 첫 sandbox 실행은 Gradle cache zip lock 접근 거절로 테스트 진입 전 종료. 같은 공식 명령의 escalated 실행 성공. 제품/테스트 오류에 의한 재시도는 0회. 공용 lock/타 작업 process/container 조작 없음.

| 검산 | 판정 / 근거 |
| --- | --- |
| 계약·경계 | PASS — 2000/2001/2791·다국어 전체 문자열, trim/null/empty assertion 실행 |
| 실제 저장 경계 | PASS — parser 및 실제 source/staging/final/query adapter 왕복, 갱신 및 반복 finalize/complete 후 4행 유지 |
| migration 검출력 | PASS — 양쪽 기존 VARCHAR에서 2001자 UPDATE 실패 확인, V132 후 TEXT·nullable·긴 값 성공. 전후 SELECT * 비교로 전체 열 보존 |
| 재실행 | PASS — Flyway 0 migrations 및 전열 동일 |
| assertion·mock·격리 | PASS — 길이만 아닌 전체 내용 일치, 실제 PostgreSQL 사용, shared migration snapshot, synthetic fixture, 고정 시각; DB/adapter mock 없음 |
| scope | PASS — 테스트/계획만 보강. primary checkout, 제품 코드, 과거 migration, 권한, 서버, commit/push/PR 변경 없음 |
| HTTP/권한/외부 retry 신규 검증 | N/A — 이번 변경은 두 저장 열 타입 확장뿐 |
| 미해결 TEST FAIL | 없음 |

남은 gate: V131 미통합이므로 이번 migration 실행 경로는 V130→V132다. **최종 PR 전 V131 통합 후 이 집중 명령으로 migration 및 필요한 회귀를 재검증해야 한다.** 독립 REVIEW와 inspect full QC는 별도 소유이며 이 결과로 대체하지 않는다. 실제 운영 크기의 DDL lock/부하·강제 중단 복구는 이번 집중 검증에서 다루지 않았다. inspect 명령은 위 계획의 `clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`이며 이 채팅은 실행하지 않았다.


## Independent REVIEW (2026-10-26)

- 범위: HEAD/base `98314a1ba31c0086a31b2cf44ddf2148b070afdd`, MAT-279 실제 Linear 계약, working-tree diff 및 untracked V132/신규 migration 테스트. V131 미통합 확인.
- 결론: 현재 독립 slice REVIEW PASS. P0/P1 0건, P2/P3 actionable finding 0건. finding 처리표: 대상 없음(반영/거절 없음). PR/병합 readiness는 아래 inspect gate 완료 전까지 미충족.
- 변경: 명시적으로 허용된 리뷰 기록만 `mat279-review-record` 승인/guard 후 이 계획에 추가. 제품·테스트 수정, Gradle 재실행, commit/push/PR/서버 작업, 다른 채팅 메시지 전송 없음. Linear In Progress 확인.

| 필수 관점 | 판정과 독립 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS — V132:2–6의 두 ALTER만 제품 변경. 기존 parser:105,148–156의 trim/null 및 source adapter:146 → collection adapter:896,924 → query adapter:99의 String 전달에 절단 없음. sameValues:670도 전체 문자열 비교 유지. |
| code-refactoring-refactor-clean | PASS — 변경된 production Kotlin 타입/함수는 공집합. SQL은 두 저장 열의 타입 확장이라는 하나의 변경 이유를 소유한다. parser 정규화, adapter 저장, query 표시 책임의 이동/중복/새 결합 없음. |
| mate-conventions-check | PASS — 새 Flyway migration, 기존 이력 불변, 생성물 수동 수정 없음. 애플리케이션 transaction/claim/token/retry 변경 없음. comment-function-contract/comment-rule-ownership/comment-flow/comment-audit 전체 검토: 새/의미 변경 production 함수 없음, SQL:1에 변경 이유와 대상 저장 경계 기재. |
| api-design-principles | N/A — HTTP URI/DTO/페이지/오류 계약 변경 없음. |
| security-auditor | PASS — 테스트 합성 문자열, 외부 원문/비밀/개인정보 복제 없음. 기존 jOOQ 바인딩 유지, 권한/로그/공개 필드 추가 없음. TEXT 확장 외 입력 수용/외부 호출 정책 변경 없음. |
| qa-test-reviewer | PASS — parser 전체 내용 및 null/empty/trim, PostgreSQL 실제 adapter 왕복·갱신·반복 finalize/complete 후 4행 유지. migration 테스트:54–85는 양쪽 기존 2001자 저장 실패, SELECT * 전열 보존, TEXT/nullable, 긴 다국어 갱신, 재실행 0건 및 전열 보존을 확인. mock DB/축소 assertion/검증 설정 변경 없음. |

### 검증 증거와 한계
- 독립 TEST 산출물을 직접 읽었다: parser XML 5, PostgreSQL 계약 XML 24, migration XML 1; failures/errors/skipped 모두 0. XML 시각 2026-10-26T12:16:43Z~12:18:29Z. `/private/tmp/mat279-independent-test.log`의 test/migrationTest 실제 실행과 BUILD SUCCESSFUL(2m 46s) 확인. scoped ktlint init script는 세 테스트 파일의 lint 입력만 한정한다.
- build/generated-sources/jooq의 BidNoticePurchaseItems.kt:139, BidNoticePurchaseItemStagingRows.kt:150은 모두 `TableField<..., String?>`/`SQLDataType.CLOB`; record도 String? 유지. 실제 DB 왕복 테스트와 함께 호환 근거로 사용했다.
- DDL 원자성은 단일 V132 SQL 및 비트랜잭션 설정/sidecar 없음, PostgreSQL transactional DDL과 Flyway 기본 transaction 계약으로 정적 검토했다. 두 번째 ALTER 실패를 주입하거나 프로세스를 강제 중단하는 실험은 수행하지 않았다. 재실행 테스트는 성공 후 재실행을 검증하며 강제 중단 복구 증거로 확대하지 않는다.
- Flyway 기본 transaction 근거: https://documentation.red-gate.com/fd/flyway-execute-in-transaction-setting-277578997.html
- DDL lock/rewrite 근거: https://www.postgresql.org/docs/17/sql-altertable.html — 내용/정렬 규칙 변경 없는 varchar→text는 rewrite 예외에 해당하지만 ALTER의 ACCESS EXCLUSIVE 잠금 획득 대기는 남는다. 실제 데이터량·경합 하의 대기 시간은 측정하지 않았다.
- rollback은 확장 schema 유지 + application revert다. VARCHAR(2000)로 축소하거나 긴 값을 삭제/절단하는 down migration은 허용하지 않는다. 신규 타입은 애플리케이션 String 매핑과 호환되며 과거 실패를 자동 재처리하지 않는다.

### 계약 대조와 inspect 인계
- done_when/risk_checks: 현재 V130→V132 범위의 양쪽 저장·조회 전체 보존, 기존 데이터/null 보존, 2000/2001/2791/다국어, 갱신/재처리, 독립 TEST/REVIEW PASS. 표시·정규화 정책 불변.
- non_goals/allowed_files: PASS — 허용된 SQL/테스트/계획만 변경. 과거 재처리/운영 배포/권한/API/화면 변경 없음.
- validation_commands: 집중 검증 PASS, 최종 전체 검증 미실행. 새 finding이 없어 REVIEW에서 동일 테스트를 반복하지 않았다.
- 남은 필수 gate: MAT-278을 포함한 최신 dev 통합 후 실제 base와 MAT-279 전용 diff 재확인 → V131→V132 집중 명령 재실행 → 총괄 inspect full QC와 Wiki Update Check → 기존 승인 범위 내 PR/병합 판단. 예약 V132를 임의 변경하지 않는다.
- 잔여 위험: V131 통합 영향 미검증, 실제 적용 환경 DDL 잠금 대기/부하 미측정, 강제 중단 복구 미실험. 운영 배포는 승인 범위 밖이다. 현재 REVIEW PASS로 이 gate들을 대체하지 않는다.

## 로컬 기반 통합 후 계획 동기화 (2026-10-27)

- 승인·범위: 기존 사용자 일괄 승인과 총괄의 후속 지시에 따라 implement workflow 재진입, strategy `mat279-integration-plan-sync` 및 step `integration-plan-sync`를 등록했다. 이번 편집은 `implementation_plan.md`만 대상으로 한다.
- 실제 확인: branch `codex/MAT-279-purchase-item-spec-text`, HEAD `26944637e911247d782327c42dbe46472ccf5d01`, HEAD tree에 V130/V131 존재, 기존 기반 `98314a1ba31c0086a31b2cf44ddf2148b070afdd`가 현재 HEAD의 ancestor임을 확인했다. 총괄이 수행한 fast-forward와 MAT-279 변경 복원 이후 상태를 기준으로 기록한다.
- 현재 상태: 로컬 V131 통합 완료. 과거 독립 TEST/REVIEW PASS는 V130→V132 범위의 이력으로 보존한다. 현재 통합 기반의 migration·회귀 재검증은 아직 실행하지 않았으므로 통합 검증 PASS로 간주하지 않는다.
- 남은 gate: 현 기반의 V131→V132 집중 검증 → 실제 PR 시점 최신 dev/base 및 MAT-279 전용 diff 재확인 → inspect full QC/Wiki Update Check. 로컬 fast-forward는 dev 병합이 아니며 MAT-277→278→279 병합 순서는 유지한다.
- 이번 단계 검증: 제품·테스트 4개 파일의 편집 전후 SHA-256 일치, `git diff --check` 및 workflow check로 계획 동기화만 검증한다. Gradle·제품/테스트 수정·commit/push/PR/merge·운영 조치·다른 worktree/shared stash 조작은 수행하지 않는다.

## V131 통합 후 Independent TEST (2026-10-27)

- 현재 branch: `codex/MAT-279-purchase-item-spec-text`; 실제 HEAD/base: `26944637e911247d782327c42dbe46472ccf5d01` (MAT-278 검증 완료 commit). V130/V131이 포함된 로컬 기반이며 dev 병합 완료를 의미하지 않는다.
- 기존 승인 범위로 test workflow 재진입/refresh/check, matrix `mat279-v131-integrated` 승인 및 guard 완료. 기존 P1 경계·정규화/왕복·갱신·멱등성/migration 전열 보존·nullable·재실행, P2 lifecycle matrix를 그대로 재검증했다.
- scoped init script가 없어 `/private/tmp/mat279-focused-format.gradle`에 복원했다. 허용된 테스트 3개 파일의 lint 입력만 한정하며 테스트 task/filter/기대값 변경 없음.

실제 실행 명령(repository root):
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe --init-script /private/tmp/mat279-focused-format.gradle runKtlintCheckOverTestSourceSet
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest' migrationTest --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

- lint를 먼저 단독 실행: BUILD SUCCESSFUL in 3s. format 오류 없음, 파일 format 변경 없음.
- 집중 검증: BUILD SUCCESSFUL in 1m 16s; 7 tasks executed, 2 up-to-date. test/migrationTest 모두 실제 실행. parser 5 + PostgreSQL 계약 24 + migration 1 = 30건, failures/errors/skipped 모두 0.
- 로그: `/private/tmp/mat279-v131-lint.log`, `/private/tmp/mat279-v131-test.log`.
- V131→V132 근거: 현재 migration의 마지막 버전 목록은 130/131/132이며 테스트의 `version < 132` 중 최댓값은 131이다. 실제 `resetMigrationDatabase(previousVersion)` 이후 기존 2001자 UPDATE 실패·전열 보존을 확인하고, target 132 migrate 결과 1건 및 TEXT/nullable/전열 보존/긴 값 갱신을 검증했다. 재실행은 0건으로 통과했다. migration XML의 system-out/system-err는 비어 있으므로 Flyway 상세 실행 로그가 있다는 주장은 하지 않는다. 코드 선택 경로와 현재 목록 및 실제 JUnit 성공 결과를 결합한 근거다.
- 제품·테스트 4개 파일 SHA-256의 검증 전후 일치 확인. 이번 턴의 repository 편집은 계획 기록뿐이다. 제품 결함·테스트 결함·format 오류 없음, 실패 재시도 없음. 공통 lock 및 다른 JVM/container에 개입하지 않았다.

| 통합 self-audit | 결과 |
| --- | --- |
| 2000/2001/2791·다국어·trim/null/empty | PASS — parser 전체 내용 assertion |
| parser→staging→final→query·갱신·재처리 | PASS — 실제 adapter/DB 및 반복 finalize/complete/행 수 검증 |
| V131→V132·기존 전열 보존·nullable·재실행 | PASS — 현재 predecessor 131, migration 1건/재실행 0건 및 전체 행 비교 |
| 검증 무결성·scope | PASS — assertion/filter 약화 없음, synthetic fixture, 제품/테스트 불변, primary checkout 미변경 |
| 신규 HTTP/권한/운영 부하 검증 | N/A — 변경 계약 밖. 실제 운영 규모 DDL 잠금/강제 중단 복구는 미검증 |
| 미해결 TEST FAIL | 없음 |

잔여 gate: 현 기반 독립 REVIEW 판단, 실제 PR 시점 최신 dev/base 및 MAT-279 전용 diff 재확인, 총괄 inspect clean build/coverage 및 Wiki Update Check. dev 병합 순서는 MAT-277→278→279 유지. 이번 재검증으로 V131 미통합 테스트 공백은 해소됐으나 inspect full QC와 PR/병합 gate는 대체하지 않는다. commit/push/PR/merge/서버 조치는 수행하지 않았다.

실제 XML 확인 내역:
- `mate-api/build/test-results/test/TEST-k-K20TH36STN8UU.mate_api.application.service.bid.purchaseitem.parser.NaraBidNoticePurchaseItemPayloadParserTest.xml`: tests=5, failures=0, errors=0, skipped=0, timestamp=2026-10-27T01:11:43.354Z (UTC).
- `mate-api/build/test-results/test/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePurchaseItemPostgresContractTest.xml`: tests=24, failures=0, errors=0, skipped=0, timestamp=2026-10-27T01:11:12.745Z (UTC).
- `mate-api/build/test-results/migrationTest/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePurchaseItemSpecificationMigrationTest.xml`: tests=1, failures=0, errors=0, skipped=0, timestamp=2026-10-27T01:11:46.149Z (UTC).


## V131 로컬 통합 후 Independent REVIEW (2026-10-27)

- 독립 결론: 현 로컬 기반 REVIEW PASS. P0/P1 0건, P2/P3 actionable finding 0건. finding 처리표는 대상 없음(반영/거절 없음). 실제 dev 통합·inspect full QC·Infra 설치 완료를 의미하지 않는다.
- 검토 기준: 실제 HEAD `26944637e911247d782327c42dbe46472ccf5d01`, 이전 검토 base `98314a1ba31c0086a31b2cf44ddf2148b070afdd`, 현재 tracked diff 및 untracked V132/신규 migration 테스트를 직접 읽었다. 현재 MAT-279 변경은 계획과 제품/테스트 4파일로 한정된다.
- workflow review 재등록, refresh-rules/check 완료. 이전에 읽은 필수 6개 Skill을 적용했으며 두 base 사이 `.agents`, Gradle 설정, SharedPostgresTestServers 변경이 없음을 확인했다. 허용된 계획 기록만 `mat279-v131-review-record` 승인/guard 후 추가했다.

| 필수 관점 | 통합 후 판단과 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS — 두 base 사이 제품 변경은 V131:2–3의 bid_notices.lower_bound_rate NUMERIC(6,3) 확장뿐. V132:2–6은 별도 두 purchase-item 테이블의 specification만 확장한다. parser/저장/조회/동일값 비교 Kotlin은 통합으로 변경되지 않았다. |
| code-refactoring-refactor-clean | PASS — MAT-279의 변경된 production Kotlin 타입/함수는 여전히 공집합. V131의 하한율과 V132의 규격 저장 책임은 별도 migration에 유지되고 신규 결합/중복 책임 없음. |
| mate-conventions-check | PASS — V131 다음 V132 순서, 기존 migration/nullable/생성물 수동 수정 없음. 기존 transaction·resource ownership 유지. 주석 정책 네 항목의 기존 판단 유지: V132 이유 주석 적합, production 함수 신규/의미 변경 없음. |
| api-design-principles | N/A — HTTP/DTO/페이지/오류 계약 무변경. |
| security-auditor | PASS — 합성 fixture와 기존 바인딩 유지. 권한·로그·외부 원문·공개 필드·재처리 변경 없음. V131 통합으로 새 입력/노출 경계가 생기지 않는다. |
| qa-test-reviewer | PASS — 현재 실제 테스트 코드를 재검토했다. parser 전체 값, 실제 staging/final/query 왕복·갱신·반복 완료, 기존 2001자 실패와 전열 보존, nullable, 긴 값 및 재실행 0건 assertion 유지. scoped lint script는 세 테스트 파일 입력만 제한하고 테스트 filter/기대값을 바꾸지 않는다. |

### 직접 확인한 실행 증거
- `/private/tmp/mat279-v131-lint.log`: scoped ktlint 실제 실행, BUILD SUCCESSFUL 3s.
- `/private/tmp/mat279-v131-test.log`: jooqCodegen/compileKotlin/compileTestKotlin/test/migrationTest 실행, BUILD SUCCESSFUL 1m 16s(7 executed, 2 up-to-date). codegen의 빈 DB에 1~132 적용 로그가 있으며 이는 upgrade 테스트 로그와 구분한다.
- 현 XML: PostgreSQL 계약 24건(2026-10-27T01:11:12.745Z), parser 5건(01:11:43.354Z), migration 1건(01:11:46.149Z). 모두 failures/errors/skipped 0, failure/error node 없음. 한국 시각 10:11 실행 결과다.
- V131→V132 근거: 실제 마지막 migration 목록 127/128/129/130/131/132, `<132` 최댓값 131. migration 테스트:21–29의 선택/reset 후 :64의 1건 migrate 및 :83의 재실행 0건 assertion이 통과했다. V131/V132 source와 build/resources/main의 SQL bytes도 일치한다. migration XML의 상세 Flyway 로그에 의존한 주장은 하지 않는다.
- 생성된 jOOQ의 양쪽 SPECIFICATION은 String?/SQLDataType.CLOB 유지(BidNoticePurchaseItems.kt:139, BidNoticePurchaseItemStagingRows.kt:150). 실제 adapter 왕복 PASS와 함께 호환 확인.
- 새 실패/새 검증 의문 없음: REVIEW에서 Gradle을 반복 실행하지 않았다. 제품/테스트 편집 및 Git/서버 mutation 없음.

### 계약 대조 및 총괄 inspect 인계
- done_when/risk_checks PASS(현 로컬 기반): 정규화 뒤 2000/2001/2791/다국어 전체 내용의 중간·최종 저장/조회, 갱신·재처리, 기존 데이터·nullable 보존. non_goals/allowed_files PASS: 타입 확장과 관련 테스트/계획 범위, 과거 재처리·권한·운영 배포·API/화면 변경 없음.
- 이전 기록의 V131 미통합 검증 공백은 이번 로컬 통합 TEST/REVIEW로 해소했다. 과거 V130→V132 기록은 이력으로 보존한다.
- 남은 gate: 실제 최신 dev 통합 및 base/MAT-279 전용 diff 재확인, 총괄 inspect full QC/coverage와 Wiki Update Check, Infra 실제 설치 대기 해소 및 MAT-277→278→279 순서의 PR/병합 판단. 현재 HEAD는 MAT-278 로컬 커밋이며 실제 dev 완료로 표현하지 않는다. 최종 base 변경 시 영향에 따라 재검증한다.
- 잔여 위험: 실제 적용 환경의 DDL 잠금 대기/부하와 강제 중단 복구 미실험. 단일 migration의 원자성 정적 판단과 성공 후 재실행 검증을 강제 중단 복구 검증으로 확대하지 않는다. rollback은 확장 schema를 유지하는 application revert이며 축소/절단은 허용하지 않는다.
