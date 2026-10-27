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
- 이전 로컬 통합 HEAD/base 기록 (2026-10-27, 최종 MAT-277 통합 전): `26944637e911247d782327c42dbe46472ccf5d01` (MAT-278). V130+V131 포함을 확인했다. 실제 dev 병합은 아직이며 순서는 MAT-277→278→279다. 아래 2026-10-26 검증 기록은 통합 전 V130→V132 결과이고, 현재 기반의 V131→V132 집중 검증과 inspect full QC는 미실행이다.
- migration 예약: V132__purchase_item_specification_text.sql; V130 및 V130.1(MAT-277)→V131(MAT-278)→V132(MAT-279) 순서로 dev 병합.
- 기능 dependency 없음. 2026-10-26 총괄의 승인 범위 내 실행순서 조정에 따라, MAT-278과 MAT-279는 MAT-277 코드 기반의 별도 worktree에서 병행 구현·독립 검증할 수 있다. 실제 미병합 branch 동시 작업을 위한 분리다.
- 배포 순서는 MAT-277 실제 테스트 배포 완료 → MAT-278 dev 병합 및 실제 테스트 배포 완료 → MAT-279 dev 병합 및 실제 테스트 배포다. PR도 MAT-277→278→279 순서를 유지한다. 구현 READY는 PR/병합/배포 gate 통과를 의미하지 않는다.
- 각 child PR 전에 앞 child가 반영된 최신 dev를 통합하고 실제 base SHA, 해당 child만의 diff 범위와 필요한 회귀 검증을 다시 확인한다. MAT-279는 MAT-278의 V131도 통합한 상태에서 migration 및 필요한 회귀를 재검증해야 한다.
- V131은 MAT-278, V132는 MAT-279로 고정한다. MAT-254의 V133은 그 뒤 예약이며, 번호를 임의 변경하거나 먼저 적용하지 않는다.
- 중단 배포 도구/Infra 설치를 선행 조건으로 삼던 계약은 폐기한다. 최종 MAT-277의 V130.1 provenance snapshot과 코드 소유 Hikari `autosave=conservative`를 통합하고 아래 최종 통합 검증 gate를 충족해야 한다. 전역 연결 정책의 구현·설정 책임은 MAT-277에 있으며 이 child에서 중복 구현하거나 외부 설정을 추가하지 않는다.
- primary SES 및 MAT-277 worktree의 파일·계획·workflow state는 수정하지 않는다. 이 worktree의 root implementation_plan.md만 해당 child 계획으로 활성화했다. 다른 child 계획과 MAT-277 변경을 현재 child PR의 고유 변경으로 포함하지 않는다.
- Gradle은 여러 worktree에서도 공통 gradle-safe로 직렬 실행한다. 계획 활성화 시점에는 MAT-254 QC가 실행 중이므로 빌드·테스트를 실행하지 않는다. 구현 검증 시에도 공통 lock을 기다리며 다른 작업의 process/container를 건드리지 않는다.

## 최종 통합 및 배포 검증 계약 (2026-10-27 갱신)
이 절이 이전 base 및 검증 인계 기록보다 우선한다. 과거 TEST/REVIEW PASS는 해당 당시 코드와 실행 범위의 증거이며 최종 통합본의 배포 호환성 PASS를 뜻하지 않는다.

- 현재 집중 검증의 최종 부모 base는 `fb433958179e23083e70b5c3c96ecaea7a14d833`, child HEAD는 `e3e367edf5b3c654a799a5fb8b841aba424986d7`이다. 실제 dev 배포 완료를 뜻하지 않는다. 실제 dev 통합 시 SHA와 child-only diff를 기록한다. 초기 `98314a1` 및 이전 로컬 통합 SHA를 최종 MAT-277 기준으로 간주하지 않는다.
- 실제 배포 비교쌍은 `f3e8f8d55a4827230269d5a0e5f6da195deebd2d` → 최종 MAT-277, 최종 MAT-277 → MAT-278, MAT-278 → MAT-279다.
- 최종 MAT-277의 V130.1 provenance snapshot 및 코드 소유 Hikari `autosave=conservative`를 포함해야 한다. MAT-278은 이를 통합한 상태에서 V131을, MAT-279는 MAT-278까지 통합한 상태에서 V132를 검증한다. V131/MAT-278, V132/MAT-279, V133/MAT-254 예약은 변경하지 않는다.
- 로컬 JDBC 후보 주입 테스트는 정책 후보의 효과를 확인한 증거다. 실제 애플리케이션 DataSource의 최초 연결 및 교체 연결에 정책이 적용되는지, 동일 물리 연결의 warmed prepared SQL이 실제 후속 migration 이후에도 동작하는지는 최종 MAT-277 통합본에서 별도로 입증해야 한다. 후보 주입 결과로 제품 정책 적용을 추정하지 않는다.
- 기본 `autosave=NEVER`의 실패를 예상대로 검출한 결과는 재현 검증 PASS일 뿐 업무 호환성 PASS가 아니다. 최종 gate에는 실제 DataSource 경로의 조회/쓰기 결과, 트랜잭션 무결성, 각 child의 저장 계약 유지가 필요하다.
- 추가 회귀는 기존 allowlist의 migration/persistence/parser 테스트 클래스 안에서 수행한다. 새 제품 코드·전역 설정·공용 테스트 인프라 경로로 범위를 넓히지 않는다. 전역 정책의 구현 및 최초/교체 연결 자체 검증은 MAT-277 책임이며 후속 child는 통합 증거를 확인하고 자기 migration 회귀를 검증한다.
- 기존 done_when과 non_goals는 유지한다. MAT-278의 100 무손실 저장 및 기존 parser 경계, MAT-279의 정규화 이후 긴 규격 전체 저장과 무잘림, 과거 재처리·대량 재수집·삭제·운영 배포·권한 변경 제외 및 업종보류 18개 정책 유지에 변화가 없다.

- 전달받은 독립 테스트 근거: V132 이전 warmed SQL의 staging READ COMMITTED, active READ COMMITTED, page readOnly REPEATABLE READ 경로는 기본 NEVER에서 `0A000` → `25P02`로 실패했다. `conservative` 후보는 세 경로 PASS 및 긴 규격 보존을 확인했다. 이는 로컬 JDBC 후보 주입 결과이며 최종 제품 DataSource 검증은 미완료다.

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

## 실제 production DataSource 기반 V132 검증 준비 (2026-10-27)

- 최신 사용자 승인에 따라 신구 동시 실행 호환을 검증한다. 중단 배포 스크립트/Infra 설치 prerequisite는 폐기됐으며 main/운영 배포는 금지한다. 기존 2026-10-27 최종 통합 계약이 과거 인계 기록보다 우선한다.
- 이번 시작 HEAD는 `6450c397d50b643a4f5147431df1ccb2b9c64c37`이며 dirty 두 파일(이 계획, SpecificationMigrationTest)을 보존하며 편집했다. 부모 MAT-277/278 최종 통합본이 아니다. 이전 실행 PASS 및 기존 NEVER/candidate 증거를 이번 최종 기반 PASS로 승격하지 않는다.
- 승인 기록: implement 재진입/refresh/check, strategy `mat279-production-datasource-preparation`, step `production-datasource-test`. 사용자 지시에 따라 이번 단계는 테스트/계획 편집과 정적 검토만 수행한다. Gradle/compile/format 실행은 하지 않는다.
- 부모 worktree의 RuntimeJdbcPreparedStatementPolicy와 JdbcSchemaCompatibilityMigrationTest를 read-only 확인했다. 부모 파일을 복사하지 않았으며 테스트는 최종 통합 뒤 제공될 production 클래스에 직접 의존한다. 현재 worktree에 그 클래스가 없으므로 지금 컴파일 가능/통과를 주장하지 않는다.
- baseline: 기존 NEVER에서 실제 V131→V132 뒤 staging READ COMMITTED / active READ COMMITTED / page readOnly REPEATABLE READ의 `0A000`→`25P02`, rollback 회복, 동일 PID, fresh/autocommit 및 긴 값 확인을 유지했다. 세 projection SQL을 공통 helper로 추출했다.
- success 경로: PGConnection.autosave setter 후보 주입을 제거했다. AnnotationConfigApplicationContext가 실제 production BeanPostProcessor와 HikariDataSource를 관리하며, policy 적용 전 pool을 시작하지 않는다. pool 최대/최소 1로 두고 Spring DataSourceTransactionManager/TransactionTemplate/DataSourceUtils를 사용한다. 전체 application context 자동 설정 검증과 최초/교체 연결 정책 자체 검증은 부모 책임이다.
- 실제 V131에서 6회 warming 및 정확한 SQL의 server prepare 존재를 확인하고, 다른 연결로 실제 V132를 적용한다. Flyway current 131→132와 실행 1건, 전후 같은 physical PID, prepareThreshold=5, CONSERVATIVE, 세 projection의 isolation/readOnly, 조회 성공 및 transaction 반환(실제 commit)을 assertion한다. connection 교체나 prepare 비활성화로 회피하지 않는다.
- 긴 다국어 규격은 policy DataSource transaction으로 staging/final 두 열에 UPDATE·commit하고, 별도 연결의 전체 문자열 비교 및 같은 PID의 prepared 조회로 비절단 보존을 확인하도록 했다.
- 일반 업무 오류: 같은 물리 연결의 writable RC/RR transaction에서 선행 audit INSERT → 실제 V132 → warmed query 복구 → 중복 PK `23505` → `25P02`를 확인하고 runtime 예외를 전파한다. transaction 밖에서 선행 INSERT 부재와 기존 행 보존을 확인한다. page projection의 성공 경로는 readOnly RR, 쓰기 rollback 검증만 writable RR로 분리한다.

| 정적 self-audit | 판정 / 근거 |
| --- | --- |
| 승인 계약·범위 | PASS(정적) — 테스트/계획 두 파일만 편집, SQL/parser/trim/null/제품 정책 무변경 |
| 책임·의존 방향 | PASS(정적) — 부모 production BeanPostProcessor를 참조하고 테스트에서 정책 재구현/직접 autosave 주입 없음 |
| 데이터·불변식 | PASS(정적) — 기존 migration 보존 assertion 유지, baseline 및 세 projection·양쪽 전체 문자열 비교 유지/추가 |
| 실패·transaction·자원 | PASS(정적) — Spring transaction commit/rollback, 업무 오류 전파 및 선행 쓰기 rollback assertion, DataSourceUtils release와 context/pool close 범위 |
| framework 계약 | 실행 대기 — 실제 부모 class API와 Spring 예시를 대조했으나 최종 부모 통합 및 실행 전 |
| 함수 주석·유지보수 | N/A / PASS(정적) — production 함수 변경 없음; 테스트 helper로 projection 공유, 연결·DDL 역할 분리 |
| 검증 무결성 | 실행 대기 — 이전 baseline/candidate 결과는 역사적 증거로 보존. 새 test/compile/ktlint 실행 PASS 없음 |
| 잔여 gate | 부모 최종 통합 후 총괄 지시에 따라 focused 실행·독립 TEST/REVIEW·inspect 수행. 현재 상태는 편집 준비 완료이며 최종 구현/배포 PASS가 아니다. |

Git stash/merge/commit/push/PR, 서버·운영 조치, 다른 worktree 변경 및 다른 채팅 메시지 발송은 수행하지 않았다.

- 정적 확인 결과: 직접 autosave setter 없음, production policy 등록·세 SQLState·V131 snapshot·단일 pool 제한 확인. V132 SQL은 HEAD와 내용 일치. `git diff --check` PASS 및 변경 경로 두 파일 확인. 이 결과는 컴파일/실행/lint PASS가 아니다. 준비 단계만 완료하며 실제 검증은 총괄의 통합 후 지시를 기다린다.

## 구버전 VARCHAR(2000) jOOQ 쓰기 경계 검증 준비 (2026-10-27)

- 기존 근거의 한계: 이전 실제 adapter 검증은 V132 이후 생성된 String?/CLOB 필드 경로이며, 직전 production-policy 준비의 긴 값 쓰기는 JDBC setString이다. 따라서 둘 모두 구버전 VARCHAR(2000) jOOQ bind의 무절단 증거로 계산하지 않는다. 기존 baseline/candidate 및 정책 테스트 내용은 보존했다.
- 소스 대조: 현재 로컬 source adapter staging INSERT는 모든 업무 필드를 set하고 onDuplicateKeyIgnore, active itemInsertQuery는 set 기반 INSERT, itemUpdateQuery는 id 및 deleted_at IS NULL 기반 UPDATE이며 실행은 dsl.batch(queries)다. 현재 build generated SPECIFICATION은 양쪽 모두 SQLDataType.CLOB이므로 옛 generated 필드를 직접 쓴 것으로 주장하지 않는다.
- 신규 최소 사례 `migrate_oldVarcharFields_preservesLongInsertAndUpdateValues`: 실제 V131 snapshot의 JDBC/jOOQ Meta에서 public 두 테이블을 읽고 specification이 character varying/길이2000인지 assertion한다. 그 옛 Field.dataType으로 named Param과 Query를 구성하고 V132 후에도 객체를 유지한다. 최신 CLOB 필드를 대신 쓰거나 직접 VARCHAR cast SQL을 흉내 내지 않는다.
- staging INSERT의 충돌 무시, active INSERT의 source/target 및 created/updated 컬럼, active UPDATE의 id/deleted_at 조건과 공통 업무 set 컬럼을 보존한다. staging UPDATE는 제품에 해당 writer가 없으므로 타입 경계 보충 검증이며 실제 제품 경로라고 주장하지 않는다. 필드 순서·생성 클래스 자체·전체 구버전 binary를 재현한 테스트는 아니다.
- production 정책을 사용하는 기존 Spring/Hikari helper를 공유한다. V131에서 6회 DML 실행 후 정확한 SQL의 server-prepared 존재와 prepareThreshold5를 확인하고 commit한다. 실제 V132 1건 적용 후 동일 PID에서 기존 Query의 VARCHAR2000 Param을 2791자 한글 및 긴 다국어/개행/emoji로 다시 bind한다.
- 각 값에 대해 직접 Query.execute(옛 타입의 prepared bind 경계) 및 제품과 같은 batch(queries).execute를 별도 transaction으로 실행한다. batch 구현이 JDBC bind를 쓴다는 추정은 하지 않는다. 두 실행 모두 각 테이블의 신규 INSERT 행과 기존 UPDATE 행을 별도 연결에서 조회해 전체 문자열 2개가 기대값과 일치하도록 확인한다. 이는 commit 후 값 보존 assertion이며 SQL 모양 일치만으로 통과하지 않는다.
- 승인: strategy `mat279-old-varchar-dml-preparation`, step `old-varchar-dml`; 기존 승인된 두 파일만 편집. 부모 QC5와 독립된 준비 단계로 Gradle/compile/format/Git 명령·서버·다른 worktree·다른 채팅 메시지는 실행하지 않았다.

| 정적 검토 | 결과 |
| --- | --- |
| 기존 증거 보존 | PASS(정적) — NEVER 읽기 baseline, production 정책 세 projection/rollback 준비 유지 |
| 옛 타입 검출력 | PASS(설계 확인) — 실제 V131 메타데이터 길이2000 확인 및 같은 Query Param 유지; 현재 generated CLOB와 구분 |
| DML/값/commit | PASS(설계 확인) — 원래 set/onConflict/active where 경계 대조, prepared execute와 제품 batch를 구분, 두 저장소 INSERT/UPDATE 전체 값 외부 조회 |
| scope/책임 | PASS(정적) — 테스트/계획만 변경. production policy 구현·V132·parser/trim/null 불변 |
| 실행·컴파일·lint | 미실행 — 부모 최종 통합과 총괄 실행 지시 후 확인 필요 |
| 증명 한계 | metadata 기반 old datatype/DML 경계 회귀이며 whole old binary/old generated source 빌드 실행 증거가 아니다. 실행 전 호환성 PASS를 주장하지 않는다. |

## 최종 부모 통합 IMPLEMENT 집중 검증 시작 (2026-10-27)

- 총괄 전달 기반: parent `fb433958179e23083e70b5c3c96ecaea7a14d833` (최종277/130.1/JDBC정책 및 최종278/V131), child HEAD `e3e367edf5b3c654a799a5fb8b841aba424986d7`. RuntimeJdbcPreparedStatementPolicy가 현재 제품 소스에 존재함을 직접 확인했다.
- 복원된 plan/migration test SHA256을 `/private/tmp/mat276-latest-parent-integration-20261027/manifest.json`의 279 두 항목과 비교해 모두 일치했다. shared stash는 읽거나 변경하지 않는다.
- 기존 승인으로 strategy `mat279-final-parent-focused`, step `final-parent-focused`를 등록했다. 범위는 승인 5파일 내 최소 수정, scoped ktlint 후 소스 고정·컴파일·실제 집중 검증·self-audit다. 정책/기존 migration/다른 worktree/서버/Git 변경 없음.
- 검증은 실제 V131→V132, NEVER 재현 control, production 정책의 세 warmed projection/동일 PID/server prepare/commit, 업무 오류 rollback, 옛 VARCHAR2000 metadata DML와 batch/긴 값 보존 및 기존 parser/adapter 계약을 포함한다. 이전 성공을 이번 결과로 간주하지 않는다.

## 최종 부모 기반 IMPLEMENT 실행 결과 / self-audit (2026-10-27)

현재 결과는 HEAD `e3e367edf5b3c654a799a5fb8b841aba424986d7`, parent `fb433958179e23083e70b5c3c96ecaea7a14d833` 기준이다. HEAD는 worktree의 Git 메타데이터 파일을 read-only로 직접 확인했다. Git 명령·stash·서버·다른 채팅 메시지 없이 현재 worktree의 공식 wrapper만 실행했다.

### 실행과 최소 수정
1. 허용된 세 테스트 파일에 scoped format(3s) 후 scoped lint를 실행했다. 별도 대용량 검증 사본은 만들지 않았다.
2. 첫 집중 실행은 테스트 컴파일 실패(1m22s). 현재 jOOQ에 `DSL.param(name, value, dataType)` overload가 없어 타입 Param 생성 후 Query.bind로 초기값을 넣도록 수정했다. 제품·기대값 변경 없음.
3. 복구 1회: compile/lint 통과, 실제 일반 test48 PASS. migration5 중 old datatype 1건은 입력 전 길이 assertion에서 2000 대신0으로 실패했다. `table.field(name, String.class)`가 metadata field를 coerce하면서 길이를 잃는 문제로 분류했다. 나머지 migration4(기존 데이터 보존, NEVER control, production 정책 조회, 업무 오류 rollback)는 통과했다.
4. 복구 2회: 원래 metadata Field 자체를 반환하고 실제 Java String 타입을 assertion하는 `legacySpecification` helper로 수정했다. 길이2000 및 SQLState/내용 assertion은 유지했다. scoped lint·compileTestKotlin·migrationTest 실제 실행 **BUILD SUCCESSFUL 54s**, migration5 모두 PASS. 이후 테스트/제품 소스 추가 편집 없음.
5. 일반 test는 migration helper만 수정한 뒤 중복 재실행하지 않았다. 통과한 parser/DB/Architecture 소스와 제품은 그대로이며, 마지막 변경의 영향 경계인 migration5 전체를 재실행했다.

실제 명령(각 줄 앞 `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock`):
```bash
.agents/bin/gradle-safe --init-script /private/tmp/mat279-final-focused.gradle runKtlintFormatOverTestSourceSet --max-workers=1
.agents/bin/gradle-safe --init-script /private/tmp/mat279-final-focused.gradle runKtlintCheckOverTestSourceSet test --rerun --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest' migrationTest --rerun --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g --max-workers=1
.agents/bin/gradle-safe --init-script /private/tmp/mat279-final-focused.gradle runKtlintCheckOverTestSourceSet migrationTest --rerun --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g --max-workers=1
```

- 일반 test XML: parser5 + PostgreSQL 계약24 + Architecture19 = **48건**, failure/error/skip0. 시각 2026-10-27T11:39:57Z~11:40:36Z(한국20:39~20:40). `/private/tmp/mat279-final-retry1.log`의 test 실제 실행 결과다. 같은 명령의 migration 실패와 구분한다.
- 최종 migration XML: **5건**, failure/error/skip0, 2026-10-27T11:42:55.821Z(한국20:42). `/private/tmp/mat279-final-retry2.log`의 migrationTest 실제 실행/BUILD SUCCESSFUL 확인. focused 계약34건과 추가 Architecture19건으로 총53건이며, 서로 다른 재시도 결과를 중복 합산하지 않았다.
- migration 실행 증거: 세 projection의 NEVER control은 실제 `0A000`→`25P02` 및 rollback 회복. production 정책 success3/업무오류3 경로는 같은 PID/server prepare/조회·commit 및 양쪽 긴 값 비교를 통과했다. 업무 오류는23505 전파,25P02, 선행 audit 쓰기 rollback과 기존 행 보존을 assertion한다. NEVER 자체의 업무 호환성을 PASS로 판정하지 않는다.
- old datatype DML: actual V131 Meta의 VARCHAR2000 Field와 Param/Query를 그대로 보존하고 V132 이후 재bind했다. 양쪽 INSERT/UPDATE 직접 실행과 제품 batch 경로의2791자/다국어 전체 문자열을 commit 후 별도 연결에서 비교해 통과했다. staging UPDATE는 보충 검증, metadata 기반 회귀는 whole old binary 실행과 구분한다.
- source hashes: `/private/tmp/mat279-final-test-hashes.json`의 테스트3/3 일치. `/private/tmp/mat279-final-parent-production-hashes.json`의 제품5/5(V130/V130.1/V131/V132/RuntimeJdbcPreparedStatementPolicy) 전후 일치. 부모 정책/기존 이력/이번 V132는 수정하지 않았다. 원문·비밀 fixture 추가 없음.

| Self-audit area | 판정 / 근거 |
| --- | --- |
| Approved contract | PASS — V132 양쪽 TEXT 확장, 기존 parser 정규화/항목 계약, 실제 왕복/업그레이드/구버전 타입 쓰기 및 실제 정책 호환 검증 통과 |
| Scope | PASS — 승인5파일 안의 계획·테스트 작업만 수행. 제품 추가 변경 없음, 부모 정책/이력 SHA256 유지 |
| Responsibilities | PASS — 타입 확장 SQL, 정규화 parser, 부모 정책 BeanPostProcessor의 책임 유지; 테스트에서 정책 setter 재구현 없음 |
| Dependency direction | PASS — 테스트가 통합된 production policy를 참조; 제품 의존성·계층/API 변경 없음 |
| Data and invariants | PASS — nullable/기존 값/전열 보존, 긴 규격 전체 일치, 갱신/재처리, INSERT/UPDATE·batch commit 후 보존 검증 |
| Failure and lifecycle | PASS — 실제 Spring transaction의 cached-plan 복구와 일반 업무 오류23505 전체 rollback을 구분. DataSourceUtils release 및 context/pool close. baseline 실패는 control |
| External/framework contract | PASS — V131→V132 actual migration1건/current version, PgJDBC/실제 PostgreSQL, 실제 정책 Hikari와 동일PID/server prepare. metadata 길이2000 소실 테스트 오류를 고치고 원 필드 기반으로 실행 검증 |
| Function documentation | N/A / PASS — 변경된 production 함수 목록은 공집합. 기존 comment-function-contract/rule-ownership/flow/audit 검토 유지, V132 이유 주석 불변. 테스트에는 metadata coerce 위험과 보충범위 이유를 기록 |
| Maintainability | PASS — 공통 policy DataSource/조회/메타데이터 helper 사용. 실제 SQL/DML 형태를 확인한 좁은 회귀이며 외부 설정/제품 추상화 추가 없음 |
| Validation integrity | PASS — scoped lint, 실제 test48/migration5, 기대값/engine 약화 없음. API/metadata 테스트 코드 오류 두 건을 최소 수정하고 해당 경계 전체 재실행. 소스 고정 후 hash 확인 |
| Residual risk | 명시 — whole old binary 실행/실제 운영 규모 DDL 대기·부하·강제중단 복구는 증거 밖. 신규 부모 기반 독립 TEST/REVIEW 및 전체 QC/순차 dev 전달은 총괄 책임. 이번 구현 PASS가 PR·배포 승인은 아님 |

미해결 구현 FAIL 없음. 최종 부모 기반 구현 집중 검증/self-audit 완료, 총괄의 독립 TEST/REVIEW 인계 가능. 부모277 실제 테스트 배포 확인 및278 dev/배포를 거친 뒤279 전달 순서를 유지하며 main/운영 배포·중단 배포 도구 설치는 수행하지 않는다.

최종 테스트 SHA-256:
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemSpecificationMigrationTest.kt`: `81a8bfb709847e2887e95eb6faf24401a1f09c31cec82f00543315735065e4f6`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemPostgresContractTest.kt`: `91cf806f9948fd3f1ae6c721e5126881a6ca05292e05f601ab6bea21e19ce083`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/purchaseitem/parser/NaraBidNoticePurchaseItemPayloadParserTest.kt`: `6a012c17f176bb146add06be868b4f4156e206ca5a64831df9ca61ff830fb8f4`

## 최종 부모 통합 Independent TEST matrix (2026-10-27)

- 독립 기준: HEAD `e3e367edf5b3c654a799a5fb8b841aba424986d7`, parent `fb433958179e23083e70b5c3c96ecaea7a14d833`. 실제 Linear MAT-279 goal/done_when/risk_checks/범위를 다시 조회했고 In Progress 확인. child diff는 허용된 5파일, 고유 제품 변경은 V132 두 ALTER뿐이다.
- test launcher/refresh/check 및 matrix `mat279-final-parent-independent`는 기존 사용자 일괄 승인에 근거해 기록했다. unit-testing-test-generate/spring-test-implementer/qa-test-reviewer를 직접 읽고 적용했다.

| 위험 / 우선순위 | 독립 matrix와 실제 검증 경계 |
| --- | --- |
| P1 길이·정규화 | parser 2000/2001/2791/다국어·개행·emoji, trim/null/blank; 실제 adapter staging→final→query 전체 일치·갱신·반복 처리 |
| P1 원본과 정규화 구분 | 기존 테스트는 normalized 값만 전체 비교. 합성 원본 JSON의 공백·내용 보존 assertion 부재를 QA 보강 대상으로 판정하여 같은 왕복 테스트에 전체 JSON 비교 추가 예정 |
| P1 upgrade·보존 | 실제 V131 current 확인→V132 1건→132 current, nullable/전열/null/empty 보존 및 성공 후 재실행0. 기본 NEVER 0A000→25P02는 실패 재현 control |
| P1 부모 정책·transaction | 실제 RuntimeJdbcPreparedStatementPolicy BeanPostProcessor + Spring 관리 Hikari + DataSourceTransactionManager. 6회 예열/매번 statement close/정확한 서버 준비문 확인, DDL 뒤 동일PID의 staging RC·active RC·page readOnly RR 조회/후속query/commit |
| P1 일반 오류 전파 | RC 및 쓰기 RR에서 선행 audit INSERT→DDL→warm query 복구→23505→25P02→Spring rollback, 별도 연결로 선행 쓰기 부재·기존 행 유지 |
| P1 old VARCHAR2000 | V131 실제 MetaField/String/length2000 검사→동일 Field 타입의 Param/Query 유지→V132 후2791자 한글·다국어 rebinding/direct execute/실제 batch(queries), 두 저장소 INSERT/UPDATE의 commit 후 전체 문자열 검사 |
| P2 lifecycle·계층 | 기존 PostgreSQL 계약24 및 Architecture19 함께 확인 |
| N/A | 새 HTTP/권한/외부 retry 계약 없음. whole old binary, 실제 부하/강제중단 복구는 이번 증거 범위 밖 |

- API 수정 검산: 없는 DSL.param(name,value,dataType) 대신 DSL.param(name,dataType)+Query.bind 사용. 구버전 타입 assertion 유지.
- MetaField 수정 검산: table.field(name,String.class)의 coerce를 제거하고 원본 field(name)를 반환한다. 실제 String 타입 및 길이2000/typeName assertion, migration 뒤 Param 길이2000 assertion을 유지하므로 oracle 약화가 아니다.
- 소스 대조: staging INSERT onDuplicateKeyIgnore, final INSERT 및 id/deleted_at 조건 UPDATE, 업무 set 필드와 제품 dsl.batch(queries) 경계를 확인했다. staging UPDATE는 보충검증이며 old generated source/whole binary 실행을 주장하지 않는다.
- 시작 시 전달된 제품5/5 및 테스트3/3 SHA-256 직접 재계산 일치. 기준 JSON은 기존 `/private/tmp/mat279-final-parent-production-hashes.json`, `/private/tmp/mat279-final-test-hashes.json`을 사용했다. 새 대용량 사본 없음.

## 최종 부모 통합 Independent TEST 결과 / QA 검산 (2026-10-27)

**판정: 승인된 현재 slice TEST PASS. 미해결 제품 finding 및 테스트 FAIL 없음.** 현재 HEAD는 `e3e367edf5b3c654a799a5fb8b841aba424986d7`, parent는 `fb433958179e23083e70b5c3c96ecaea7a14d833`이며 새 Git 변경은 수행하지 않았다.

실제 repository-root 실행 명령:
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe --init-script /private/tmp/mat279-final-focused.gradle runKtlintCheckOverTestSourceSet test --rerun --tests '*NaraBidNoticePurchaseItemPayloadParserTest' --tests '*BidNoticePurchaseItemPostgresContractTest' migrationTest --rerun --tests '*BidNoticePurchaseItemSpecificationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g --max-workers=1
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe --init-script /private/tmp/mat279-final-focused.gradle runKtlintCheckOverTestSourceSet test --rerun --tests '*BidNoticePurchaseItemPostgresContractTest' -Pkotlin.daemon.jvmargs=-Xmx4g --max-workers=1
```

- 첫 명령: `/private/tmp/mat279-final-independent-test.log`, BUILD SUCCESSFUL **1m34s**. test/migrationTest 실제 재실행. parser5 + PostgreSQL계약24 + migration5 + Architecture19 = **53건**, 실패/오류/skip0.
- 첫 실행 JUnit XML 시각(UTC): PG계약 11:46:53.300, parser 11:47:32.004, Architecture 11:47:32.017, migration 11:47:55.887. migration5에는 전열보존, NEVER control, 부모 실제 정책 조회, 일반 업무오류 rollback, 옛 VARCHAR2000 DML/batch가 포함된다.
- QA finding 해결: 기존 긴 규격 왕복 테스트는 normalized 내용만 비교하여 합성 원본 JSON의 공백 포함 전체 보존을 직접 입증하지 않았다. `BidNoticePurchaseItemPostgresContractTest.kt:1284`에 `sourcePort.findByProcessingJobId(jobId)?.payloadJson == payload` assertion **한 줄만** 추가했다. 반복 finalize/complete 이후 두 수집 라운드 모두 원본 전체 비교한다. 제품/API/설정 변경 없음.
- 두 번째 명령은 이 assertion 보강의 영향 클래스만 재실행: `/private/tmp/mat279-final-independent-payload.log`, BUILD SUCCESSFUL **1m50s**. PostgreSQL24 + 자동 포함 Architecture19 =43건, 실패/오류/skip0. XML UTC 시각 PG11:49:46.667 / Architecture11:50:20.988. parser/migration은 그 사이 소스 변경이 없어 첫 실행 결과를 유지하며 중복 합산하지 않는다. test task 재실행으로 이전 parser XML은 현재 결과 디렉터리에서 대체됐지만 첫 실행에서 직접 읽은5건/0실패 근거를 여기에 보존한다.
- scoped ktlint PASS(3파일 입력 한정, 두 번째는 변경으로 실제 실행), `git diff --check` PASS. 초기 compile/runtime 실패 없음. 모든 Gradle은 공용 wrapper/동일 OrbStack 주소 및 max-workers1 사용. 잠금/다른 JVM/container/서버에 개입하지 않았다.

| 독립 검산 | 결과와 근거 |
| --- | --- |
| 계약·정규화·원본 | PASS — 2000/2001/2791·다국어 전체 내용, trim/blank/null, 실제 왕복/갱신/멱등성 및 합성 JSON 원본 전체 비교 |
| V131→V132 | PASS — actual current131→migrate1→current132, nullable/기존 전열 보존/재실행0. child 제품 diff는 V132만 |
| 실제 부모 Spring/Hikari 정책 | PASS(해당 경계) — 실제 BeanPostProcessor를 등록한 Spring context, single Hikari pool, DataSourceTransactionManager 사용. stagingRC/activeRC/page readOnlyRR에서6회 예열 및 정확한 서버준비 SQL 확인, 별도DDL 이후 동일PID 조회/후속query/commit |
| 실패 전파와 rollback | PASS — 선행 audit 쓰기 뒤 cached-plan 회복, 일반23505 전파 및25P02 확인, Spring rollback 후 별도 연결에서 선행 행 부재·기존행 유지. RR 업무오류 실험은 쓰기RR이며 읽기전용RR 성공 실험과 구분 |
| NEVER baseline | 재현 control — 3경로 모두0A000→25P02 유지. rollback 후 회복을 NEVER의 무중단 호환성PASS로 해석하지 않음 |
| 옛 VARCHAR2000 oracle | PASS — 실제 V131 원본 MetaField/String/길이2000/typeName 검증, 그 타입 Param·Query 유지 및 V132 후 Param길이2000 검증. Param 생성 API·MetaField coerce 수정은 기대값 약화가 아님 |
| 옛 타입 쓰기 | PASS — 같은PID/예열 Query로2791한글·다국어 direct execute 및 실제 batch(queries), 양쪽 INSERT/UPDATE commit 후 별도조회 전체 문자열2개씩 일치. stagingUPDATE는 보충경계이며 제품writer라고 주장하지 않음 |
| 스킬 QA/검증 무결성 | PASS — 실제DB·정책·transaction 사용, expected값 축소/engine/filter 우회 없음. 새 finding1건은 assertion 한 줄과 영향클래스 재실행으로 해소 |
| 범위·동일성 | PASS — 이 TEST 턴 편집은 계획과 PostgreSQL 테스트 assertion 한 줄. 기존 implement의 migration테스트 변경 보존. 제품5/5 및 migration/parser SHA 유지 |

검증 범위의 한계: Spring 관리 production policy/Hikari와 실제 JDBC transaction의 좁은 통합 검증이며 전체 서비스 진입부터의 E2E는 아니다. old datatype 검증은 실제 V131 MetaField/Param/Query 및 batch 경계이며 whole old binary/old generated source 빌드 실행은 아니다. 실제 운영 규모 DDL 잠금·부하·강제중단 복구는 미검증이다. 이 한계는 기존 승인 matrix와 일치한다.

잔여 gate: 별도 독립 REVIEW, 총괄 inspect full QC/coverage·Wiki Update Check·CI·최신dev/base 확인, MAT-277→278→279 순차dev 전달 및 선행 정책 배포 확인. 중단배포도구 설치/main·운영배포/과거재처리 금지 유지. 이 채팅은 commit/push/PR/merge/서버/외부 상태 변경을 수행하지 않았다.

최종 파일 SHA-256 (직접 재계산):
- `mate-api/src/main/resources/db/migration/V132__purchase_item_specification_text.sql`: `3ba28c9d8f9129adc6b74bb65d3f0738493702dd4ac19ab28220f37c65931ab5` — 기존 구현 검증과 동일.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/runtime/RuntimeJdbcPreparedStatementPolicy.kt`: `15869dec26df534629545bb8765fb4b87efd20c80c8e4a73819585d01fd81d63` — 기존 구현 검증과 동일.
- `mate-api/src/main/resources/db/migration/V130_1__bid_notice_contract_method_detail_provenance.sql`: `95b9904b1114ea2e0c3028aa67e9233a86ba2181b947ab8df8d3704e857ed343` — 기존 구현 검증과 동일.
- `mate-api/src/main/resources/db/migration/V130__bid_notice_contract_method_details.sql`: `59b32c88188b60abdb481525e865b5740d060d65de4232fbe8cdb74755931890` — 기존 구현 검증과 동일.
- `mate-api/src/main/resources/db/migration/V131__widen_bid_notice_lower_bound_rate.sql`: `6328e68e8372947d70988a7e99c5d3d5d7af0d36b921bcda885d54477a9ffc1b` — 기존 구현 검증과 동일.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemSpecificationMigrationTest.kt`: `81a8bfb709847e2887e95eb6faf24401a1f09c31cec82f00543315735065e4f6` — 기존 구현 검증과 동일.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemPostgresContractTest.kt`: `1ba369e2fcb5bdc0b911ea4931dc954de0787290e8630f6853562cb2409117d9` — TEST의 원본 JSON assertion 한 줄 보강 후 새 값.
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/purchaseitem/parser/NaraBidNoticePurchaseItemPayloadParserTest.kt`: `6a012c17f176bb146add06be868b4f4156e206ca5a64831df9ca61ff830fb8f4` — 기존 구현 검증과 동일.


## 최종 부모 통합 Independent REVIEW (2026-10-27)

**제품/테스트 REVIEW PASS. P0/P1/P2/P3 actionable 제품 finding 0건. 임시 QC supervisor는 별도 P2 1건 미해결이며 제품 PASS와 분리한다.**

- 실제 HEAD `e3e367edf5b3c654a799a5fb8b841aba424986d7`, parent `fb433958179e23083e70b5c3c96ecaea7a14d833`. parent 대비 working tree 전체 child diff는 승인5파일(계획/V132/테스트3)이다. HEAD 이후 migration 테스트와 원본 JSON assertion 보강까지 검토 대상에 포함했다.
- review launcher/refresh/check 및 필수6 Skill을 직접 재확인했다. 기록 label `mat279-final-parent-review-record` 승인/guard 후 계획만 추가한다. 제품/테스트/부모정책/이력/Git/서버/임시 launcher 수정·실행 없음. Gradle 재실행 및 대용량 사본 생성 없음.
- 계약은 이 채팅에서 앞서 직접 조회한 Linear MAT-279 goal/done_when/non_goals/risk_checks와 현재 승인 계획을 대조했다. 이번 Linear 재조회는 connector의 link_id 요구 오류로 실패했으므로 최신 외부 상태를 확인했다고 주장하지 않는다.

| 필수 관점 | 독립 판단 / 실제 코드 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS — 고유 제품 변경 V132:2–6 두 ALTER뿐. V130/130.1/V131/production policy는 parent 소유이며 child 변경 없음. migration 테스트:575–596에서 actual131→132/1건 확인. 같은 PID/서버 준비문/후속 query/commit, 업무 오류23505 전파와 rollback 검증을 아래 근거로 확인. |
| code-refactoring-refactor-clean | PASS — 변경된 production Kotlin 타입/함수 공집합. 두 저장 열의 타입 확장은 SQL, 정규화는 parser, writer/query는 adapter, cached-plan 복구 설정은 부모 policy가 소유. 테스트 helper는 pool/transaction 수명, SQL projection, 옛 metadata DML, 결과 비교로 구분되며 제품 책임 이동 없음. |
| mate-conventions-check | PASS — 새 migration만 추가, nullable/기존 이력 불변. Spring 관리 실제 policy/Hikari 및 DataSourceTransactionManager, DataSourceUtils release(:563–572), context close(:540–560), shared migration snapshot 사용. comment-function-contract/rule-ownership/flow/audit의 기존 검토 유지: 신규 production 함수 없음, V132 이유 주석 적합. |
| api-design-principles | N/A — URI/DTO/페이지/오류 HTTP 계약 무변경. |
| security-auditor | PASS — synthetic fixture만 사용, 원본/비밀 신규 노출 및 권한/외부 호출 변경 없음. 실제 jOOQ 바인딩·기존 저장 소유권 유지. 업무 오류를 삼키지 않는 assertion 확인. |
| qa-test-reviewer | PASS — 값 길이만이 아닌 전체 문자열/원본 JSON 비교. 현실 DB/정책/transaction과 반례 control 사용. Param API 및 MetaField 수정은 타입/길이/내용 기대값 약화가 아니다. 실행 증거 범위와 한계는 아래처럼 제한한다. |

### 검출력과 실행 증거
- parser 테스트:100–124는 2000/2001/2791/다국어·개행·emoji와 trim/null/blank 전체 값 검사. PostgresContractTest:1211 이후 실제 source→staging→final→query 두 수집 라운드/갱신/반복 finalize·complete 및 4행 검증; :1284는 원본 JSON 전체 비교로 앞뒤 공백까지 보존한다.
- migration:36–108은 이전 VARCHAR2000 실패 반례, 기존 SELECT * 전열 보존·nullable·긴 값·재실행0을 확인한다. V130.1/V131/V132의 소스와 build/resources/main bytes 일치 확인.
- warmed projection: staging/active/page SQL(:301–341)을 실제 adapter의 findStagingByTarget/findActiveItemsByNotice/page select와 대조했다. :599–624는 매번 PreparedStatement를 닫고 정확한 SQL의 pg_prepared_statements 존재를 확인한다. :450–462는 6회 예열/prepareThreshold5/autosave CONSERVATIVE/동일PID를 확인한다. staging·active RC 및 page readOnly RR 성공 후 query/commit 검증이며 whole service E2E는 아니다.
- 업무 오류(:463–489): 별도 audit 선행 쓰기→DDL→cached query 회복→23505→25P02→Spring rollback, 별도 연결에서 선행 쓰기 부재/기존 audit 보존. page 오류 실험은 쓰기 RR이고 성공 실험의 readOnly RR과 구분한다.
- NEVER(:344–420)는 0A000→25P02 재현/rollback 후 회복 control이다. 로그의 queryAndCommit=PASS는 명시적 rollback 이후 성공이며 NEVER 무중단 호환성을 뜻하지 않는다.
- 옛 타입(:130–298): V131 실제 MetaField의 String/typeName/length2000 및 migration 뒤 동일 Query Param 길이2000 유지. DSL.param(name,dataType)+Query.bind는 현재 API로 동일 타입에 값을 넣는 수정이다. legacySpecification(:202–207)는 coerce로 길이 소실을 막고 원본 metadata Field를 반환하며 String assertion을 추가한다. 2000 assertion을 제거하거나 현재 CLOB로 바꾸지 않았다.
- 옛 DML은 실제 writer의 set/onDuplicateKeyIgnore/active id+deleted_at 조건을 대조했다. 동일 Query의 직접 execute와 실제 batch(queries).execute를 각각 실행해 두 테이블 INSERT/UPDATE 후 별도 연결에서 2791한글·다국어 전체 값을 비교(:285–298). staging UPDATE는 보충 경계이고 whole old binary/old generated source 실행은 아니다.
- 현재 XML 직접 확인: PG24(11:49:46.667Z), Architecture19(11:50:20.988Z), migration5(11:47:55.887Z), 모두 failure/error/skip0. migration XML에서 세 success/세 businessFailure 및 NEVER control 로그도 직접 확인했다.
- 첫 `/private/tmp/mat279-final-independent-test.log`는 test/migrationTest 실제 실행 및 BUILD SUCCESSFUL 1m34s, 영향 재실행 `/private/tmp/mat279-final-independent-payload.log`는 test 실행 및 BUILD SUCCESSFUL 1m50s 확인. 첫 실행 parser5 XML은 후속 test task가 대체했으므로 이번 REVIEW가 그 XML을 직접 읽었다고 주장하지 않는다. parser5/총53은 독립 TEST의 당시 직접 확인 기록과 첫 성공 로그·불변 parser hash에 근거하며, 현재 직접 읽은48건 XML과 구분한다. 53과43은 중복 실행 집계이며 합산 unique 건수가 아니다.
- scoped lint init script는 승인된 세 파일 lint 입력만 제한. assertion/filter/engine 약화 없음. 새 제품 실패/검증 의문이 없어 Gradle 반복 실행하지 않았다.

### 별도 임시 supervisor 읽기 전용 검토
제품5파일 diff에 포함되지 않는 `/private/tmp/mat279-full-qc-supervisor.py`만 읽었다. 실행/수정하지 않았다.

| ID / severity | 위치 / 영향·근거 / 권고 / 처리 |
| --- | --- |
| QC-SUP-1 / P2 | :38–40 및 :47–50. Popen 성공 후 save('running')에서 파일 생성/쓰기/fsync/replace 오류가 발생하면 child.wait에 도달하지 않고 외부 except로 빠져 감독자가 종료된다. 자식은 자동 종료되지 않아 감독자만 사라지고 최종 종료 코드가 누락될 수 있다. error 상태도 gatePid를 보존하지 않는다. 자식을 얻은 뒤 상태 기록 실패와 무관하게 wait를 수행하도록 try/finally 또는 독립 오류 처리를 두고, gatePid/최종 종료 코드를 보존하도록 권고한다. kill·lock 우회·자동 재시도는 추가하지 않는다. 미수정/총괄 처리 판단 대기. |

- 정상 경로 확인: ROOT/명령/DOCKER_HOST 고정, shell=False argv, O_EXCL+O_NOFOLLOW 영구 claim으로 중복 실행 거절, LOG 'x' 생성, 공식 gradle-safe 1회 호출, child.wait, 작은 JSON 상태 atomic replace. global gate override/unlock/kill/실패 자동 재시도 없음. claim은 실패에도 남으므로 실패 뒤 자동 재실행하지 않는다.
- detached session 생성은 이 파일 안에 없고 호출자의 launch 책임이다. 이 리뷰는 실제 detached 실행 생존성 검증이 아니다. 완료 상태의 exitCode를 확인해야 하며 supervisor 프로세스 종료0만 QC 성공으로 해석하면 안 된다.

### 계약 / 인계 / 남은 제한
- done_when/risk_checks: 현재 좁은 계약의 긴 규격 전체 저장·조회/원본·정규화/기존값·nullable/갱신·멱등성과 부모 policy 경계 TEST/REVIEW PASS. allowed_files/non_goals PASS. 제품 finding 처리표 없음; QA 원본 assertion 보강은 이미 반영 및 영향 검증 완료. 임시 QC-SUP-1은 별도 미해결이다.
- 전체 QC/coverage/Wiki Update Check/CI 및 실제 최신 dev 기준 child diff 확인은 총괄 inspect 소유다. MAT-277 선행 policy 실제 테스트 배포 완료/readiness200UP/Flyway130.1, MAT-278 PR124 CI 진행 중은 총괄 전달 상태이며 이번 REVIEW가 서버/CI를 재조회한 결과가 아니다. 278 완료 전 279 병합 불가 및 277→278→279 순서 유지.
- whole old binary, 실제 운영 규모 DDL 잠금·부하·강제중단 복구, 279 일괄 배포 안전성은 주장하지 않는다. rollback은 확장 schema를 유지하는 application revert다. 중단배포도구 설치/main·운영배포/과거재처리 제외. 이전 기록의 Infra 설치 대기는 최신 지시의 선행 policy 배포 순서로 대체하며 중단배포도구 설치를 새 gate로 요구하지 않는다.

직접 재계산한 검토 대상 SHA-256:
- `mate-api/src/main/resources/db/migration/V130__bid_notice_contract_method_details.sql`: `59b32c88188b60abdb481525e865b5740d060d65de4232fbe8cdb74755931890`
- `mate-api/src/main/resources/db/migration/V130_1__bid_notice_contract_method_detail_provenance.sql`: `95b9904b1114ea2e0c3028aa67e9233a86ba2181b947ab8df8d3704e857ed343`
- `mate-api/src/main/resources/db/migration/V131__widen_bid_notice_lower_bound_rate.sql`: `6328e68e8372947d70988a7e99c5d3d5d7af0d36b921bcda885d54477a9ffc1b`
- `mate-api/src/main/resources/db/migration/V132__purchase_item_specification_text.sql`: `3ba28c9d8f9129adc6b74bb65d3f0738493702dd4ac19ab28220f37c65931ab5`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/runtime/RuntimeJdbcPreparedStatementPolicy.kt`: `15869dec26df534629545bb8765fb4b87efd20c80c8e4a73819585d01fd81d63`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemSpecificationMigrationTest.kt`: `81a8bfb709847e2887e95eb6faf24401a1f09c31cec82f00543315735065e4f6`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePurchaseItemPostgresContractTest.kt`: `1ba369e2fcb5bdc0b911ea4931dc954de0787290e8630f6853562cb2409117d9`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/purchaseitem/parser/NaraBidNoticePurchaseItemPayloadParserTest.kt`: `6a012c17f176bb146add06be868b4f4156e206ca5a64831df9ca61ff830fb8f4`
- `/private/tmp/mat279-full-qc-supervisor.py`: `b98d559f725d4e00b91d2f6c513277e30be0a774721af46cc88c656bc3d6f219`
