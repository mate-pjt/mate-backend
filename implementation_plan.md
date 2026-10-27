---
status: approved
readiness: ready
active_track: MAT-277-contract-method-grade
linear_issue: MAT-277
repository: mate-backend
parent_issue: MAT-276
---

# MAT-277 — backend: 제한경쟁 등급과 원문 분리 보존

> 현재 실행 계약: 문서 끝의 **추가 승인 — Cutover probe 소수 버전 호환**을 함께 적용한다. 해당 회귀 해결 전 full QC는 FAIL이다.  **2026-10-27 재승인 계약 — mixed-writer 호환 보완**과 **추가 승인 — Backend 소유 JDBC prepared statement 정책**을 우선한다. 현재 구현 근거는 문서 끝의 최종 self-audit다. 이전 PASS는 이번 보완의 검증 결과가 아니다. 중단 배포 설치 선행조건은 폐기했다.

## 승인과 실행 경계
2026-10-26 사용자 승인(MAT-276 및 총괄 전달): 세 수정의 설계 확정→구현→독립 테스트·리뷰→commit·PR·dev 병합까지 단계별 재승인 없이 진행한다. dev 테스트환경 자동 배포 포함, main·운영 배포 제외. 범위 밖 변경은 이 승인에 포함하지 않는다. 이 채팅은 design만 수행했다. 제품 코드/테스트/commit/push/PR/병합은 수행하지 않았다.
이 계획은 위 승인 안의 세부 설계로 approved/ready다. 구현 채팅은 workflow implement 시작 후 전략·step 기록을 승인 근거와 연결하고 각 step 검증/완료 및 self-audit를 생략하지 않는다.

- worktree: /Users/sanghoon/.codex/worktrees/mat-276-ingestion-design/mate-backend
- branch: codex/MAT-277-contract-method-grade
- 조사/초기 branch base: f3e8f8d55a4827230269d5a0e5f6da195deebd2d (origin/dev)
- migration 예약: V130__bid_notice_contract_method_details.sql; V130(MAT-277)→V131(MAT-278)→V132(MAT-279) 순서로 dev 병합.
- 기능 dependency 없음. 순차 작업으로 공유 파일 충돌을 피한다. 이후 child 시작 때 앞 child가 병합된 최신 dev를 base로 사용하고 실제 SHA를 갱신한다. 다른 작업이 번호를 선점하면 적용되지 않은 파일의 예약만 재조정한다.
- primary checkout의 SES branch/dirty 파일은 건드리지 않는다. 추가 worktree는 만들지 않는다.
- 미래 child의 plans/ 문서는 이 worktree의 미커밋 인계 자료다. 해당 child 차례에 design launcher/guard 후 root implementation_plan.md로 옮겨 활성화한다. 다른 child 계획을 현재 PR에 포함하지 않는다.

## 실제 Linear 계약과 대조
범위 원천은 [MAT-277](https://linear.app/mate-pjt/issue/MAT-277) 및 parent다. 이 문서는 내부 파일·명령 세부사항을 위임받은 실행 계약이다. 외부 이슈에는 기능·진행 요약만 남기라는 사용자 지침에 따라 내부 상세 정보는 여기만 기록한다.

| 실제 이슈 항목 | 로컬 구체화 |
| --- | --- |
| goal / done_when | 아래 저장 계약을 만족하고 독립 test/review 통과 |
| non_goals | 과거 실패 재처리·대량 재수집, DB 초기화·이력 삭제, 업종보류 18개 정상정책 변경, 권한/운영설정, main/운영배포, API/Frontend 변경 제외 |
| allowed_files | 아래 파일 allowlist로 한정 |
| risk_checks | 아래 경계/왕복/보존 검증 |
| validation_commands | 공식 gradle-safe 집중 검증 및 inspect full QC |
| dependency | 기능상 독립, migration 및 dev 병합은 MAT-277→278→279 |

## 저장 계약과 책임
기존 enum exact match 유지. 기존 trim/30자/제어문자 검증 뒤 ^제한경쟁\([1-7]등급\)$만 추가 허용. 임의 괄호 제거/startswith 금지. contractMethodGrade: Int?, contractMethodRaw: String?를 parser result→parsed item→upsert mapper/command→BidNotice→persistence insert/update/read에 전달한다. DB nullable contract_method_grade SMALLINT, contract_method_raw TEXT 추가. grade는 NULL 또는 1..7이고 non-null grade에는 contract_method='LIMITED'가 반드시 있어야 한다(SQL NULL 우회 금지). raw는 trim 이전 원문 문자열을 그대로 보존하며 기존 전체 source JSON 보존도 유지한다. 기존 행은 두 필드 NULL, backfill 없음. 등급→무등급 갱신은 grade를 NULL로 지우고 raw를 최신 값으로 교체한다. 기본 계약방법 필터 동작 유지. 공개 DTO/API/자동 참가자격 판정 변경 없음.

외부 표현 해석은 기존 application parser가 소유한다. 일반 enum LIMITED를 추가 enum으로 분할하지 않는다. application port command와 순수 domain 모델에 nullable 상세값을 전달하고 SQL/jOOQ는 persistence adapter 안에 둔다. 기존 sourceVersionAt 갱신 우선순위와 upsert 트랜잭션을 유지한다. 기존 enum 비교 실패 메시지에 원문 값을 더 노출하지 않으며, 수정하는 오류 경로는 필드명/오류코드 중심으로 유지한다.

지원 문자열 범위의 참고 근거: [조달청 등급별 유자격자명부 안내](https://www.pps.go.kr/kor/bbs/view.do?bbsSn=2307100014&key=00634)의 7등급 분류 및 확인된 1·5·7 표본. 이는 참가자격 정책 구현이 아니라 명시적 입력 수용 범위다.

## 허용 파일
- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V130__bid_notice_contract_method_details.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/parser/NaraBidNoticeListDisplayMetadataNormalizer.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/parser/NaraBidNoticeListPayloadParser.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/parser/NaraBidNoticeListParsedItem.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/NaraBidNoticeUpsertCommandMapper.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/command/BidNoticeUpsertCommand.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNotice.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePersistenceAdapter.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/parser/*Test.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/NaraBidNoticeUpsertCommandMapperTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeTest.kt` (실제 기존 경로로 정정)

해당 이슈 계획 파일 자체의 수정은 허용한다. jOOQ 생성물은 기존 build 경로에서만 생성하고 수동 편집/별도 커밋하지 않는다. 테스트 supporting fixture가 반드시 필요하면 위 경로의 테스트 안에 synthetic 데이터로 작성한다. 광범위 format이나 주변 코드 정리는 제외한다.

## Coding steps
실행 승인 근거: MAT-276의 2026-10-26 사용자 일괄 승인. 구현 에이전트가 직접 적용한다.
전체 전략 label `MAT-277-approved-slice`; step labels `schema-details`, `normalization-flow`, `focused-audit`.
대안인 enum 확장/괄호 일괄 제거는 기존 필터 또는 미지 표기 거절 계약을 깨므로 사용하지 않는다.
1단계는 nullable 컬럼과 command/domain 필드 추가, 등급 제거를 포함한 domain 갱신을 담당한다.
검증: `.agents/bin/gradle-safe compileKotlin -Pkotlin.daemon.jvmargs=-Xmx4g`.

1. V130 nullable 컬럼/grade 제약과 domain/command 상세필드 추가. 기존 호출자 nullable 기본값 호환과 jOOQ compile 확인.
2. 정상등급 정규화, trim 이전 원문 전달, parsed item→mapper→insert/update/read 연결. enum 기본값/등급 제거/기존 version 우선순위 확인.
3. 집중 회귀와 실제 PostgreSQL 왕복 검증, 변경 함수별 주석 계약 검산, implementation self-audit PASS/FAIL/N/A 작성.
각 step의 상세 전략·focused validation·완료 기록을 남긴 뒤 다음 step으로 간다. 테스트 채팅은 구현자의 설명과 별개로 diff를 분석하여 자체 matrix를 작성한다.

## 위험과 검증
1단계 완료: V130 적용 및 jOOQ 생성/compileKotlin PASS(4m17s). 최초 sandbox 캐시 접근과 기본 Docker socket 실패는 환경 오류로 분류했다.
현재 로컬 Docker context는 OrbStack이며 기본 /var/run/docker.sock은 사라진 Desktop socket을 가리킨다.
이후 검증에는 `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock` 환경값을 명시한다. daemon/container/lock 제거는 하지 않았다.
2단계 전략: 기존 검사를 유지한 exact 등급 해석과 원문 보존, nullable 전달, INSERT/UPDATE/read 연결. DB에서는 Int를 SMALLINT로 cast하여 Kotlin 숫자 축소에 의한 잘못된 등급 허용을 방지한다.
집중 검증은 기존 normalizer/parser/mapper/persistence 테스트이며 오류 문자열 기대값만 원문 비노출 계약에 맞춘다.

1..7 모두 성공, 0/8/01/음수/다중괄호/공백내부/접미사/unknown 거절, 기존 계약방법 유지. 원문 외곽 공백 보존. 실제 PostgreSQL insert/update/read, 등급 제거, 기존 행 null, enum 필터 회귀.

집중 명령(repository root에서 실행):
```bash
.agents/bin/gradle-safe test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*NaraBidNoticeListPayloadParserTest' --tests '*BidNoticePersistenceAdapterTest'
git diff --check
```
신규 migration 테스트 클래스는 step에서 실제 생성한 뒤 실행하며 다른 이름을 선택하면 계획/명령을 같이 맞춘다. 계획에 테스트 이름이 있다고 실행/통과했다고 간주하지 않는다.

inspect full QC:
```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```
모든 Gradle/compile/codegen은 gradle-safe만 사용한다. 공통 lock이 사용 중이면 기다리며 기존 JVM/container/잠금 파일은 건드리지 않는다. 격리 Testcontainers DB만 사용한다. design에서는 Gradle을 실행하지 않았다.

## 실패·재시도·동시성·보안·rollback
2단계 완료: 기존 normalizer/parser/mapper/persistence 집중 검증 PASS(3m17s), production 및 test compile 포함.
3단계 전략: 승인된 등급/원문/최신성/제약 계약의 focused regression을 기존 테스트에 추가한다.
normalizer와 parser/mapper 전달, 실제 PostgreSQL 왕복·등급 제거·stale 보존·SQL NULL 차단·정수 축소 방지를 검증하며 함수별 주석 감사 및 최종 self-audit를 남긴다.
기존 domain 테스트 경로의 누락된 `entity` 구간만 정정했다. 기능/파일 종류 범위 확대가 아니다.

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

## 구현 완료 및 focused validation — 2026-10-26

작업 branch/base는 위와 동일하다. 복구 snapshot은 히스토리에 포함하지 않았고 commit/push/PR/merge를 수행하지 않았다.
workflow implement/check, strategy 승인, `schema-details`→`normalization-flow`→`focused-audit` 승인/guard/검증/완료 기록을 사용했다.
모든 승인은 MAT-276에 기록된 사용자 일괄 승인에 근거한다. 작업 도중 worktree 소실은 총괄의 공식 복구 이후 같은 경로에서 재개했다.

변경 경계: production Kotlin 7파일, 새 V130 1파일, 기존 focused test 4파일, 이 계획 파일.
domain 테스트 경로 정정 외 기능 범위 차이 없음. 원문 오류 노출 제거는 승인 계획의 보안 계약이다.
`plans/MAT-278`와 `plans/MAT-279`는 미추적 인계 자료로 유지했으며 복구 snapshot blob과 동일함을 확인했다
(각각 `5fa376ec62755d8866409059aebc5622b923abff`, `3cdf516c1e6a43cd45956f61f3e88f0be8fd8897`). 현재 PR 대상이 아니다.

최종 집중 명령은 repository root에서 아래와 같이 실행했다.
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintCheck test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*NaraBidNoticeListPayloadParserTest' --tests '*NaraBidNoticeUpsertCommandMapperTest' --tests 'kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePersistenceAdapterTest' --tests 'kr.co.mate.mate_api.domain.bid.entity.BidNoticeTest' --tests '*BidNoticeQueryPersistenceAdapterTest.findPublicRowPage_appliesDateAmountAndContractFilters' -Pkotlin.daemon.jvmargs=-Xmx4g
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintCheck
git diff --check
```

- 1단계: V130까지 fresh PostgreSQL migration, jOOQ 생성, compileKotlin PASS(4m17s).
- 2단계: 기존 normalizer/parser/mapper/persistence 집중 검증 PASS(3m17s).
- 3단계 첫 검증: 157건 중 JSON fixture의 이중 중괄호 1건 실패. production에 도달하기 전 fixture 구성 문제를 수정했다.
- 최종 집중 test: 158건, failure/error/skipped 모두 0. normalizer 30, parser 38, mapper 11, persistence 56, domain 3, 기존 query 필터 1, 자동 포함 ArchitectureTest 19.
- 함께 실행한 ktlintCheck는 새 줄의 줄바꿈/import 순서에서 실패했다. apply_patch로 해당 줄만 정리한 뒤 ktlintCheck PASS(30s).
- 테스트 통과 뒤 변경은 줄바꿈/import 순서뿐이며 동작 변경은 없다. 최종 diff whitespace 검사 PASS.
- 로그: `/private/tmp/mat277-step2.log`, `/private/tmp/mat277-step3.log`, `/private/tmp/mat277-final.log`, `/private/tmp/mat277-lint.log`.
- 테스트 근거: `mate-api/build/test-results/test/TEST-*.xml`, `mate-api/build/reports/tests/test/index.html`.

## Independent test matrix — MAT-277-independent-db

MAT-276의 단계별 재승인 없는 사용자 승인에 따라 test workflow가 독립 작성했다.
새 허용 경로: `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeContractMethodMigrationTest.kt`.
같은 공고 저장 컴포넌트의 V129→V130 기존 데이터 보존을 실제 PostgreSQL에서 증명하려면 별도 migration fixture가 필요하다.

| 위험 | 반례·경계 및 검증 경계 |
| --- | --- |
| P1 입력 호환 | 기존 enum 전체, 1..7 성공, 0/8/01/음수/내부 공백/접미사/비문자 거절 — normalizer/parser |
| P1 전달·보존 | 공백 포함 raw 및 grade를 실제 parser→command→adapter→DB→domain 조회로 검증 |
| P1 갱신 | 최신 무등급은 제거, 동일/과거 버전은 유지, invalid 최신 upsert 요청은 원래 행 보존(INSERT 선행 거절) |
| P1 DB 제약 | 1..7, 범위 밖 값, LIMITED 이외/SQL NULL 우회 거절, nullable 기존 호출 호환 |
| P1 업그레이드 | V129 synthetic 기존 행의 모든 기존 컬럼을 V130 이후 비교, 신규 컬럼 NULL, 재실행 무변경 |
| P1 API 비노출 | 공개 DTO/mapper의 원문 필드 부재 정적 확인 및 기존 공개 controller 회귀 |

Focused command: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintCheck test --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*NaraBidNoticeListPayloadParserTest' --tests '*NaraBidNoticeUpsertCommandMapperTest' --tests '*BidNoticePersistenceAdapterTest' --tests '*BidNoticeContractMethodMigrationTest' --tests 'kr.co.mate.mate_api.domain.bid.entity.BidNoticeTest' --tests '*BidNoticeQueryPersistenceAdapterTest.findPublicRowPage_appliesDateAmountAndContractFilters' --tests '*BidNoticeQueryControllerTest' -Pkotlin.daemon.jvmargs=-Xmx4g`.

Migration focused command: `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe migrationTest --tests '*BidNoticeContractMethodMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`.
일반 `test`는 `*MigrationTest.class`를 제외하므로 위 전용 작업의 XML을 별도로 확인한다. 일반 test 명령에 migration 클래스 필터를 넣는 것만으로 실행을 보장하지 않는다.

## Implementation self-audit

Linear MAT-277/276와 승인 계획을 최종 path-scoped diff 및 위 실행 결과에 재대조했다. 미해결 FAIL 없음.

| Area | 판정과 근거 |
| --- | --- |
| Approved contract | PASS — normalizer의 기존 requiredText 검사 후 exact enum 또는 1~7 정규식만 허용. raw는 stringValue 원문. parser→parsed item→mapper→command→SQL insert/update→domain read까지 두 필드 전달. 독립 test/review는 다음 단계이며 이 보고가 그 승인을 대체하지 않는다. |
| Scope | PASS — 위 허용 경계만 수정. V130 신규 추가, 기존 migration/enum/API/Frontend/참가자격 판정/18개 보류 정책/운영/과거 회차 불변. 후속 계획 blob 일치. |
| Responsibilities | PASS — 외부 해석은 display normalizer, 조합은 payload parser, 전달은 mapper/command, SQL은 persistence adapter. 변경된 production 타입 전체를 읽고 별도 책임 추가나 불필요한 coordinator가 없음을 확인. |
| Dependency direction | PASS — domain은 순수 Kotlin, port command에 jOOQ 없음, 생성 컬럼은 adapter 내부에서만 사용. ArchitectureTest 19건 PASS. |
| Data and invariants | PASS — V130 nullable/no backfill, grade 1..7 및 LIMITED non-null CHECK. DB NULL 우회와 65537→1 축소 우회 거절, 등급 제거/원문 교체/이전·같은 버전 보존이 실제 PostgreSQL에서 PASS. 기존 계약방법 필터 PASS. |
| Failure and lifecycle | PASS — 기존 transaction/row lock/sourceVersionAt/rollback 구조 불변. invalid grade 쓰기는 DataIntegrityViolationException으로 거절되고 행 0건. 새 retry/resource/lifecycle 없음. |
| External and framework contract | PASS — synthetic JSON의 공백 원문과 exact 문자열 검증, jOOQ SMALLINT 생성과 SQL cast 및 Short→Int 조회를 실제 PostgreSQL에서 확인. 공개 DTO에 새 필드 없음. |
| Function documentation | PASS — 아래 변경 함수별 판정 및 필드/SQL 주석으로 전체 comment policy 적용. |
| Maintainability | PASS — 단일 정규식, 기존 enum 유지, 별도 서비스/의존성/수동 생성 코드 없음. nullable 기본값으로 기존 생성자 호환. 타입 축소 이유는 SQL adapter에 기록. ktlintCheck PASS. |
| Validation integrity | PASS — 158건 성공, 실제 normalizer/parser/mapper/domain/PostgreSQL 검증. 기존 오류 기대값 변경은 입력 원문 비노출 승인에 근거하며 기존 성공/거절 조건을 완화하지 않음. 실패 fixture/스타일 수정 기록 보존. |
| Residual risk | PASS — fresh schema와 현재 schema 왕복 검증 완료. 기존 데이터가 많은 V129→V130 업그레이드 시간/DDL lock·rewrite 영향은 측정하지 않았고 운영 접근 없음. 독립 test/review 및 inspect full QC는 미실행으로 명시한다. |

### 변경 production 함수별 주석 판정

정책 원본 `.agents/rules/10_code_comments.md` 전체와 `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit` 적용 결과다.

| 함수 | 판정과 근거 |
| --- | --- |
| `NaraBidNoticeListDisplayMetadataNormalizer.normalize` | PASS — public KDoc에 입력과 성공/실패 반환을 설명. 기존 문자열 검사 후 exact 해석 이유를 소유 계층에 기록. |
| `NaraBidNoticeListPayloadParser.parseBusinessItem` | PASS — 기존 private KDoc의 공고 검증/실패 계약 유지. 표시·공식 정보·기준 시각 확인 후 조합 순서를 본문 주석으로 명시. |
| `NaraBidNoticeListParsedItem.toUpsertCommand` | PASS — 기존 public extension KDoc의 receiver/return 계약 유지. 새 필드는 정책 판단 없는 1:1 전달이므로 규칙을 중복 복제하지 않음. |
| `BidNotice.update` | PASS — public KDoc과 @param에 최신성 판단을 마친 공고로 교체하며 누락 상세값도 제거함을 명시. |
| `BidNoticeUpsertCommand.toInsertQuery` | PASS — private SQL KDoc에 Clock/INSERT와 DB SMALLINT 변환의 축소 우회 방지 이유를 기록. |
| `BidNoticeUpsertCommand.toUpdateQuery` | PASS — private SQL KDoc에 기준 시각/변경 전 행 의미와 null SET/DB 범위 검사 수단을 기록. |
| `BidNoticesRecord.toDomain` | N/A (KDoc 생략) — private 1:1 mapper이며 DB가 검증한 nullable Short를 Int로 넓히고 raw를 복사한다. 추가 정책/상태 전이/부작용이 없고 null 의미는 domain 필드가 소유. |

생성자에 추가한 property/accessor는 compiler-generated 함수이므로 함수 KDoc 대상이 아니다. nullable 상세 의미는 domain/command/parsed result 필드에 기록했다.

인계: 구현 및 focused validation/self-audit 완료. 독립 test workflow로 넘길 수 있다. Linear는 In Progress 유지.
장기 문서 영향 후보는 계약방법 정규화·원문 저장 계약이며 최종 Wiki Update Check는 inspect가 판단한다. 장기 문서는 수정하지 않았다.

## Independent test 결과 — 2026-10-26

실제 Linear MAT-277은 In Progress이고 본문의 goal/done_when/non_goals/allowed_files/risk_checks/validation_commands를 직접 대조했다.
Linear shared context 도구는 서버에서 not found를 반환했으므로 근거로 사용하지 않았다.
test/check/refresh-rules와 matrix approve/guard를 수행했다. 승인 근거는 MAT-276 사용자 일괄 승인이다.
unit-testing-test-generate, spring-test-implementer, qa-test-reviewer를 적용했다.

| Matrix | 결과와 실제 근거 |
| --- | --- |
| 입력 호환 | PASS — normalizer 30, parser 38, mapper 11. enum 전체와 명시적 1..7, 미지 표기/길이/타입 및 raw 보존 |
| 전체 전달 | PASS — `upsertAll_parsedContract_preservesDetailsAcrossRealBoundaries`: 실제 Spring parser→mapper→command→PostgreSQL→domain 조회, trim 전 원문과 7등급 비교 |
| 갱신·보존 | PASS — 최신 무등급 제거, 동일/과거 유지. 추가 `upsertAll_invalidNewerGrade_preservesOriginalRow`의 0/8/65537 최신 upsert 요청의 선행 INSERT 실패 후 기존 모든 컬럼 비교 |
| DB 제약 | PASS — persistence 60건 중 1..7 왕복, 0/8/음수/65537 거절, NULL 또는 GENERAL+grade SQL UPDATE 거절. nullable 기존 호출 회귀 |
| 업그레이드 | PASS — `BidNoticeContractMethodMigrationTest` 1건. V129에 NULL/LIMITED/GENERAL synthetic 행을 먼저 넣고 V130 적용 후 기존 모든 컬럼·행 수 보존, 신규 상세 NULL, 재실행 0 migration 및 행 무변경 |
| API 비노출·필터 | PASS — input adapter/port result/response mapper에 새 raw/grade 필드 없음. controller가 domain을 직접 반환하지 않고 result→response를 사용함을 확인. 공개 controller 26건, 기존 계약방법 SQL 필터 1건 회귀 통과. 원문 비노출의 직접 근거는 정적 경로 확인이며 새 보안 E2E 테스트라고 주장하지 않는다. |

실제 실행 결과:
- `ktlintCheck test` 집중 명령: BUILD SUCCESSFUL (1m47s), XML 212 tests / 0 failures / 0 errors / 0 skipped.
- 필터 wildcard로 Admin/Related controller 및 Related persistence 기존 회귀도 포함되었다. ArchitectureTest 19건도 포함된다.
- 일반 `test`가 migration 클래스를 제외하는 설정을 XML 집계에서 발견했다. 별도 `migrationTest --tests '*BidNoticeContractMethodMigrationTest'` 실행: BUILD SUCCESSFUL (11s), XML 1 test / 0 failures / 0 errors / 0 skipped. 필수 DB 검사의 최종 skip 없음.
- 코드/테스트 실패 및 복구 수정 없음. 최초 일반 test 필터만으로 migration 실행을 보장하지 못했던 검증 명령을 보완했다.
- `git diff --check` PASS. test가 추가/수정한 Kotlin은 최초 검증 뒤 변경하지 않았다.
- 재현 명령은 위 independent matrix의 두 명령을 사용한다. 로그 `/private/tmp/mat277-independent-test.log`, `/private/tmp/mat277-independent-migration.log`.
- XML: `mate-api/build/test-results/test/TEST-*.xml`, `mate-api/build/test-results/migrationTest/TEST-kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeContractMethodMigrationTest.xml`.

보강 diff는 기존 BidNoticePersistenceAdapterTest 49줄 추가(실제 전달 1건, invalid 최신 갱신 3건), 새 migration test, 이 계획 기록이다. 제품 코드는 test 단계에서 변경하지 않았다.
QA 검산: 실제 대상 parser/adapter/DB를 mock하지 않았고, 행 전체 비교로 부분 갱신·데이터 손실을 탐지한다. synthetic 입력만 사용하고 기존 shared PostgreSQL snapshot 격리 방식을 재사용한다.
후속 plans/MAT-278 및 MAT-279의 blob은 구현 인계의 두 hash와 일치하며 수정하지 않았다.
미해결 FAIL 및 production finding 없음. 독립 review로 인계 가능하며 이 결과는 review/inspect 완료를 의미하지 않는다.
inspect full QC는 위 `clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`를 gradle-safe 및 OrbStack 환경으로 실행한다. 본 test workflow는 집중 검증만 수행했다.
잔여 한계: synthetic 소량 데이터 업그레이드 검증이며 운영 규모 DDL lock/처리시간은 측정하지 않았다. 운영 접근, 과거 재처리, 외부 상태 변경, commit/push/PR/merge, 장기문서 수정 없음.


## Independent review 결과 — 2026-10-26

지정 worktree / base f3e8f8d55a4827230269d5a0e5f6da195deebd2d에서 review, refresh-rules, check를 실행했다.
Linear MAT-277 계약과 In Progress 상태, 승인 계획, 변경 production 7타입 전체, V130, 테스트 diff/XML을 직접 검토했다.
Linear get_agent_context는 서버 not found로 근거에서 제외했다. 필수 6개 review Skill을 순서대로 적용했다.

### Finding 처리표

| ID / severity | 위치 / 근거 / 영향 | 처리 |
| --- | --- | --- |
| R1 / P2 | implementation_plan.md Independent test matrix/결과의 invalid 최신 UPDATE 표현. BidNoticePersistenceAdapterTest.kt:144는 upsertAll 호출이며 adapter:99의 선행 INSERT에서 실패한다. 실제 XML 오류 SQL도 INSERT다. UPDATE 실행 후 rollback 검증이라는 해석은 증거보다 강하다. | 수용·해결: 최신 upsert 요청 거절 및 기존 전체 행 보존으로 기록 정정. 제품/테스트 수정 불필요. |

MAT-276 일괄 승인과 리뷰 요청의 in-scope 수정 권한에 따라 approve review-fixes/guard edit MAT-277-review-evidence를 실행했다.
계획만 수정했으며 제품 finding 및 잔여 P0/P1/P2 없음. 총괄은 PR decision document에 R1 수용 근거를 옮긴다.

### 계약 및 필수 관점 판정

| 항목 | 판정 / 독립 근거 |
| --- | --- |
| done_when | PASS — 기존 requiredText 뒤 exact enum 또는 matchEntire 1..7만 허용. unknown/잘못된 타입·길이·등급 거절, 기존 계약방법/필터 유지. |
| risk_checks: 원문·등급 | PASS — trim 전 stringValue가 parser→mapper→command→SQL insert/update→domain read로 전달된다. 실제 parser→DB 왕복과 1..7 assertion 확인. |
| risk_checks: 잘못된 등급 | PASS — V130 범위 및 LIMITED non-null CHECK, SQL cast로 Int 축소 우회 차단. 0/8/65537 최신 요청 거절·전체 기존 행 보존. UPDATE 실패 경로 실행의 증거로 취급하지 않는다. |
| risk_checks: 갱신·보존 | PASS — 최신 무등급은 NULL SET와 raw 교체, 동일/과거는 기존 상세 보존. sourceVersionAt WHERE, row lock, transaction 구조 불변. |
| migration | PASS — nullable 두 컬럼과 CHECK만 추가. 전용 migrationTest에서 V129 NULL/LIMITED/GENERAL 3행의 전체 이전 컬럼/행수 보존, 새 값 NULL, Flyway 재실행 no-op 확인. |
| non_goals / scope | PASS — 참가자격·화면/API·과거 재처리·운영·권한 변경 없음. 후속 plans/MAT-278 및 MAT-279는 수정/PR 대상에서 제외. |
| code-review / 책임 응집도 | PASS — normalizer는 외부 표시 해석, parser는 envelope/item 검증·조합·실패 분리, mapper는 저장 요청 변환, command/parsed item은 경계 데이터, domain은 공고 상태 교체, persistence는 잠금·조건부 저장·기본 상태 초기화·조회 변환. 전체 함수의 소유권과 변경 이유를 검토했으며 이번 diff에 추가 분리 필요성 없음. |
| Mate 규칙·주석 | PASS — jOOQ는 adapter, port/domain은 순수 타입, 기존 Clock/transaction 유지. 변경 함수의 KDoc/흐름/NULL·축소 방지 주석 및 self-audit 생략 근거를 10_code_comments 전체와 대조. |
| API | N/A — HTTP URI/DTO/error contract 변경 없음. 새 필드 참조는 내부 7 production 파일에 한정되고 공개 controller는 result→response 변환 사용. |
| security | PASS — exact 입력, SQL 값 바인딩, 새 로그/외부 호출/권한 없음. 원문 공개 DTO/오류문 추가 없음. |
| QA | PASS — 실제 parser/mapper/PostgreSQL과 전체 row 비교, 경계값 assertions 확인. 일반 test의 migration 제외와 전용 XML을 별도 확인. coverage 설정 변경 없음. R1 증거 범위 정정 완료. |

### 검증과 inspect 인계

리뷰에서 XML 직접 집계: test 212, migrationTest 1; failures/errors/skipped 모두 0.
기존 실행 로그의 BUILD SUCCESSFUL 및 ktlintCheck 완료와 실제 test 이름/assertion을 대조했다.
리뷰 자체 실행은 workflow check, 정적 검토, XML 집계, git diff --check다. 제품/테스트 변경이 없어 Gradle은 재실행하지 않았다.
미검증: 운영 규모 DDL lock/시간, full clean build 및 coverage QC. inspect에서 gradle-safe clean build jacocoTestCoverageVerification과 Wiki Update Check를 수행한다.
장기 문서는 mate-docs 라우터와 source-payload-processing을 읽기만 했다. 문서 갱신 최종 판정은 inspect 소유다.
primary backend checkout 사용/변경, commit/push/PR/merge/배포/수집/재시작, Linear 외부 상태 변경 없음.
결론: R1 기록 정정 후 review PASS, 총괄 inspect 인계 가능.

## 2026-10-27 재승인 계약 — mixed-writer 호환 보완 (현재 실행 원천)

이 절이 앞의 설계·구현·test/review PASS 기록과 충돌하면 이 절을 우선한다. 앞 기록은 HEAD 98314a1의 당시 결과이며 mixed-writer 안전성을 증명하지 않는다. 기존 제품 테스트/CI 성공은 이번 수정 후 재검증을 대체하지 않는다.

### 승인·범위·출시 경계
사용자 최신 명시 승인(총괄 전달, 2026-10-27): 구버전과 신버전이 함께 떠 있어도 호환되도록 MAT-277 수정→독립 테스트·리뷰→MAT-277→278→279 dev 병합. 단계별 재승인 면제 유지. 중단 배포 스크립트 설치 금지, 운영 배포 금지. 별도 설치·구버전 종료·HTTP 차단은 선행조건이나 해결책이 아니다. 이전 인계의 Infra 설치 대기 조건을 폐기한다.
이번 design은 root 계획만 수정한다. 제품·테스트·commit/push/PR/병합·서버조회/설정·기존 실패 재처리 없음. 구현은 별도 implement 채팅이 맡는다. 기존 기능 범위(1..7 명시적 등급/LIMITED/raw 보존), API/Frontend·참가자격·18개 업종보류 정책은 유지한다.

### 확인한 근거와 migration 선택
- 현재 branch codex/MAT-277-contract-method-grade, HEAD 98314a1ba31c0086a31b2cf44ddf2148b070afdd. 원격 ls-remote 재확인: dev f3e8f8d55a4827230269d5a0e5f6da195deebd2d, main 2d991b487d06041626ad78f3e84928f14ce56bc3, PR branch HEAD 동일.
- V130은 이 PR에서 추가됐고 dev/main에는 미반영이다. 기존 migration test는 격리 DB 적용을 증명한다. 공유 DB schema history는 조회하지 않았으므로 '어떤 DB에도 V130 미적용'이라고 단정할 수 없다. 따라서 V130 수정/rename/repair는 하지 않는다.
- 새 파일 V130_1__bid_notice_contract_method_detail_provenance.sql을 추가한다. Flyway 130.1로 V130 다음·V131 이전에 실행된다. V131 MAT-278, V132 MAT-279, V133 MAT-254 예약은 유지한다.
- Flyway 공식 버전 규칙: https://documentation.red-gate.com/fd/versioned-migrations-273973333.html (점/underscore 버전과 숫자 순 정렬). 저장소 실제 Flyway에서 129→130→130.1→131→132 순서도 migrationTest로 검증한다.
- V130 기존 데이터에는 새 provenance를 추정해 backfill하지 않는다. 기존 grade/raw는 그대로 남기고 provenance 미확인으로 읽는다. 이 선택은 기존 값 삭제·실패 재처리 없이 적용 DB에도 전진 migration을 제공한다.
- V131 이상만 이미 적용된 영구 DB가 별도로 발견되면 130.1이 정상 순서로 적용된다고 가정하지 않는다. outOfOrder/repair/DB 초기화로 우회하지 말고 총괄에 migration 순서 충돌로 인계한다. 이번 dev 순서에서는 130.1을 먼저 병합·적용한다.

### 결정: 버전·출처가 있는 상세 관측값 + 동일 버전의 누락 상세 보완
기존 두 컬럼은 '마지막으로 신버전이 확인한 계약방법 상세 관측값'의 저장소가 된다. 현재 공고의 상세라는 해석은 버전 일치 여부를 거친다. 과거 상세를 현재값처럼 노출하지 않으며 원문을 지워 문제를 숨기지 않는다.

새 nullable 컬럼:
- contract_method_detail_source_version_at TIMESTAMPTZ: 해당 raw를 해석한 공고 sourceVersionAt.
- contract_method_detail_source_payload_id BIGINT: 실제 파싱한 bid_notice_source_payloads.id에 FK, 삭제 cascade 없음.
- contract_method_detail_method VARCHAR(30): 그 raw에서 정규화한 기본 계약방법 스냅샷. 현재 공고 contract_method와 독립적으로 보존한다.

하나의 상세 스냅샷은 위 3개 + 기존 grade/raw다. source payload ID와 공고번호·차수가 실제 입력을 가리키고 raw는 그 입력의 trim 이전 문자열이다. item의 chgDt/rgstDt를 기존 selector로 해석한 값이 detail source version이다. 신규 accepted input에만 연결하며 payload 전체를 재조회·추측·로그 출력하지 않는다. 같은 페이지 중복의 기존 consolidatePreparedNotices 검증을 유지하고 출처 ID는 consolidate 뒤 command에 넣어 내용 비교를 바꾸지 않는다.

현재성:
- CURRENT: provenance 3개가 모두 있고 detail version과 공고 source version이 DB 정밀도에서 같으며 detail method와 현재 contract_method가 같다.
- STALE: provenance가 있으나 현재 공고 버전이 더 최신이다.
- UNAVAILABLE: provenance가 없다. 기존 V130 raw가 있더라도 어느 적용 버전/출처인지 추정하지 않는다.
- CURRENT에서 grade=null은 확인된 무등급이다. STALE/UNAVAILABLE의 null과 구분한다.
- 현재 BidNotice에는 sourceVersionAt 필드가 없으므로 nullable sourceVersionAt을 추가하고 persistence row의 실제 SOURCE_VERSION_AT을 매핑한다. update(updated)도 해당 버전과 snapshot을 함께 전달한다. 시간 비교는 OffsetDateTime 객체의 offset 포함 equals가 아니라 같은 instant/DB timestamp 정밀도를 기준으로 한다.
- domain에 ContractMethodDetailSnapshot(sourceVersionAt, sourcePayloadId, contractMethod, grade, raw)와 현재성 enum/계산을 둔다. legacy raw/grade는 provenance 없는 보존값으로 별도 구분할 수 있게 모델링한다. 기존 contractMethodGrade/Raw current-facing getter는 CURRENT에서만 값을 반환한다. SQL mapper가 과거 값까지 조용히 버리는 형태는 금지한다. 공개 HTTP DTO에는 필드/상태를 추가하지 않는다.

동일 버전 보완 의미:
구버전이 t2를 저장하고 신규 상세가 없을 때, 정상 수집으로 신버전에 들어온 같은 key/type/t2/기본계약방법의 유효 item은 상세만 채울 수 있다. 이 raw의 출처는 '이번 새 관측 payload'이며 구버전이 이전에 사용한 원문이라고 주장하지 않는다. sourceVersionAt은 기존 시스템의 정규화 버전 키이지 JSON의 고유 식별자가 아니다. 같은 시각이라도 raw가 서로 다를 수 있으므로 출처를 명시한다.
이미 CURRENT 스냅샷이 있으면 같은 버전의 입력은 상세도 덮어쓰지 않는다(첫 유효 상세 유지). base contract_method/type가 다르거나 더 오래된 item이면 상세 보완도 금지한다. 같은 페이지 모순은 기존대로 실패한다. 별도 재처리/수집 작업은 만들지 않는다.

### DB 제약
V130의 현재 행 method에 무조건 묶인 CHECK를 새 migration에서 교체한다. 단순 제거가 아니다.
1. grade는 NULL 또는 1..7. 기존 Int→SMALLINT checked cast 유지.
2. provenance 3개는 모두 NULL이거나 모두 NOT NULL. 확인된 provenance에는 raw NOT NULL 필수.
3. 확인된 스냅샷의 method는 기존 ContractMethod의 유효 name으로 제한하고, grade가 있으면 스냅샷 method는 반드시 LIMITED.
4. 확인된 detail version은 현재 sourceVersionAt보다 클 수 없고, 현재 버전과 같을 때 snapshot method와 current method가 일치해야 한다. null-safe 비교/명시적 NOT NULL로 UNKNOWN 우회 차단.
5. provenance 없는 기존 raw/grade는 보존을 위해 허용하되 CURRENT로 읽지 않는다. 새 application은 grade/raw가 주어졌는데 provenance를 만들 수 없으면 쓰기 전에 거절한다. base-only command는 신규 insert시 상세 없음, newer update시 이전 스냅샷을 보존한다.
6. 현재성은 행 데이터에서 계산한다. old writer가 알 수 없는 is_current 플래그를 유지해야 하는 구조는 사용하지 않는다.
old f3e8 writer는 기존 grade/raw와 provenance를 모두 건드리지 않으므로 newer GENERAL/LIMITED 갱신도 통과하고 스냅샷이 자동으로 STALE로 해석된다. 원본 상세 5개 값은 변하지 않는다.

### 정확한 쓰기 순서·트랜잭션
1. PreparationService가 기존 parse/consolidate를 완료한 뒤 각 upsert command에 현재 sourcePayload.id를 넣는다. 이 ID는 HTTP에서 별도 받지 않는다. raw가 있는 신규 파싱 결과에만 provenance를 구성한다.
2. upsertAll은 기존 정렬/transaction을 유지한다. 신규 INSERT는 공고와 상세 5개를 한 SQL에서 같이 기록한다. conflict insert의 기존 제약 실행 특성도 테스트한다.
3. 기존 충돌 key를 정렬해 FOR UPDATE로 잠근다. 기존 공고 업데이트는 sourceVersionAt NULL 또는 incoming보다 작은 조건을 유지한다. 더 최신 신버전 입력은 공고와 상세를 같은 UPDATE에서 교체한다. 구버전/base-only newer 갱신은 기존 상세를 보존한다.
4. 기존 update가 적용되지 않은 충돌 행에만, 잠금 안에서 narrow detail-only UPDATE를 시도한다. WHERE는 활성 key/type 일치 AND source_version_at=incoming version AND contract_method=incoming method(null-safe) AND CURRENT 상세가 없음. 정상 raw+실제 sourcePayloadId가 있는 command만 대상이다.
5. detail-only UPDATE는 상세 5개만 쓴다. source_version_at, 공고 본문, updated_at, 마감알림 기준, 첨부, 시공능력 제한, 공개 상태는 바꾸지 않는다. updatedCount/appliedNoticeKeys에 넣지 않고 기존 unchangedCount에 둔다. 따라서 finalizer가 sibling replacement/알림을 새 본문 갱신으로 오인하지 않는다. port KDoc에 이 좁은 부수효과를 명시한다.
6. 전체 upsert와 finalizer의 기존 transaction/claim token 검증 유지. 이후 sibling 저장 실패나 claim 검증 실패면 상세 보완도 rollback한다.
7. old/new 경합은 기존 row lock + SQL WHERE 재확인으로 정렬된다. old newer가 먼저면 new older/equal-mismatch는 보완 못 함; new equal 보완이 먼저면 뒤의 old newer가 snapshot을 STALE로 만든다. 같은 sourceVersion을 더 최신으로 위장하거나 본문 <를 <=로 바꾸지 않는다.

### 대안 판단
- CHECK만 제거: stale current detail을 숨겨 FAIL.
- trigger로 raw/grade 삭제 또는 enum에서 원문 합성: 무손실·출처 계약 위반으로 FAIL.
- trigger가 payload를 찾아 복원: 공고 업데이트 뒤 run-notice 연결이 기록되고 run 없는 경로도 있으며 applied-only 연결도 아니므로 정확한 출처를 보장하지 못함.
- sourceVersion만 추가: stale 구분은 되지만 같은 버전 보완의 실제 raw 출처와 당시 base method가 불명확. 이번 3개 provenance가 최소 증거다.
- 별도 versioned side table: 이력 보관에는 유용하나 전체 source JSON이 이미 보존되고 이번 목적은 최신 상세의 안전성이다. 새 table/조인/교체 규약보다 현행 행의 스냅샷이 작다. 모든 버전의 정규화 이력을 새로 만드는 기능은 제외.
- 구버전 종료/중단 배포: 사용자 지시로 제외. mixed-writer 자체 검증을 대신하지 않는다.

### 이번 보완의 정확한 편집 allowlist
기존 PR diff는 유지하되 이번 보완의 제품/테스트 편집은 아래로 제한한다. V130 및 V131/V132/V133, 다른 worktree/계획은 편집하지 않는다.
- implementation_plan.md
- mate-api/src/main/resources/db/migration/V130_1__bid_notice_contract_method_detail_provenance.sql
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/BidNoticePersistencePort.kt
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/command/BidNoticeUpsertCommand.kt
- mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/job/BidNoticeListSourcePayloadPreparationService.kt
- mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePersistenceAdapter.kt
- mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNotice.kt
- mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/ContractMethodDetailSnapshot.kt (상태 enum을 같은 파일에 둠)
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeContractMethodMigrationTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticePersistenceAdapterTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeContractMethodMixedWriterTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/LegacyBidNoticeWriterFixture.kt
- mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/job/BidNoticeListSourcePayloadPreparationServiceTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidnoticelist/job/BidNoticeListSourcePayloadJobFinalizerTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeTest.kt
jOOQ 생성물은 기존 build 산출물만 사용하며 수동 편집/commit하지 않는다.

### 필수 mixed-writer 검증 matrix — 합성 데이터만
| ID | 실행 | 필수 관찰 |
| --- | --- | --- |
| M1 | old f3e8 INSERT/UPDATE를 새 schema에서 실행 | 신규 컬럼을 전혀 SET하지 않는 실제 old SQL 성공 |
| M2 | new t1 LIMITED grade5 rawA → old t2 GENERAL | 성공, snapshot 5개 값과 FK 보존, 현재 detail 없음/STALE, current method GENERAL |
| M3 | new t1 grade5 → old t2 무등급 LIMITED | 과거 grade5를 현재값으로 반환하지 않음, STALE과 확인된 무등급 구분 |
| M4 | M2/M3 뒤 new t2 동일 base method·다른 정상 payload | 상세만 CURRENT, 새 payload의 raw 전체 보존, 본문 전 컬럼/updated_at/마감기준/appliedKeys 불변 |
| M5 | 이미 CURRENT인 t2에 equal 다른 raw/grade, older new/old | snapshot 덮어쓰기 없음, old SQL affected rows=0 |
| M6 | equal t2지만 method/type 다름 | 상세 보완 없음, 기존 type conflict 규약 유지 |
| M7 | old t1 insert→new t1 보완→old t2→new t2 보완→new t3→old older/equal | 교대 순서 전체의 값/status/건수/FK/원문 보존 |
| M8 | 같은 grade/raw인 new newer | payload/version도 함께 최신화 |
| M9 | 2 connection+latch로 old/new 양방향 및 new equal 동시 경합 | 잠금 대기 후 조건 재확인, 최대 version, CURRENT method 일치, 정렬된 잠금 |
| M10 | 상세 보완 후 같은 transaction의 후속 저장 실패 | 본문/snapshot/job 전체 rollback, stale claim token 쓰기 불가 |
| M11 | grade0/8/65537, 부분 provenance, raw 누락, 미지 method, 미래 detail version, 같은 version method 모순, 없는 payload FK | 애플리케이션/DB 거절과 기존 전체 행 보존, NULL CHECK 우회 불가 |
| M12 | 129→130→130.1, 기존130 상세 있음→130.1, 재적용 | 기존 checksum/전체 값 보존, provenance 추정 없음, legacy UNAVAILABLE, old newer 성공, 재적용 no-op |
| M13 | 실제 parser→preparation→persistence→domain | payload ID/key/version/raw가 synthetic 입력과 일치, 페이지 내부 같은 버전 모순 실패 유지 |
| M14 | old read·기존 LIMITED 필터·공개 DTO | 읽기/필터/API 호환 |

fixture는 old commit f3e8f8d55a4827230269d5a0e5f6da195deebd2d의 toInsertQuery/toUpdateQuery 전체 SET·WHERE·ON CONFLICT·deadline CASE를 대조 가능한 형태로 옮겨 synthetic bind로 실행한다. 두 컬럼짜리 모의 old UPDATE나 신규 adapter의 nullable command로 대체하지 않는다. fixture에 참조 SHA와 SET 컬럼 목록을 남기고 독립 review가 원본과 대조한다. old parser는 등급 표기를 받아들이지 않으므로 old 입력에는 기존 지원 표기를 사용한다.

### Coding steps / 검증 / 인계
1. migration과 snapshot domain 계약. CURRENT/STALE/UNAVAILABLE, legacy 보존, DB 제약을 검증한다.
2. preparation 출처·atomic newer write·잠금 내 equal 상세 보완·읽기를 연결한다. port KDoc과 건수/부수효과 경계를 검증한다.
3. 실제 old SQL 교대·경합·rollback, 기존 parser 회귀, migrationTest를 실행한다. self-audit 후 독립 test/review로 인계한다.
각 step 전략·focused validation·complete 기록은 기존 일괄 승인에 근거해 수행한다. 미해결 FAIL이 있으면 인계하지 않는다.

repository root:
- .agents/bin/gradle-safe test --tests '*BidNoticeContractMethodMixedWriterTest' --tests '*BidNoticePersistenceAdapterTest' --tests '*BidNoticeListSourcePayloadPreparationServiceTest' --tests '*BidNoticeListSourcePayloadJobFinalizerTest' --tests '*BidNoticeTest' --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*NaraBidNoticeListPayloadParserTest'
- .agents/bin/gradle-safe migrationTest --tests '*BidNoticeContractMethodMigrationTest'
- inspect: .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
- git diff --check
migrationTest는 일반 test에서 제외되므로 별도 실행/XML 확인 필수. 정수 reset helper는129/130 준비에 쓰고 이후 Flyway.target("130.1")로 migration한다. 공유 test 기반은 수정하지 않는다. 모든 Gradle/codegen은 공통 lock을 사용하는 gradle-safe만 실행한다. design에서는 미실행.

남은 한계:
- old가 마지막으로 newer를 쓰고 후속 정상 입력이 없으면 현재 detail은 STALE/UNAVAILABLE로 남는다. old 원문은 기존 source payload에 보존되지만 자동 탐색/재처리는 하지 않는다. 미확인을 무등급으로 표시하지 않는다.
- equal 보완 raw는 실제 새로 관측한 같은 version/method 원문이며, 과거 old 적용 원문 복원이 아니다. payload ID로 구분한다. 이미 CURRENT인 같은 버전의 충돌 입력은 기존처럼 no-op이다.
- 지원 mixed pair는 실제 old f3e8과 이번 수정판이다. 미출시 중간판98314a1을 먼저 배포하지 않는다. 중간판은 provenance 없이 raw를 수정하므로 지원 혼합 대상이 아니다.
- rollback은 새 schema를 남기고 old f3e8로 돌아간다. 그동안 최신 detail은 미확인이 될 수 있다. schema 축소/raw 삭제/migration history repair는 없다.
- snapshot은 마지막 신버전 관측만 보존한다. 모든 버전의 정규화 snapshot 이력을 새로 만들지 않는다. 이전 원문 JSON은 기존 source payload에 보존된다.
- 130.1 DDL lock 대기/성능은 실제 데이터 규모에서 측정하지 않았다. 중단을 전제로 삼지 않고 DB 잠금 회귀를 검증하며, 운영 실측했다고 보고하지 않는다.

필수 skill 검산: design-first-gate/backend-architect로 원문·시각·transaction 경계를 확정했다. security-auditor는 실제 원문/secret 비출력, 실제 payload FK, bind SQL, 권한 불변을 확인한다. api-design-principles는 HTTP 변경 없음으로 N/A. grill-me는 최신 승인 안의 구현 선택이므로 새 질문 없음. to-issues는 동일 MAT-277의 배포 호환성 수정으로 유지하며 새 child를 만들지 않는다.
총괄이 이 설계를 검토한 뒤 별도 implement→독립 test→review에 인계한다. MAT-278/279는 수정 MAT-277+130.1을 통합해 각 child diff/필요 회귀를 재확인한다. MAT-279는 V131 포함 검증 필수. PR/병합/배포 순서는277→278→279, V133은 그 뒤다. 별도 설치를 기다리는 조건은 없다.

### 후속 인계: 드라이버 prepared statement와 DDL 호환성 — 최초 재현 대기 기록
2026-10-27 총괄이 전달한 추가 독립 리뷰 사항이다. MAT-277의 신구 writer 상세값/최신성 호환성과 별개의 드라이버·DDL 위험으로 추적한다.
- 검토 대상: MAT-278 V131의 numeric typmod 변경, MAT-279 V132의 varchar→text OID 변경과 구버전 cached prepared statement 결과 타입의 호환성.
- 전달된 재현 전제: old 실제 조회가 대상 컬럼을 반환하며 pgjdbc 42.7.10, prepareThreshold=5, autosave=never, Spring readOnly/RepeatableRead transaction이다. 이 절에서 설정을 독립 검증하거나 실제 장애를 재현한 것은 아니다.
- MAT-278 별도 test 채팅이 격리 DB에서 동일 물리 연결의 old 실제 조회를 충분히 예열하고, 다른 연결에서 DDL을 commit한 뒤, 예열한 연결의 새 transaction으로 old 조회를 다시 실행하도록 요청받았다. 연결 재생성/풀의 다른 연결 사용으로 캐시가 사라진 검증을 같은 조건의 성공으로 취급하지 않는다.
- V131과 V132 각각의 결과를 구분하고, 실제 server prepared 상태·transaction 경계·성공 또는 SQLSTATE/예외를 안전한 합성 데이터로 기록한 결과를 총괄이 판단한다. 실제 재현 결과가 도착하기 전에는 코드만으로 안전 또는 실패를 확정하지 않는다.
- 현재 상태는 미재현 위험/검증 대기이며 배포 장애 확인이나 중단 필수 판정이 아니다. MAT-277 설계는 계속하며 V131/V132·driver 설정·운영/Infra를 선제 변경하지 않는다. 재현 결과에 따른 필요한 보완은 해당 child의 별도 검토로 결정한다.

### 2026-10-27 추가 승인 — Backend 소유 JDBC prepared statement 정책

총괄의 명시 승인으로 앞의 driver 설정 미변경 범위를 확장한다. MAT-277에서 `autosave=conservative`를 코드 소유 고정 정책으로 Hikari pool 시작 전에 적용한다. 외부 URL/env/SSM driver option 금지와 allowlist를 유지한다. prepareThreshold, autocommit, 업무 retry, 운영/Infra 설정, 실행 중 pool 및 old f3e8 runtime은 변경하지 않는다. 추가 step `jdbc-prepared-policy`는 이 일괄 승인에 따라 수행한다.

추가 allowed_files (모두 mate-api/src 아래):
- main/java/kr/co/mate/mate_api/global/config/runtime/RuntimeJdbcPreparedStatementPolicy.kt
- main/java/kr/co/mate/mate_api/global/config/runtime/RuntimeConfigurationEnvironmentPostProcessor.kt (외부 설정과 내부 정책의 경계 주석)
- test/java/kr/co/mate/mate_api/global/config/runtime/RuntimeJdbcPreparedStatementPolicyTest.kt
- test/java/kr/co/mate/mate_api/global/config/runtime/RuntimeParameterStoreConfigDataTest.kt
- test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/JdbcSchemaCompatibilityMigrationTest.kt
- implementation_plan.md

구현 방식: configuration-properties binding 뒤 BeanPostProcessor에서 아직 시작하지 않은 HikariDataSource에 고정 driver property를 넣는다. 이미 시작한 pool이면 뒤늦게 설정하지 않고 초기화 실패한다. 초기/보충 물리 연결 모두 pool의 동일 driver property를 사용한다. 일반 업무 SQL 오류는 재시도·삼키지 않으며 기존 transaction rollback을 유지한다.

검증: 실제 Spring 앱 Hikari DataSource의 초기/보충 연결 속성, server prepare 유지, 동일 물리 연결의 새 readOnly RC/RR transaction에서 다른 연결의 DDL commit 이후 조회·후속 query·commit, Spring TransactionTemplate 선행 write와 23505/25P02 및 전체 rollback을 확인한다. 277 nullable 컬럼 추가는 f3e8의 고정 projection을 사용한다. 후속 child migration은 이 checkout에 없으므로 V131 numeric typmod와 V132 varchar→text와 동일한 ALTER를 synthetic table에서 확인하고 실제 V131/V132 실행으로 보고하지 않는다. 반복 조회/다중 query transaction의 NEVER 대비 CONSERVATIVE 시간을 로컬 측정하며 운영 SLA로 일반화하지 않는다. cleanupSavepoints는 승인 범위가 아니므로 설정하지 않는다.

총괄 전달 독립 근거 (이 채팅 직접 실행 아님): MAT-278 후보 비교 6건에서 old projection 2종×RC/RR 및 선행 write/업무 오류 rollback이 CONSERVATIVE에서 성공하고 NEVER의 실패 대조를 유지했다. MAT-279 실제 V132 전후 staging RC·활성 품목 RC·페이지 readOnly RR에서 같은 물리 연결의 NEVER는 0A000→25P02, CONSERVATIVE는 조회·후속 query·commit 성공, 긴 다국어 규격 무손실, migrationTest 3건 실패/오류/skip 0을 보고했다. 모두 격리 JDBC 후보값 주입 실측이며 운영 장애나 실제 Hikari/Spring 정책 E2E 증거가 아니다.

배포 호환 순서는 MAT-277 정책 반영판→MAT-278→MAT-279다. V131/V132/V133 파일은 수정하지 않는다. commit/push/PR/merge/운영 변경 승인으로 확대하지 않는다. 이 정책도 final self-audit 대상이다.

### mixed-writer 구현 focused validation 기록
- snapshot-schema: domain/source version/nullable provenance migration 및 codegen 검증 PASS.
- provenance-write: 실제 payload ID 연결, 원자적 상세 저장/보완, adapter/preparation/finalizer focused 검증 PASS.
- mixed-writer-validation: 초기 실패는 테스트 정리 시 publication FK 참조 누락이었다. 정리 순서를 수정한 뒤 test 182건, migrationTest 2건 failures/errors/skipped 0. 로그 `/private/tmp/mat277-mixed-step3-retry1.log`.
- V130 checksum은 유지하고 130.1에만 새 제약을 추가했다. 131/132 Java no-op marker는 Flyway 순서만 검증하며 해당 child 실제 DDL 실행이 아니다.

### 2026-10-27 구현 완료 — 최종 self-audit

구현 기준 HEAD `98314a1ba31c0086a31b2cf44ddf2148b070afdd`, branch `codex/MAT-277-contract-method-grade`. 작업은 위 worktree에서만 수행했다. 구현 변경은 제품/테스트 19개 파일과 이 계획 문서이며, 미추적 plans/MAT-278·279는 편집/인계 대상에서 제외한다. 이 절은 구현 self-audit이며 독립 test/review 결과를 대신하지 않는다.

최종 제품/테스트 내용 manifest SHA256: `2a1678d24147684943e1ea286b222146492bc3de4c0a03629c6325e87754e87e`. 계산은 변경된 `mate-api/src/` 경로를 정렬해 각각 `path + NUL + LF 정규화한 전체 파일 내용 + NUL`을 SHA256에 누적했다. 미추적 신규 제품/테스트 파일도 포함하고 자기참조를 피하기 위해 계획 문서는 제외한다.

| Audit | 판정과 최종 근거 |
| --- | --- |
| Approved contract | PASS — 마지막 관측 5개 값 보존과 CURRENT/STALE/UNAVAILABLE, 실제 원문 FK, 신버전 원자적 쓰기, 같은 버전의 상세만 보완, Backend 고정 JDBC 정책을 승인 계약대로 구현했다. |
| Scope | PASS — 앞의 두 allowlist 안의 파일만 수정했다. V130은 HEAD와 LF 정규화 내용이 동일하다. V131/V132/V133, 외부 설정 allowlist, 의존성, API/Frontend/Infra는 변경하지 않았다. |
| Responsibilities | PASS — domain이 상세 현재성을, preparation이 parse/consolidate 뒤 실제 출처 연결을, port가 관찰 결과/실패를, adapter가 lock/조건부 SQL/FK 매핑을 소유한다. runtime 정책은 Bean 초기화 callback 하나로 분리했다. 변경 타입 전체의 기존 조회·기본 상태 초기화·시간 변환·오류 변환 책임도 확인했다. |
| Dependency direction | PASS — domain은 java.time/순수 enum만 사용한다. Spring/Hikari는 runtime 설정, jOOQ는 persistence adapter에 남는다. command는 payload ID만 운반하고 HTTP/driver 타입을 노출하지 않는다. |
| Data and invariants | PASS — legacy 상세를 버리거나 provenance를 합성하지 않는다. 새 3개 provenance의 all-null/all-present, grade 1..7/LIMITED, raw 필수, version 순서와 같은 version method 일치, FK를 DB가 강제한다. NULL CHECK 우회·정수 축소를 검증했다. DB 마이크로초 반올림과 offset 차이도 실제 equal 보완/전체 본문 보존으로 확인했다. |
| Failure and lifecycle | PASS — 정렬된 기존 row lock 안의 재확인, 실제 2-connection Lock 대기, 양방향 old/new 및 new/new 경합, finalizer 후속 실패 전체 rollback/stale claim 거절을 확인했다. JDBC 정책은 pool 시작 전만 적용하고 이미 시작한 pool을 변경하지 않는다. 실제 Spring transaction의 일반 23505→25P02 전달과 선행 write rollback을 확인했다. |
| External/framework contract | PASS — pgjdbc 42.7.10, Hikari 실제 초기/추가/보충 연결의 CONSERVATIVE, prepareThreshold=5, 기본 autoCommit 유지 확인. 실제 앱 DataSource/TransactionManager에서 RC/RR readOnly와 동일 backend PID, server prepared 존재, 다른 연결 DDL commit, 새 transaction 조회·후속 query·commit을 검증했다. |
| Function documentation | PASS — 아래 함수별 목록을 10_code_comments 전체와 comment-function-contract / comment-rule-ownership / comment-flow / comment-audit에 대조했다. |
| Maintainability | PASS — 상세 현재성 규칙은 작은 snapshot 타입에 모았고 기존 본문 조건을 넓히지 않았다. 상세 보완 SQL은 5개 SET으로 제한된다. JDBC 정책은 설정값/재시도 framework/운영 endpoint를 새로 만들지 않는다. |
| Validation integrity | PASS — 최종 focused test XML 237건, migrationTest XML 11건에 failure/error/skip 0. 실제 old SQL 전체 fixture와 원본의 공백 제외 일치를 재확인했다. NEVER 실패 대조를 유지했다. 테스트의 정리 순서, 예외 wrapper 기대, 단일 연결 fixture 초기화 문제만 고쳤으며 제품 규칙/실패 assertion을 약화하지 않았다. |
| Security | PASS — 실제 payload ID는 저장된 원문에서만 전달한다. SQL 값은 바인딩하고 raw를 오류/새 로그/공개 DTO에 넣지 않는다. URL/env/SSM driver 옵션 차단 회귀 통과. 실제 비밀값/운영 payload/서버 설정을 읽거나 바꾸지 않았다. |
| API | N/A — HTTP route/DTO/serialization 계약 변경 없음. 기존 LIMITED 기본 방법과 필터를 유지한다. 상세 필드 사용 경로는 내부 parser/mapper/command/preparation/persistence/domain으로 한정된다. |
| Residual risk | PASS — 아래에 검증 한계와 출시 순서를 명시했다. 운영 안전성이나 후속 실제 migration 실행을 이 결과로 확대하지 않는다. |

함수별 주석 검산:

| 함수/경계 | 판정과 이유 |
| --- | --- |
| BidNoticePersistencePort.upsertAll | PASS — 같은 버전 상세 보완의 출처·unchanged/appliedKeys/본문·하위 교체 불변, base-only 보존, 출처 없는 상세 거절을 소유 계약에 기록했다. 기존 @param/@return/업무 실패 계약 유지. |
| BidNoticePersistenceAdapter.upsertAll | PASS — application-defined override의 공개 계약은 port를 따른다. 구현 KDoc/흐름 주석은 기존 transaction/잠금과 본문 미갱신 행의 추가 SQL 위치를 설명한다. |
| validateDetailProvenance | PASS — private 검증의 출처 필수 이유와 base-only 예외를 가까운 KDoc/조건으로 설명한다. |
| toDetailCompletionQuery | PASS — 잠긴 행, DB timestamp(6), 같은 버전/방법, 현재 상세 보존, 5개 SET과 본문 부수효과 경계를 설명한다. |
| toInsertQuery | PASS — Clock 기준, INSERT 기본 상태, checked SMALLINT cast, 출처가 있을 때만 상세 버전/방법을 함께 쓰는 이유를 설명한다. |
| toUpdateQuery | PASS — 기존 원문 version WHERE와 잠금 후 기준 시각, 출처 있는 상세의 null 등급 교체 및 base-only 보존을 설명한다. |
| BidNoticesRecord.toDomain | PASS — 출처 미확인/과거 값도 snapshot으로 보존하고 domain이 현재성을 판단한다는 mapper 책임을 명시했다. |
| PreparationService.prepare | PASS — @param/@return/@throws와 parse→내용 통합→출처 연결 순서의 이유를 기록했다. 내용 비교 전에 provenance를 넣지 않는다. |
| BidNotice.update | PASS — 최신 공고와 마지막 상세 관측 교체, 입력의 저장 최신성 판단 전제를 KDoc에 기록했다. |
| ContractMethodDetailSnapshot.statusFor | PASS — 버전/방법 입력과 null의 의미, CURRENT/STALE/UNAVAILABLE 반환을 KDoc에 기록했다. |
| toDatabaseInstant | PASS — private helper가 DB 마이크로초 반올림과 offset 제거를 담당한다는 이유를 설명했다. |
| RuntimeJdbcPreparedStatementPolicy.getOrder | PASS — framework callback의 설정 바인딩 이후 실행 순서와 반환 의미를 기록했다. |
| RuntimeJdbcPreparedStatementPolicy.postProcessBeforeInitialization | PASS — framework specialization의 대상 Bean, 동일 Bean 반환, 이미 시작한 pool 거절, 초기/보충 연결 공통 정책과 자원 생명주기를 기록했다. |
| RuntimeConfigurationEnvironmentPostProcessor.postProcessEnvironment | N/A(의미 변경 없음) — 외부 옵션 금지를 유지하는 설명 주석만 추가했다. 기존 public callback 계약/실패 KDoc을 그대로 유지한다. |
| command/snapshot constructor 및 property accessor | N/A(명시적 함수 아님) — 출처/현재성/null 의미는 타입/필드 KDoc으로 기록했고 compiler-generated accessor에 함수 KDoc을 중복하지 않았다. |

M1–M14 근거: MixedWriterTest가 실제 old INSERT/UPDATE, GENERAL/LIMITED 교대, 오래된 값/같은 버전 no-op, 출처 교체, method/type 불일치, 현재성, 제약, parser 왕복과 3가지 lock 경합을 검증한다. PreparationServiceTest가 같은 페이지의 동일 version/다른 trim 전 raw 충돌을 직접 검증한다. JobFinalizerTest는 상세가 실제 보완된 뒤 후속 저장 실패를 주입해 전체 rollback을 확인하며, stale claim과 첨부 불변도 확인한다. MigrationTest는 129→130→130.1과 legacy 값/checksum/no-op/old newer 쓰기를 확인한다. domain 시험과 기존 adapter/parser/normalizer 회귀가 legacy와 CURRENT null 등급 및 기존 필터 의미를 확인한다. old fixture의 원본 전체 SHA256과 전체 builder 일치 근거는 fixture 상단에도 남겼다.

### 최종 검증 실행과 비용 관찰

최종 실행은 `.agents/bin/gradle-safe ktlintCheck test`에 앞서 명시한 mixed-writer 7개 filter와 `*RuntimeJdbcPreparedStatementPolicyTest`, `*RuntimeParameterStoreConfigDataTest`를 추가하고, `migrationTest`에 `*BidNoticeContractMethodMigrationTest`, `*JdbcSchemaCompatibilityMigrationTest`를 지정했다. Kotlin heap은 `-Pkotlin.daemon.jvmargs=-Xmx4g`, Docker socket은 기존 OrbStack이며 모든 실행은 공통 lock을 통과했다.

- `/private/tmp/mat277-final-focused.log`: test 237건, migrationTest 11건 failure/error/skip 0. 통합 명령의 종료 상태는 테스트 실패가 아닌 주석 배치 lint 1건으로 FAILED였다.
- 테스트 클래스의 KDoc 바로 뒤 연속 주석을 하나의 KDoc으로 합친 뒤 `/private/tmp/mat277-final-lint.log`의 `ktlintCheck`는 BUILD SUCCESSFUL. 마지막 수정은 주석만이며 동작 변경 없음.
- 최종 XML의 ArchitectureTest 19건은 두 filter 묶음에 공통으로 포함되므로 이전 단계별 숫자를 단순 합산하지 않았다.
- `git diff --check` PASS. compiler의 Lombok/Unsafe 및 value-based Java 타입 경고는 남아 있으나 compile 오류는 없었다.
- 실제 기존 pool의 운영 연결을 변경하지 않았다. 보충 연결 시험에서만 격리 test pool의 idle 연결을 비워 새 물리 연결 속성을 확인했다.

비용 관찰은 같은 합성 행의 prepared SELECT를 각 설정에서 충분히 예열한 후 NEVER/CONSERVATIVE 순서를 번갈아 3회 측정했다. 아래는 최종 XML의 중앙값과 범위(ms)다. 애플리케이션 계측/JIT/로컬 부하가 포함되어 있으며 savepoint만의 순수 비용이나 운영 SLA가 아니다.

| 로컬 작업 | NEVER 중앙값 (범위) | CONSERVATIVE 중앙값 (범위) |
| --- | --- | --- |
| autoCommit 500회 조회 | 96.1 (64.5–398.3) | 111.7 (69.1–144.3) |
| 100회 조회 transaction × 10 | 170.0 (165.1–485.2) | 256.3 (250.3–290.6) |
| 1,000회 조회 transaction × 1 | 150.6 (124.8–336.0) | 220.2 (198.7–677.0) |

로컬 pgjdbc 42.7.10의 실제 QueryExecutorImpl bytecode도 확인했다. NEVER/비활성 transaction/특수 query는 automatic savepoint를 생략하고, CONSERVATIVE는 queryMightFail 판단을 거쳐 savepoint SQL을 보낸다. 따라서 transaction에 추가 명령 비용이 존재하며 위 큰 편차로 고정 비율을 보장할 수 없다. cleanupSavepoints, prepareThreshold, autoCommit 정책은 변경하지 않았다.

남은 한계와 인계:
- 마지막 쓰기가 old newer이고 새 정상 관측이 없으면 상세는 STALE/UNAVAILABLE로 남는다. 원문은 보존되며 자동 재처리를 만들지 않았다.
- 지원 혼합 쌍은 old f3e8과 이번 최종판이다. provenance를 모르는 미출시 중간판98314a1을 별도 배포 대상으로 취급하지 않는다.
- MAT-277 nullable 추가의 old 고정 전체 projection은 NEVER와 실제 앱 CONSERVATIVE 양쪽에서 같은 연결/RC/RR로 통과했다. checksum/실제 130.1 migration은 별도 MigrationTest 결과다.
- 이 checkout에서는 V131/V132 실제 파일을 실행하지 않았다. 같은 numeric typmod/varchar→text ALTER의 synthetic 재현과 총괄 전달 독립 근거를 구분한다. 정책 반영판277→278→279 순서를 유지한다.
- 운영 규모 DDL 잠금/처리량, 동시 부하 성능, full clean build/coverage QC는 이 focused 실행의 증거 범위 밖이다. 장기 문서 갱신 후보는 상세 현재성/출처와 Backend JDBC 고정 정책이며 최종 Wiki Update Check는 inspect 소유다.
- primary checkout, 후속 plans, 외부 상태, 운영/Infra 설정은 변경하지 않았다. commit/push/PR/merge는 수행하지 않았다. Linear는 In Progress 유지.

최종 판정: 이 시점 focused 검증의 미해결 FAIL 없음. 이후 full QC에서 확인된 테스트 기반시설 보완은 아래 승인 부록을 따른다.

### 2026-10-27 full QC R3/R4 보완 승인과 단계 전략

총괄이 전달한 사용자 목적·단계별 재승인 면제에 따라 테스트 기반시설 두 문제만 수정한다. full QC 1차는 test 5660건 중 실패16/오류0/기존skip4이며 migrationTest는 아직 실행되지 않았다. 근거는 `/private/tmp/mat277-full-qc-first-counts.json`, `/private/tmp/mat277-final-full-qc-20261027.log`다.

- R3/P2(13건): MixedWriter의 전역 DELETE가 다른 공고의 attachment FK를 만나 실패했다. 소유 key/차수만 정리하고 publication/requirement 및 비교 조회도 같은 범위로 좁힌다. 전역 previous link 초기화를 제거한다. 타 공고·첨부 전체 컬럼 보존 회귀를 추가하고 sentinel은 finally에서 해당 ID만 정리한다.
- R4/P2(알림3건): snapshot 버전의 toIntOrNull이 130.1을 누락해 default reset이 130에 머물렀다. 실제 잠금 대기는 통과했고 첫 transaction이 새 컬럼 부재로 실패한 것으로 확인됐다. driver/savepoint 또는 운영 장애로 해석하지 않는다.

편집 allowlist는 이 계획과 아래 테스트 파일 3개다. 마지막 두 파일은 총괄의 이번 추가 승인이다.
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeContractMethodMixedWriterTest.kt
- mate-api/src/test/java/kr/co/mate/mate_api/SharedPostgresTestServers.kt
- mate-api/src/test/java/kr/co/mate/mate_api/SharedPostgresSnapshotMigrationTest.kt

전략 `qc-test-infrastructure`, coding step `fixture-snapshot-repair`: 내부 목록/정렬/cache key/snapshot 생성/Flyway target을 MigrationVersion으로 통일한다. public resetMigrationDatabase(Int?=null)은 유지하고 내부 입구에서 변환한다. default는 발견한 실제 최신 버전이다. snapshot 이름은 버전 전체를 사용하고 기존 identifier quoting, 동기화, container 수명과 복제 방식은 그대로 둔다. 새 public overload, 고정130.1 target, 제품 migration 수정은 없다.

새 회귀는 발견된 최신 버전과 실제 Flyway 이력/상세 컬럼 일치, explicit130 상세 출처 컬럼 부재, 130→latest→130→latest 재사용, clone probe가 reset 후 사라지는 template 격리, 기존0/129/130 의미를 확인한다. 문자열 MAX/version::INTEGER는 사용하지 않는다. 세 파일 scoped 포맷을 먼저 완료한 뒤 focused test(MixedWriter + 기존 AlertEventDispatchPersistenceAdapterTest)와 migrationTest(SharedPostgresSnapshot + ContractMethod + JdbcSchemaCompatibility)를 실행한다. 기존 알림 테스트는 읽기/실행만 한다. 검증 후 소스를 고정하며 전체 QC는 총괄의 후속 단계다.

제품14파일의 보완 시작 raw-byte SHA256 manifest는 `/private/tmp/mat277-r3-r4-product-before.json`에 고정했다. 정렬 JSON manifest SHA256은 `c8740e9f833da6bd70ea561c294bb943cb529ab8c7156ab3e3282d8d0db280b5`다. 이 목록의 각 파일을 완료 시 byte 단위로 대조한다. 기존 별도 계획/운영/서버/Infra, commit/push/PR 변경은 없다.

## 2026-10-27 독립 test 재검증 — MAT-277-mixed-jdbc-independent

최신 Linear MAT-277(In Progress), 승인 부록, 실제 제품 diff와 테스트를 직접 읽었다. 기존 PASS를 이번 증거로 재사용하지 않는다.
사용자 일괄 승인에 따라 test/check/refresh-rules, matrix approve/guard를 수행했다. 제품 hash 14파일은 전달 기준과 일치한다.

| 위험 / matrix | 독립 검증 방법 |
| --- | --- |
| P1 M1~M8 교대·현재성 | f3e8 INSERT/UPDATE/deadline CASE 원문 비교, 실제 legacy fixture와 새 adapter 교대, 5개 snapshot 보존 및 상세 외 전체 컬럼/건수/appliedKeys 불변 |
| P1 M9 경합 | 실제 두 연결의 pg_stat_activity Lock 확인. 기존 3순서에 old 최신 선점→new 과거 및 equal method mismatch 2순서 보강 |
| P1 M10 최종화 | 실제 preparation/finalizer의 첨부 유지·후속 실패 전체 rollback·stale claim 거절 |
| P1 M11 제약 | 기존 경계/NULL/FK 실패 + stale GENERAL snapshot의 grade 거절, 참조 payload 삭제 차단·행 보존 보강 |
| P1 M12 migration | 129→130→130.1 실제 Flyway, 기존 컬럼·checksum 보존/no-op. 131/132 marker는 순서만 확인 |
| P1 M13~M14 | 실제 parser/preparation payload FK/key/raw, 같은 페이지 모순, offset/마이크로초, 기존 필터/controller 회귀·공개 DTO 정적 확인 |
| P1 J1 pool·외부설정 | 실제 앱 Hikari 초기/추가/보충 연결의 고정 conservative, 시작 pool 거절, 외부 URL/env/SSM 옵션 금지 |
| P1 J2 DDL·오류 | 실제 Spring readOnly RC/RR, server prepare 예열, 다른 연결 DDL commit 후 동일 PID 조회/후속 query/commit; NEVER 0A000→25P02 대조; 업무23505 전파/선행 write rollback |
| P1 J3 old read | V129 고정 projection + nullable 추가 전후 RC/RR, NEVER와 앱 정책 비교. V131/V132는 synthetic ALTER이며 실제 후속 migration 검증 아님 |

보강 경로는 기존 allowlist의 BidNoticeContractMethodMixedWriterTest.kt뿐이다. 새 파일/제품 편집 없음.
집중 실행은 gradle-safe ktlintCheck test에 기존 7개 mixed filter와 RuntimeJdbcPreparedStatementPolicyTest/RuntimeParameterStoreConfigDataTest, mapper/query/controller 회귀를 포함한다.
migrationTest는 BidNoticeContractMethodMigrationTest 및 JdbcSchemaCompatibilityMigrationTest를 별도 지정한다. 두 작업의 XML을 분리 집계한다.

### 독립 실행 결과 / review 인계

2026-10-27 직접 재실행: BUILD SUCCESSFUL 2m27s. `test` XML 297 / failure0 / error0 / skipped0, `migrationTest` XML 11 / failure0 / error0 / skipped0. ktlintCheck와 git diff --check PASS. Gradle task의 SKIPPED/NO-SOURCE와 JUnit skipped는 구분했다. 필수 DB 검증 skip 없음.

| Matrix | 결과와 증거 |
| --- | --- |
| M1~M8 | PASS — MixedWriter 13건(추가 3건 포함), Persistence 60건. f3e8의 toInsertQuery/toUpdateQuery 전체 함수는 주석·공백 제외 일치, deadlineReminderEligibilityField 본문도 일치. 최초 비교 도구가 companion object까지 포함해 false를 반환했으나 함수 종료 경계로 다시 추출해 일치를 확인했으며 fixture 수정 없음. |
| M9 | PASS — 기존 old→new/new→old/new→new 및 추가 old 최신→new 과거/equal 다른 method 5순서. 별도 connection의 pg_stat_activity Lock 대기를 직접 확인하고 최종 version/status/payload를 검증. |
| M10 | PASS — Finalizer 8건. 상세만 보완 후 첨부/본문/마감 기준 유지, 후속 failurePort 예외 직전 상세 쓰기를 실제 DB에서 확인한 후 snapshot/본문/job 전체 rollback, stale claim 거절. |
| M11 | PASS — grade 경계/부분 provenance/raw NULL/미지 method/미래 version/현재 method NULL/FK 없음 거절. stale GENERAL snapshot+grade도 별도 반례로 거절. 참조 payload DELETE 실패 뒤 payload 존재와 공고 전체 행 유지. |
| M12 | PASS — ContractMethodMigration 2건. 실제129→130→130.1 및 V130 checksum/기존 값 보존, no-op 재적용. V130 파일은 HEAD98314a1과 동일(줄바꿈 정규화 비교). 131/132는 no-op ordering marker만 실행. |
| M13~M14 | PASS — Preparation9/Parser38/Normalizer30/Mapper11, 실제 payload FK/key/raw 전달·페이지 모순. DB와 domain의 offset/마이크로초 검증. SQL 계약방법 필터1, 공개 controller26(+Admin9/Related10), 공개 input/result DTO에 raw/detail 필드0 및 response mapper 경로 정적 확인. API 비노출 직접 근거는 정적 확인이며 새로운 보안 E2E라고 주장하지 않는다. |
| J1 | PASS — 실제 앱 RuntimeJdbcPreparedStatementPolicy2, RuntimeParameterStoreConfigData51. 초기/추가/보충 물리 연결 conservative·기본 prepareThreshold 유지, 시작 pool 거절, 외부 URL/env/SSM driver 옵션 거절. |
| J2~J3 | PASS — JdbcSchemaCompatibilityMigration9. Spring RC/RR에서 prepared 예열 확인, 다른 connection의 DDL commit 후 같은 PID의 새 transaction 조회/후속 query/commit 성공. NEVER 대조0A000→25P02, 업무23505 전파와 선행 write 전체 rollback. old 고정 projection nullable 추가 전후 NEVER/CONSERVATIVE 성공. |

안전한 실패 분류: 제품/테스트 실패 없음. Linear 첫 호출은 변경된 도구의 link_id 누락으로 조회 실패했고 올바른 Mate 계정을 지정해 최신 이슈를 확인했다. 문서 patch 1회는 anchor 불일치로 무변경 실패 후 정확한 마지막 문단에 적용했다. Gradle 실패 재시도/제품 우회 없음.
보강 diff: 기존 허용 BidNoticeContractMethodMixedWriterTest에 경합2건·payload 삭제1건 및 stale snapshot method/grade 제약 반례 추가, 이 계획 기록만 수정. 새 테스트파일/제품 변경 없음.
QA 검산: 실제 parser/adapter/pool/transaction을 mock하지 않음. 후속 실패 spy는 실제 외부 저장 경계의 오류 주입이고 호출 직전 DB 반영·후속 rollback을 검증한다. row 전체 비교, backend PID, pg_prepared_statements 및 실제 Lock 관찰로 false confidence를 줄였다.

재현 명령(repository root):
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintCheck test --tests '*BidNoticeContractMethodMixedWriterTest' --tests '*BidNoticePersistenceAdapterTest' --tests '*BidNoticeListSourcePayloadPreparationServiceTest' --tests '*BidNoticeListSourcePayloadJobFinalizerTest' --tests '*BidNoticeTest' --tests '*NaraBidNoticeListDisplayMetadataNormalizerTest' --tests '*NaraBidNoticeListPayloadParserTest' --tests '*RuntimeJdbcPreparedStatementPolicyTest' --tests '*RuntimeParameterStoreConfigDataTest' --tests '*NaraBidNoticeUpsertCommandMapperTest' --tests '*BidNoticeQueryPersistenceAdapterTest.findPublicRowPage_appliesDateAmountAndContractFilters' --tests '*BidNoticeQueryControllerTest' migrationTest --tests '*BidNoticeContractMethodMigrationTest' --tests '*JdbcSchemaCompatibilityMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```
로그 `/private/tmp/mat277-independent-mixed-jdbc.log` (전체 출력하지 않음). XML은 `mate-api/build/test-results/test/TEST-*.xml`, `mate-api/build/test-results/migrationTest/TEST-*.xml`.
제품 hash: `/private/tmp/mat277-product-before-independent-test.json`의 SHA-256 14개 모두 시작·종료 시 일치. plans/MAT-278 및279 blob도 기존 `5fa376ec62755d8866409059aebc5622b923abff`, `3cdf516c1e6a43cd45956f61f3e88f0be8fd8897` 유지.
미해결 FAIL/production finding 없음. 독립 review 인계 가능. full clean build/coverage는 총괄 inspect에서 위 공식 QC 명령으로 수행한다.
미검증 범위: 실제 V131/V132 파일 없음; synthetic numeric/varchar ALTER와 실제 migration 검증을 구분한다. 로컬 비용 측정은 운영 SLA/성능 보장 아님. 운영 규모 DDL lock/부하·운영 배포·과거 재처리 미실행. 본 단계에서 commit/push/PR/merge/외부 상태/장기문서 변경 없음.

### R2 / P2 처리 — 후속 실제 migration과 가짜 marker 충돌 제거

2026-10-27 독립 review에서 발견한 테스트 결함을 총괄의 명시 승인으로 수정했다. `classpath:db/migration`과 Java VersionMarker131/132를 함께 등록하면 후속 실제 V131/V132 SQL과 버전이 중복되어 Flyway DUPLICATE_VERSIONED_MIGRATION이 발생한다. 제품 결함이 아니라 후속 child 통합을 막는 테스트 충돌이다.
`BidNoticeContractMethodMigrationTest.kt`의 가짜131/132 등록, 해당 순서 assertion, VersionMarker 클래스, 전용 import3개만 제거했다. 조건부 marker나 가짜DDL은 추가하지 않았다. 실제129→130→130.1, 기존 컬럼/raw/grade 및 checksum 보존, 재적용 no-op, 실제 old writer 검증은 유지한다. 후속131/132 실제 적용 순서는 해당 child의 실제 migration 테스트가 소유한다.
앞 기록의 ordering-marker PASS는 당시 가짜 marker만 존재한 classpath에 한정된다. 후속 실제 SQL 통합 호환성을 증명하지 않았으며 해당 PASS를 그 근거로 사용하지 않는다. 기존297+11 결과는 수정 전 실행 이력이며, 이번 최종 수정의 직접 근거는 아래 집중 재실행이다.
test launcher/refresh-rules/check 및 `MAT-277-R2-marker-removal` matrix approve/guard를 수행했다. 편집은 이 계획과 허용된 migration test에 한정한다.

실행 명령:
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe migrationTest --tests '*BidNoticeContractMethodMigrationTest' ktlintTestSourceSetCheck -Pkotlin.daemon.jvmargs=-Xmx4g
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintTestSourceSetCheck
```
첫 명령에서 migration XML 2건 failure/error/skip0 확인. 통합 종료는 제거 후 남은 빈 줄1건(`no-blank-line-before-rbrace`, line66)의 lint 실패였다. diagnose/error-recovery로 테스트 스타일 결함으로 분류하고 빈 줄만 제거했다. 제품 또는 테스트 동작 수정은 없으며 실패한 lint만 재실행한다. 기존297 전체는 요청대로 반복하지 않는다.
로그: `/private/tmp/mat277-r2-marker-removal.log`, `/private/tmp/mat277-r2-lint.log`. 전체 로그/비밀/실제 원문은 출력하지 않았다.
최종 결과: migrationTest 2건 성공/실패0/오류0/skip0, ktlintTestSourceSetCheck 재실행 BUILD SUCCESSFUL(32s), git diff --check PASS. 제품14파일 SHA-256은 전달 기준과 모두 일치한다. R2 수정 완료이며 같은 review의 재검토로 인계한다. 실제 V131/V132 통합 실행과 최종 full QC는 이번 범위 밖이다. commit/push/PR/서버 변경 없음.


### 2026-10-27 독립 review 최종 판정 — R2 재검토

review launcher/refresh-rules/check 및 MAT-277-R2-review-record approve/guard를 통과했다. 앞선 전체 production/diff 검토의 여섯 필수 Skill 관점을 유지하고, 이번 재검토는 실제 최종 MigrationTest, 처리 기록, 실행 XML/log와 제품 SHA-256을 직접 확인했다.

| Finding | 처리 | 독립 판정 근거 |
| --- | --- | --- |
| R2 / P2 — Java marker131/132와 실제 후속 SQL의 중복 버전 | 반영 · 해결 | javaMigrations 등록, marker 클래스/전용 import와 후속 순서 assertion이 제거됐다. 실제129→130→130.1, 기존 컬럼/raw/grade 및 V130 checksum 보존, 재적용 no-op, old writer 검증은 남아 있다. 후속 SQL과 충돌하던 등록 경로가 없어졌다. |

최신 migrationTest XML은 ContractMethodMigrationTest 2건, failures/errors/skipped 모두0이다. 최초 통합 명령의 실패는 빈 줄 lint였으며, 빈 줄 제거 후 ktlintTestSourceSetCheck 로그 BUILD SUCCESSFUL을 직접 확인했다. git diff --check PASS. /private/tmp/mat277-product-before-independent-test.json 기준 제품14파일의 SHA-256은 모두 일치한다. 제품/테스트는 이 review에서 수정하지 않았다.

최종 판정: 미해결 finding 0건(P0/P1/P2/P3 모두0), 독립 review PASS, 총괄 inspect 인계 가능. HTTP 계약 변경은 없어 API 설계 관점은 N/A이며, 이전 전체 검토의 정확성·책임 분리·계층/트랜잭션·보안·테스트 무결성 결론을 변경할 추가 결함은 발견하지 않았다.

증거 범위: 수정 전 독립 일반297건과 migration11건은 기존 실행 이력이고 이번 focused2건과 합산하지 않는다. 최신 수정은 marker 제거 및 공백 정리뿐이며 일반297건을 재실행하지 않았다. MAT-277의 실제 migration 검증과 synthetic numeric/varchar ALTER의 JDBC 검증을 후속 실제 V131/V132 적용 성공으로 확장하지 않는다. 실제 후속 migration 검증은 MAT-278/279, full clean build/coverage QC 및 Wiki Update Check는 총괄 inspect의 다음 gate다. 로컬 비용 관찰은 운영 성능/SLA 또는 운영 규모 DDL 잠금 보장이 아니다. Git commit/push/PR/서버/외부 상태 변경 없음.

### 2026-10-27 R3/R4 구현 self-audit 및 독립 검증 인계

현재 보완의 실행 계약은 위 R3/R4 승인 부록이다. 이전 full QC 실패16건은 해결됐으며, 이 결과를 전체 QC 재통과로 확대하지 않는다. 전체 QC 재실행은 총괄이 후속 독립 test/review 뒤 수행한다.

| Finding | 원인과 수정 | 실행 근거 |
| --- | --- | --- |
| R3/P2 — 13건 | 전역 공고 DELETE가 다른 fixture의 attachment FK를 침범했다. resetNotices의 publication/requirement/notice 삭제와 비교 조회를 MIXED-SYNTHETIC/00에 제한하고 전역 previous link 초기화를 제거했다. | MixedWriter 14건 PASS. 신규 회귀가 다른 합성 공고와 첨부의 모든 컬럼을 비교하고 소유 공고만 삭제됐음을 확인한다. sentinel은 finally에서 해당 ID의 첨부→공고 순서로만 정리한다. |
| R4/P2 — 알림3건 | toIntOrNull이130.1을 버려 기본 snapshot에 새 컬럼이 없었다. 내부 버전 목록·정렬·cache key·snapshot 이름·Flyway target을 MigrationVersion으로 통일했다. public Int? API는 내부 입구에서만 변환한다. | 기존 알림19건 모두 PASS(동시성3건 포함, 파일/잠금 assertion 수정 없음). SharedPostgresSnapshotMigrationTest 4건 PASS: 최신 실제 이력/상세 컬럼, explicit130, 130→latest→130→latest cache OID 재사용, clone probe 제거, 0/129/130 및 기존15/17 의미. |

실패 원문은 full QC XML에서 직접 추출해 `/private/tmp/mat277-r3-r4-before-failures.json`에 남겼다. 원인은 attachment FK와 새 상세 version 컬럼 부재 두 종류다. 이전 실패의 class/test 이름16개를 최종 XML과 대조하여 **16/16 모두 성공**을 확인했다. Hikari/savepoint 또는 운영 장애의 증거로 해석하지 않는다.

| Self-audit | 판정과 근거 |
| --- | --- |
| 승인 계약·범위 | PASS — 이번 편집은 허용된 테스트 파일3개와 이 계획뿐이다. 제품14파일 raw-byte hash가 시작 manifest와 모두 일치한다. |
| 책임·의존 방향 | PASS — 클래스 소유 fixture 정리는 MixedWriter, 버전 snapshot 캐시는 SharedPostgresTestServer, 독립 관찰은 SnapshotMigrationTest가 맡는다. 새 public overload/추상화/의존성 없음. |
| 격리·데이터 불변식 | PASS — 공고 key/차수와 sentinel ID로만 쓰기/정리한다. 전역 DELETE/TRUNCATE/CASCADE 추가 없음. 외부 공고·첨부 전체 컬럼 보존 및 복제본 probe가 template에 남지 않는 것을 확인했다. |
| API 타입·버전 계약 | PASS — resetMigrationDatabase(version: Int? = null) 그대로다. 0은 빈 schema, 명시129/130은 해당 경계, null은 발견한 최신 MigrationVersion이다. 문자열 MAX, version::INTEGER, 정수 버전 필터, 고정130.1 target 없음. |
| 캐시·수명·동기화 | PASS — 기존 @Synchronized/container/DB 복제 및 connection.use를 유지한다. snapshot 이름에 버전 전체를 포함하고 기존 identifier quoting을 유지한다. 반복 reset 전후 template DB 이름/OID가 같아 캐시 재사용도 확인했다. |
| 실패·rollback | PASS — 제품 transaction/rollback 코드와 알림 동시성 assertion은 변경하지 않았다. 기존 MixedWriter의 잘못된 입력 거절·원행 보존도 통과했다. 새 sentinel 정리는 finally로 실패 시에도 해당 ID만 정리한다. Finalizer rollback 테스트는 이번 focused 실행에 포함하지 않았으며 이전 근거와 합산하지 않는다. |
| 주석·유지보수 | PASS — public reset의 null/0 의미를 @param에 명시하고 private snapshot 이름의 소수점 구분/quoting 이유를 기록했다. 기존 builder/복제/target helper의 책임 KDoc을 유지한다. production 함수 변경은 N/A(14파일 불변). |
| 검증 무결성 | PASS — 테스트 기대를 약화하거나 기존 알림 파일을 수정하지 않았다. 스타일 확정 후 테스트 소스를 수정하지 않았고 frozen-source hash 4/4(변경3개+읽기전용 알림)이 일치한다. |
| 보안·API·운영 | N/A(변경 없음) — 합성 Testcontainers DB만 사용했다. 제품 API/권한/운영 설정, 서버, V130/130.1/예약131·132·133, commit/push/PR 변경 없음. |
| 남은 한계 | PASS — 이번 focused 성공은 full clean build/coverage 전체 통과를 뜻하지 않는다. 전체 QC는 총괄의 다음 gate다. |

스타일/검증 순서와 결과:
1. 허용 파일3개만 임시 복사본에서 formatter를 실행한 뒤 patch로 반영했다. scoped lint의 줄 길이1곳을 정리하고 `/private/tmp/mat277-r3-r4-lint-final.log`에서 BUILD SUCCESSFUL을 확인했다.
2. 이후 소스를 고정하고 `gradle-safe test --tests '*BidNoticeContractMethodMixedWriterTest' --tests '*BidNoticeAlertEventDispatchPersistenceAdapterTest' migrationTest --tests '*SharedPostgresSnapshotMigrationTest' --tests '*BidNoticeContractMethodMigrationTest' --tests '*JdbcSchemaCompatibilityMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`를 기존 OrbStack으로 실행했다.
3. `/private/tmp/mat277-r3-r4-focused.log`: **BUILD SUCCESSFUL (5m25s)**. test52 = MixedWriter14 + Alert19 + Architecture19; migration15 = Snapshot4 + ContractMethod2 + JdbcSchema9. 모두 failure/error/skip0. 집계는 `/private/tmp/mat277-r3-r4-final-counts.json`.
4. 제품 compile/jOOQ는 UP-TO-DATE였다. focused 실행 뒤 제품 및 테스트 소스를 다시 수정하지 않았다. `git diff --check` PASS. 다른 Gradle owner가 있을 때 wrapper 안에서 기다렸으며 owner/process/container를 임의 종료하지 않았다.

제품14파일 manifest `c8740e9f833da6bd70ea561c294bb943cb529ab8c7156ab3e3282d8d0db280b5` 및 개별 SHA256이 모두 유지됐다. 변경3개/알림1개 frozen-source 근거는 `/private/tmp/mat277-r3-r4-frozen-source.json`이다.

최종 판정: **R3/R4 구현 보완 PASS, 미해결 FAIL 없음. 독립 test/review 인계 가능.** 소스/캐시는 현재 상태로 유지하고 전체 QC 재실행은 총괄에 맡긴다.

### R3/R4 독립 test matrix — MAT-277-R3-R4-independent

실제 diff와 최초 full QC 집계(일반5660, 실패16, skip4)를 직접 대조했다. 기존 구현 PASS와 이번 실행을 구분한다. test/refresh-rules/check 및 승인 label/guard를 수행했다.
| 위험 | 직접 확인 및 재실행 경계 |
| --- | --- |
| R3 외부 fixture 침범 | reset·비교 조회의 key/차수 한정, 전역 previous link 초기화 제거, 타 공고·첨부 전체 컬럼 보존과 sentinel finally 정리 — MixedWriter14 |
| R4 소수 버전 누락 | 목록·정렬·cache·target의 MigrationVersion 유지 및 quoting, default 실제 최신 컬럼 — SnapshotMigration |
| R4 기존 API 회귀 | public Int? 유지, 0/129/130와15/17 경계, latest→130→latest cache OID/clone probe 불오염 — SnapshotMigration4 |
| 최초 실패 직접 회귀 | MixedWriter13개 및 AlertEventDispatch3개 실패 이름을 새 XML과 매칭; 알림19건은 원래 assertion 그대로 실행 |
| 실제 migration 보존 | ContractMethodMigration2 재실행; 변경 없는 Jdbc9는 반복하지 않으며 전체 QC에서 포함 |

추가 소스 보강 없음. 제품14파일과 구현자가 고정한 테스트3+알림1 manifest를 전후 대조한다. 스타일 확인 후 focused를 실행하고 소스는 고정한다.

### R3/R4 독립 test 결과

- `ktlintTestSourceSetCheck`: BUILD SUCCESSFUL(30s). 이후 제품/테스트 소스 편집 없음.
- 첫 focused 명령은 migrationTest 실제 실행 성공(27s)이지만 일반 test가 UP-TO-DATE였다. 이를 독립 재실행 성공으로 계산하지 않고 `test --rerun`으로 해당 작업만 다시 실행했다. compile/jOOQ는 그대로 UP-TO-DATE였다.
- 최종 일반 test: BUILD SUCCESSFUL(2m11s), XML **52건 = MixedWriter14 + 기존 AlertEventDispatch19 + Architecture19**, failure/error/skip 모두0.
- 별도 migration XML: **6건 = Snapshot4 + ContractMethod2**, failure/error/skip 모두0. 변경 없는 JDBC9는 이번에 재실행하지 않았다.
- `/private/tmp/mat277-r3-r4-before-failures.json`의 class/test16개를 최신 XML과 직접 매칭해 **16/16 성공** 확인. 최초 집계의 R3 13건 및 R4 3건을 모두 포함한다.
- R3 PASS: 소유 key/차수 한정 cleanup·조회, 다른 synthetic 공고/첨부 전체 컬럼 보존, 기존 교대/경합/제약 검증 통과.
- R4 PASS: 실제 최신130.1 발견·컬럼 존재, 명시130 컬럼 부재, 0/129/130와15/17 의미 유지, repeated clone·snapshot OID cache 재사용·template probe 불오염. 실제 알림 동시성 assertion을 변경하지 않고 통과했다.
- 제품 manifest14/14 및 frozen-source manifest4/4(테스트3+알림1) SHA256 전후 일치. 알림 테스트는 base f3e8f8d 대비 git diff도 비어 있다. 이 독립 test 단계의 편집은 계획 기록뿐이다.
- 안전한 실패 분류: 새로운 제품/테스트 실패 없음. 처음 test 작업의 캐시 판정을 실행 증거 공백으로 구분해 task 단위 재실행으로 해소했다. 최초 full QC 실패는 테스트 cleanup/소수 버전 discovery 결함이며 driver·운영 장애로 해석하지 않는다.

재현(repository root, 모든 명령 앞에 `DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock`):
```bash
.agents/bin/gradle-safe ktlintTestSourceSetCheck
.agents/bin/gradle-safe test --tests '*BidNoticeContractMethodMixedWriterTest' --tests '*BidNoticeAlertEventDispatchPersistenceAdapterTest' migrationTest --tests '*SharedPostgresSnapshotMigrationTest' --tests '*BidNoticeContractMethodMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe test --rerun --tests '*BidNoticeContractMethodMixedWriterTest' --tests '*BidNoticeAlertEventDispatchPersistenceAdapterTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```
로그: `/private/tmp/mat277-r3-r4-independent-lint.log`, `/private/tmp/mat277-r3-r4-independent-focused.log`, `/private/tmp/mat277-r3-r4-independent-test-rerun.log`. 최신 XML은 build/test-results/test 및 migrationTest 아래에 있다.
판정: R3/R4 독립 test PASS, 미해결 FAIL 없음, review 재개 가능. 이번58건을 기존297/11 또는 구현52/15와 합산하지 않는다. 전체 QC 재통과·최초 full suite의 기존skip4 해소·실제 후속V131/V132·운영 부하를 주장하지 않는다. 최종 clean build/coverage QC는 총괄 inspect가 수행한다. commit/push/PR/서버/운영 변경 없음.


### 2026-10-27 독립 review 최종 재판정 — R3/R4

review launcher/refresh-rules/check를 통과하고 승인된 테스트3파일의 최종 코드, 기존 알림 테스트, 최초 실패 기록 및 최신 XML/log를 직접 대조했다. 여섯 필수 Skill의 기존 전체 검토를 유지하며 이번 변경의 정확성·책임·버전/자원 계약·격리·검증 무결성을 독립 검토했다. 기록 편집은 MAT-277-R3-R4-review-record approve/guard를 거쳤다.

| Finding | 처리 | 독립 review 근거 |
| --- | --- | --- |
| R3/P2 — MixedWriter 전역 cleanup의 타 fixture FK 침범 | 반영 · 해결 | 삭제와 비교 조회가 소유 MIXED-SYNTHETIC/00으로 제한됐다. 전역 previous link 초기화는 없다. 새 회귀는 타 공고와 첨부의 전체 컬럼 보존, 소유 공고 삭제를 확인하고 finally에서 sentinel ID만 정리한다. 기존 교대/경합/제약 assertion을 약화하지 않았다. |
| R4/P2 — 정수 변환으로 V130.1 snapshot 누락 | 반영 · 해결 | 버전 발견·정렬·cache key·하위 snapshot 선택·Flyway target이 MigrationVersion을 유지한다. public Int? API의 0/129/130 의미는 유지하고 null만 실제 최신을 선택한다. 버전 전체를 snapshot 이름에 포함하며 CREATE/DROP/TEMPLATE 식별자는 기존 quoteIdentifier로 처리한다. 반복 clone 후 template OID 동일 및 probe 부재로 cache 재사용과 불오염을 확인한다. |
| R2/P2 — 가짜131/132 marker 충돌 | 해결 유지 | 실제 MigrationTest에 VersionMarker/javaMigrations가 없으며 실제130.1 검증만 유지한다. |

직접 검산: 최신 test XML52건(Mixed14/Alert19/Architecture19), migration XML6건(Snapshot4/Contract2), 실패·오류·skip 모두0. 최초 실패 class/test16개를 최신 XML과 대조해16/16 성공을 확인했다. 최초 focused의 test UP-TO-DATE와 이후 test --rerun 실제 실행/BUILD SUCCESSFUL을 구분했고 lint 성공도 확인했다. git diff --check PASS.

제품14파일 SHA-256은 기존 manifest와 모두 일치하고 frozen-source4개도 모두 일치한다. 알림 테스트는 base f3e8f8d와 줄바꿈 정규화 비교로 동일하다. 승인 allowlist는 테스트3파일과 기록에 한정되며 이 review에서는 제품/테스트를 수정하거나 Gradle을 추가 실행하지 않았다. HTTP API·제품 보안/운영 변경은 N/A.

최종 판정: R3/R4 해결, 미해결 finding 0건(P0/P1/P2/P3 모두0), 독립 review PASS. 총괄 clean full QC2 진행 가능. 이는 최초 full QC 전체 통과 판정이 아니며 이번52/6을 이전 실행 건수와 합산하지 않는다. JDBC9는 이번 독립 재실행에 포함되지 않았고 full QC2에서 확인한다. 실제 후속V131/V132 migration 및 운영 규모 성능/DDL 잠금 검증은 이번 증거 밖이다. Git commit/push/PR·서버·외부 상태 변경 없음.


## 추가 승인 — Cutover probe 소수 버전 호환 (2026-10-27)

### 승인·근거·범위
총괄이 전달한 사용자 일괄 승인(MAT-277 신구동시호환 보완→독립 test/review→277→278→279 dev 전달)에 포함되는 필수 회귀 수정이다. 재승인 질문 없이 approved/ready로 인계한다. 이번 design은 계획만 수정한다.

총괄 보고: final full QC r3 exit1, 40m49s. 일반5661건 실패0/오류0/기존skip4, migration275건 중18건 실패이며 모두 CutoverProbeMigrationTest다. 근거 로그 /private/tmp/mat277-final-full-qc-20261027-r3.log는 로컬에만 보존한다. 과거 독립 PASS가 이번 full QC 실패를 대체하지 않는다.

코드 확인: validateMigrations의 정수 전용 파일명 Regex가 경계 비교 전에 정상 미래 파일 V130_1을 거절한다. DB128/129에서도 SCHEMA_UNSUPPORTED가 발생하는 제품 catalog 호환 회귀다. Hikari 정책·SharedPostgres snapshot helper·MixedWriter fixture 문제와 별개이며 SQL/checksum 오류나 운영 장애로 일반화하지 않는다.

### 이번 추가 allowed_files
기존 승인 범위는 유지하고 이번 수정은 다음 파일에 한정한다.
- `implementation_plan.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbePersistenceAdapter.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbeMigrationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbeMigrationCatalogTest.kt` — 좁은 순수 catalog 단위 테스트 1개.

순수 catalog 함수는 기존 adapter 파일 안의 internal 함수/object로 한정하고 실제 validateMigrations도 같은 함수를 사용한다. 새 production 파일·공용 추상화·의존성·설정·CLI 기능 및 테스트용 classpath SQL/가짜 migration 등록은 금지한다. V130 checksum·130.1·V131/132/133 예약, SharedPostgres helper와 MixedWriter fixture는 이번 수정에서 유지한다.

### 최소 구현 계약
1. 지원 schema는 정수128/129 그대로다. 필수 컬럼, 읽기 전용 repeatable-read 연결, timeout, rollback-only 종료, Job 집계와 오류 코드를 유지한다.
2. 파일명 전체 문법은 `V([1-9][0-9]*(?:[._][0-9]+)*)__.+\.sql`로 제한한다. 기존 양의 정수 첫 segment 규칙을 유지하며 뒤 숫자 segment의 dot/underscore와 다중 segment를 허용한다. 부호/공백/문자/빈 segment/빈 설명/틀린 suffix/V0/첫 segment 선행0은 거절한다.
3. version token과 지원 경계는 Flyway MigrationVersion으로 파싱·비교한다. 정수·실수 변환이나 문자열 정렬 금지. 파싱 예외는 SCHEMA_UNSUPPORTED로 변환하고 generic catch의 DATABASE_UNAVAILABLE로 유출하지 않는다.
4. 모든 발견 파일을 문법·파싱·정규화 중복 검증한 뒤 경계 이하 expected 집합을 만든다. 동일성은 MigrationVersion 비교 의미다. 같은 파일 중복, dot/underscore 별칭, 후행0 및 segment 선행0으로 동일한 버전이 되는 중복은 미래 파일이어도 거절한다. 미래 파일을 먼저 제외하여 malformed/duplicate 검사를 우회하지 않는다.
5. 정상 future130.1은128/129 expected에서만 제외한다. expected 비어 있지 않음·경계 버전 존재 검사는 유지한다. 지원 schema를130/130.1로 확대하지 않는다.
6. expected version 문자열은 Flyway가 노출하는 version 표현, script는 원래 파일명 그대로 사용한다. DB history는 현행 raw 문자열 대조를 유지한다. SQL 타입·success true/non-null·null version 거절·중복 거절·actual==expected 동일 집합 검사를 보존한다. DB history를 경계로 필터링하거나 별칭 정규화로 변조를 받아들이지 않는다. 미래 이력이 실제 DB에 존재하면 거절한다. checksum 재계산/수정·Flyway migrate/repair·DB 쓰기 없음.

### 테스트 matrix / done_when
| 관점 | 필수 검증 |
| --- | --- |
| 실제 회귀 | 실제 V130_1 포함 classpath에서 DB128/129 safe/busy 및 DB evidence 불변. 기존 실패18건 포함 CutoverProbeMigrationTest 전체의 원래 오류/timeout/동시성 assertion 통과. |
| 정상 파싱 | 정수130,130.1,130_1,다중 segment를 각각 허용하고 미래 버전 제외. 서로 같은 별칭 두 개를 동시에 성공 fixture로 넣지 않는다. |
| 비교 경계 | 128.1은128보다 미래·129보다 이전,129.1은129보다 미래. 130.2와130.10 등 숫자 segment 비교를 직접 확인. |
| malformed | 부호/공백/문자/빈 segment/빈 설명/틀린 suffix/V0/첫 segment 선행0 및 파싱 예외는 SCHEMA_UNSUPPORTED. 미래처럼 보이는 malformed도 거절. null filename 기존 오류 유지. |
| 중복 | 동일 파일,130_1과130.1,130과130.0,130.01과130.1은 거절. 경계 밖·입력 순서 변경에도 동일. |
| history | 기존 누락/type/success/script/130 위장/128↔129 mismatch 거절 assertion 유지. 실제 미래130.1 이력 및129→129.0 문자열 변조 거절을 기존 migration test에 추가. script 완전 일치 유지. |

단위 테스트는 실제 제품 catalog 함수에 파일명 목록을 전달한다. Flyway 자체만 시험하거나 구현 정규식을 기대값으로 복제하지 않는다. 실제 Flyway target/history roundtrip은 기존128/129 Testcontainers 경로로 검증한다. 테스트 제외/기대 오류 완화 및 지원 밖 schema 성공 fixture 추가 금지.

### 구현 인계와 검증 gate
- 전체 전략 `mat277-cutover-catalog-compat`; step1 `parse-versioned-catalog`(제품 함수·순수 단위 검증), step2 `verify-cutover-history`(기존 migration 회귀 보완·focused 실행), step3 계약 대조 self-audit. workflow별 approval/guard·step 완료 기록을 유지한다.
- 제품 책임은 adapter의 migration catalog 판정에 한정한다. HTTP/API N/A. security review는 fail-closed·history 집합/script 일치·오류 분류·읽기 전용 유지, 구조 review는 책임 소유·주석 계약을 확인한다.
- focused 명령(repository root): `.agents/bin/gradle-safe test --tests '*CutoverProbeMigrationCatalogTest' --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeServiceTest' migrationTest --tests '*CutoverProbeMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`.
- focused PASS 후 독립 test/review, 총괄 inspect에서 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g` 재실행. 현재 제품 회귀는 미해결이며 이번 design에서 Gradle/제품·테스트 편집은 하지 않았다.
- 중단도구 설치, main/prod 배포, 새 권한/설정/DB 기능, 과거 재처리·삭제·대량 재수집, 업종보류18 정책 변경은 제외한다. 277→278→279 실제 dev 배포 순서와 통합 검증 gate는 유지한다.

### R5 구현 결과 — Cutover catalog 호환 (2026-10-27)

implement/refresh-rules/check 및 기존 일괄 승인에 근거한 strategy `mat277-cutover-catalog-compat`, step `parse-versioned-catalog`, `verify-cutover-history`, `cutover-catalog-self-audit`의 approve/guard를 기록했다. 제품 변경은 기존 CutoverProbePersistenceAdapter 파일 안에 한정한다.

- 전체 파일명을 엄격한 문법으로 검증하고 MigrationVersion으로 파싱한다. TreeMap의 버전 비교로 동일 파일·dot/underscore·후행0·segment 선행0 별칭 중복을 미래 버전까지 먼저 거절한 뒤 지원 경계 이하의 기대 이력을 만든다.
- expected key는 Flyway의 version 표현, value는 원본 파일명이다. 실제 DB history는 원문 그대로 비교한다. 지원 schema128/129, 필수 컬럼, 고정 SELECT, type/success/null/duplicate/script 검사, 읽기 전용 repeatable-read, timeout, rollback-only 및 오류 코드가 유지된다.
- 실제 V130_1 파일이 있는 classpath에서 기존 safe/busy 경로와 DB 불변 검증을 유지했다. 실제 미래130.1 history가 추가된128/129 DB 및129→129.0 원문 변조는 모두 SCHEMA_UNSUPPORTED이며 조회 전후 전체 evidence가 같다.
- 새 production 파일·의존성·설정·CLI 기능·가짜 migration·SQL 변경은 없다. 기존 assertion을 완화하거나 테스트를 제외하지 않았다.

검증 이력:

1. step1 첫 실행은 새 static mock 체인의 줄바꿈 스타일 위반으로 중단됐다. 줄바꿈 수정 뒤 실행에서는 실패 주입 token이 실제 입력130_1과 달라 테스트1건이 실패했다. 주입 인자를130_1로 바로잡았으며 제품 계약은 변경하지 않았다.
2. step1 최종 스타일/단위 실행 BUILD SUCCESSFUL(1m5s), catalog33 + Architecture19 =52건, 실패·오류·skip0.
3. step2 최종 scoped 스타일 검사 BUILD SUCCESSFUL(5s) 후 제품/테스트3파일 해시를 고정했다. 이후 소스 편집 없음.
4. 승인된 focused 명령 BUILD SUCCESSFUL(1m45s). 일반 **81건 = catalog33 + Command26 + Service3 + Architecture19**, migration **32건 = 기존29 + 추가3**, 실패·오류·skip 모두0. test와 migrationTest 모두 실제 실행됐으며 UP-TO-DATE 결과가 아니다.
5. 최초 XML의 실패 class/test 이름18개를 최신 XML과 직접 대조해 **18/18 성공**, 미해결0을 확인했다. 이번81/32를 과거 실행 건수와 합산하지 않는다.

재현(repository root):
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --tests '*CutoverProbeMigrationCatalogTest' --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeServiceTest' migrationTest --tests '*CutoverProbeMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

근거: `/private/tmp/mat277-r5-step1-final.log`, `/private/tmp/mat277-r5-step2-style.log`, `/private/tmp/mat277-r5-focused.log`, `/private/tmp/mat277-r5-focused-counts.json`. 최초 실패 XML은 `/private/tmp/mat277-r5-before-CutoverProbeMigrationTest.xml`이다. frozen source3파일은 `/private/tmp/mat277-r5-frozen-source.json`으로 검산한다.

### R5 implementation self-audit

| 항목 | 판정 및 최종 diff 근거 |
| --- | --- |
| Approved contract | PASS — 승인된6개 계약을 catalog.expected와 기존 validateMigrations 원문 비교에 대응시켰다. 미래 파일 허용과 실제 미래 이력 거절을 구분한다. |
| Scope | PASS — 이번 제품1/테스트2/계획1만 변경. 별도 baseline30파일과 기존 제품14파일의 개별 SHA256 모두 동일하다. SQL·SharedPostgres·MixedWriter·MAT-278/279 계획을 보존했다. |
| Responsibilities | PASS — catalog 파싱/기대 집합 계산은 같은 adapter 파일의 internal object, classpath 발견/DB 이력 검산은 adapter, 연결 수명은 기존 경계를 유지한다. unrelated coordinator나 공용 추상화를 추가하지 않았다. |
| Dependency direction | PASS — 기존 persistence adapter에서 기존 Flyway 의존성을 사용한다. port/application/domain/HTTP 의존 방향 변화 없음. |
| Data and invariants | PASS — 엄격한 전체 파일명 검증→Flyway 비교 의미의 중복 검사→경계 필터 순서. 원본 script와 Flyway 표시 버전 보존, DB history는 별칭 정규화/경계 필터 없이 exact set 비교. |
| Failure and lifecycle | PASS — 파싱 예외를 원인 노출 없이 SCHEMA_UNSUPPORTED로 변환한다. 기존 read-only/RR/timeout/rollback/close 코드와 assertion은 변경 없으며 migration32건 통과. DB 쓰기·repair·checksum 수정 없음. |
| External/framework contract | PASS — 사용 중인 Flyway12.4.0 소스의 fromVersion/getVersion/compareTo 의미와 실제 catalog 함수33건, DB128/129 roundtrip을 확인했다. 문자열·실수·Int 정렬을 사용하지 않는다. |
| Function documentation | PASS — 아래 함수별 근거에 따라 주석 정책4개를 적용했다. |
| Maintainability | PASS — 파싱 책임을 작은 내부 object로 국소화했고 정규식·오류 변환 원본은 한 곳이다. 어댑터 전체를 읽어 기존 SQL·연결·schema 판정을 보존했음을 확인했다. |
| Validation integrity | PASS — 실제 제품 함수를 직접 호출하는 단위 검증, 실제 classpath/Testcontainers migration 검증, 기존 CLI/service 검증을 실행했다. 오류 주입은 라이브러리 파싱 실패에만 한정하고 자동 해제한다. 최초 실패18/18 성공이며 기존 assertion 약화 없음. |
| HTTP/API | N/A — transport/API 변경이 없는 내부 catalog 호환 수정이다. |
| Residual risk | PASS — focused 검증의 범위를 명시했다. 전체 clean build/coverage QC, 독립 test/review 및 운영 규모 검증은 이번 실행으로 주장하지 않는다. 총괄 inspect의 full QC 재실행이 남아 있다. |

함수별 주석 판정(`comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit`):
- `validateMigrations`: PASS. 기존 private KDoc의 실제 파일/이력 대조 책임을 유지하고 DB 원문은 정규화·필터하지 않는 이유를 비교 위치에 명시했다.
- `CutoverProbeMigrationCatalog.expected`: PASS. 한국어 KDoc으로 전체 파일명 입력·지원 경계·반환 version/script·실패를 설명하고 미래 파일까지 먼저 검증하는 순서를 본문에 기록했다. 지원 schema 선택은 adapter 소유임을 명시했다.
- `CutoverProbeMigrationCatalog.unsupported`: N/A(별도 KDoc 생략). 매개변수 없는 private 한 줄 오류 생성이며 상태·자원 변경이 없다. 실패 의미는 이를 소유한 expected 계약에 문서화되어 있다.
- 나머지 adapter/Connections 함수: N/A(이번 의미 변경 없음). path-scoped diff에서 원문 history 처리, SQL, schema guard, 연결 설정·종료 코드가 동일하다.

최종 판정: **R5 구현 PASS, 미해결 FAIL 없음. 독립 test/review 인계 가능.** 기존 제품14파일 및 보존 baseline30파일, frozen source3파일의 SHA256 일치를 확인했다. 장기 문서 영향은 내부 호환 회귀 수정 후보로 inspect가 최종 판단한다. commit/push/PR·서버·운영·외부 상태 변경 없음.

### R5 독립 test matrix — MAT-277-R5-independent

test/refresh-rules/check 및 현재 승인 부록·실제 diff를 직접 대조하고 matrix 승인/guard를 수행했다. 기존 구현81/32 PASS를 독립 실행 근거로 재사용하지 않는다. 추가 제품/테스트 소스 편집 없이 아래를 검증한다.
| 위험 | 독립 검증 |
| --- | --- |
| 미래 파일 호환 | 실제 classpath V130_1 존재, DB128/129 safe/busy 및 전후 evidence 불변 |
| catalog 경계 | dot/underscore/multisegment·숫자순서·순서무관성·Flyway 표시 version/원래 script 보존 |
| fail-closed | 미래 malformed/null/정규화 alias 중복도 경계 필터 전에 거절, 파싱 예외 SCHEMA 분류 및 원인 비노출 |
| DB history 엄격성 | 기존 type/success/null/중복/script/exactset assertion 유지, 실제future130.1/129.0변조 거절·DB불변 |
| 연결/CLI 회귀 | 지원128/129, fixed SELECT/readOnly/RR/timeout/rollback-only/전역집계의 변경 없음 및 기존 Command/Service/Migration 테스트 |
| 최초 실패 회귀 | 보존 최초 XML의 실패18개 class/test 이름을 신규 XML의 성공과 직접 대조 |

시작 manifest 확인: frozen source3/3, preserved-before30/30, 기존 제품14/14 SHA256 일치. 스타일 검증 후 test 및 migrationTest에 task별 --rerun을 지정해 실행 캐시와 독립 재실행을 구분한다. 이번 편집은 계획 기록뿐이다.

### R5 독립 test 결과 / review 인계

실제 diff에서 변경은 기존 adapter의 expected catalog 계산과 같은 파일 내부 함수로 한정됨을 확인했다. DB raw history SELECT/검사, fixed SQL/전역집계, 지원128/129 guard, connection readOnly/RR/timeout/rollback-only는 동일하다. 기존 MigrationTest diff는 assertion 삭제·완화 없이 classpath 확인 및 future/alias3건 추가뿐이다. 추가 테스트 공백이나 제품 결함은 발견하지 않았다. 제품 adapter 및 모든 테스트는 이번 단계에서 읽기 전용으로 유지했다.

| Matrix | 독립 결과 |
| --- | --- |
| catalog 정상·경계·순서·중복·오류 | PASS — 실제 제품 함수 Catalog33건. 미래 버전 검증 후 제외, 숫자 segment 비교, 원본 script 유지, malformed/null/alias 중복 거절, 파싱 예외 SCHEMA 분류와 원인 비노출 |
| 실제 DB128/129·history·연결 | PASS — Migration32건. 실제 V130_1 classpath 존재, safe/busy 및 evidence 보존, future130.1 및129→129.0 raw 이력 거절, 기존 type/success/null/duplicate/script/exactset·timeout/읽기전용/RR/rollback assertion 유지 |
| CLI·서비스·구조 | PASS — Command26 + Service3 + Architecture19. schema 지원 확대·새 기능·설정 없음 |
| 최초 실패18건 | PASS — 보존 XML의 실패 class/test18개를 이번 최신 XML과 직접 매칭,18/18 성공 |
| 편집·소스 불변 | PASS — frozen source3/3, preserved-before30/30, 기존 제품14/14의 SHA256 전후 일치. 이번 편집은 계획 기록뿐 |

스타일 `ktlintMainSourceSetCheck ktlintTestSourceSetCheck` BUILD SUCCESSFUL(37s) 후 소스를 고정했다. 독립 focused 명령 BUILD SUCCESSFUL(57s), 일반81건/catalog33·Command26·Service3·Architecture19 및 migration32건 모두 failure/error/skip0. `test`와 `migrationTest`는 task별 --rerun으로 실제 실행됐고 compile은 UP-TO-DATE였다. 이번81/32는 구현자 또는 이전 단계 실행과 합산하지 않는다. 새 실패·복구 수정 없음.

재현(repository root):
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe ktlintMainSourceSetCheck ktlintTestSourceSetCheck
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --rerun --tests '*CutoverProbeMigrationCatalogTest' --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeServiceTest' migrationTest --rerun --tests '*CutoverProbeMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```
로그 `/private/tmp/mat277-r5-independent-style.log`, `/private/tmp/mat277-r5-independent-focused.log`; XML `mate-api/build/test-results/test/TEST-*.xml`, `mate-api/build/test-results/migrationTest/TEST-kr.co.mate.mate_api.adapter.out.persistence.deployment.CutoverProbeMigrationTest.xml`.
판정: R5 독립 test PASS, 미해결 finding/FAIL0, review 인계 가능. 전체 clean QC·coverage 및 기존fullQC skip4 해소는 이번 결과가 증명하지 않는다. 실제 후속V131/V132/운영 부하도 미검증이다. fullQC/commit/push/PR/서버/외부 상태/다른 채팅 메시지는 수행하지 않았다.

### Full QC4 회사 동시성 3건 읽기 전용 진단 — 2026-10-27

총괄 요청대로 test/refresh-rules/check와 진단 기록용 승인/guard를 수행했다. 회사 제품·테스트·timeout/assertion/엔진/CI 설정은 수정하지 않았다. 최초 보존 XML은 CompanyRegistrationPersistenceAdapterTest63건 중3개 ExecutionException이며, 원문의 알려진 오류는 register의 미매핑 non-null PostgreSQL constraint 분기다. SQLSTATE/constraint는 최초 XML에 없어 미확정이다. 시간초과·교착 또는 JDBC 인과로 분류하지 않는다.

동일 소스·기대·시간제한 및 원래 JUnit/ArchUnit 엔진을 유지해 아래 정확한 세 메서드만 max-workers1로 한 번 재실행했다. 이전 Jupiter init filter는 사용하지 않았다.
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --rerun --max-workers=1 --tests '*CompanyRegistrationPersistenceAdapterTest.실적 재사용 초기화와 번호 정정은 작업을 먼저 끝낸 뒤 기존 번호 실적을 모두 제외한다' --tests '*CompanyRegistrationPersistenceAdapterTest.새 실적 기록과 번호 정정이 겹치면 기록을 마친 행까지 기존 번호 실적에서 제외한다' --tests '*CompanyRegistrationPersistenceAdapterTest.번호 정정과 관리자 조회 완료는 회사부터 잠가 교착 없이 정정 결과만 남긴다' -Pkotlin.daemon.jvmargs=-Xmx4g
```

실제 결과: BUILD SUCCESSFUL(1m11s), 회사3건+Architecture19건=22건, failures/errors/skipped0. test는 실제 실행됐고 compile/jOOQ는 UP-TO-DATE였다. 최초 실패3개의 class/test 이름과 새 XML을 대조해3/3 성공 확인. 각 회사 case 시간은 요청 순서대로1.814s/0.557s/0.478s이며 이 시간으로 최초 실패의 원인을 추정하지 않는다.

서버 관찰: 실행 전 컨테이너 목록을 로컬 snapshot했다. 이후 신규 postgres의 생성시각·Testcontainers 라벨·mate_application_* DB 존재를 확인한 서버1대만 읽기 전용 관찰했다. 전체 로그/SQL/원문은 저장·출력하지 않고 ERROR의 고정 종류/SQLSTATE/constraint만 추출하도록 별도 watcher를 사용했다. 추출 ERROR0건; 실패가 재현되지 않아 최초 SQLSTATE/constraint 근거를 얻지 못했다. watcher는 stop 신호로 정상 종료했고 컨테이너/owner를 강제 종료하지 않았다. 관련 없는 서버는 조회하지 않았다.

소스 보존: `/private/tmp/mat277-before-full-qc4-frozen.json`31파일 SHA256이 시작·완료 모두 일치한다. 이번 repository 편집은 이 진단 기록뿐이며 /private/tmp에 관찰 script/시작목록/안전 요약/stop 파일만 생성했다.
증거: `/private/tmp/mat277-qc4-company-three-diagnostic.log`, `/private/tmp/mat277-qc4-safe-db-errors.json`, 최신 test XML의 회사3/Architecture19. 이전 fullQC 실패 원본은 `/private/tmp/mat277-qc4-CompanyRegistrationPersistenceAdapterTest.xml`에 유지된다.

판정: 집중 재현에서는 실패 미재현. 최초 fullQC4의3실패를 수정 완료·flaky·timeout·deadlock·JDBC 원인으로 확정하지 않는다. fullQC 전체 통과도 의미하지 않는다. 자동 수정·추가 반복은 수행하지 않는다. 추가 진단이 필요하면 같은 실패 시 PostgreSQL SQLSTATE/constraint 및 원 SQL 예외class만 수집하는 최소 계측을 별도 승인받아 implement 단계에서 검토한다. 원 SQL/메시지/detail/bind값 노출이나 오류 mapping 완화는 제안하지 않는다. commit/push/PR/서버설정/운영/다른 채팅 메시지 없음.

### Full QC4 후속 구분 진단 — 회사 등록 클래스 전체

총괄의 추가 명시 요청에 따라 동일 소스·기대·시간제한·기존 엔진을 유지하고 CompanyRegistrationPersistenceAdapterTest 전체를 한 번 실행했다. 별도 init/Jupiter 필터·코드 계측·설정 변경 없음. workflow check와 기록용 MAT-277-QC4-company-class-diagnostic 승인/guard를 수행했다.
```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe test --rerun --max-workers=1 --tests 'kr.co.mate.mate_api.adapter.out.persistence.companyregistration.CompanyRegistrationPersistenceAdapterTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```
실제 결과: BUILD SUCCESSFUL(40s), test task 실제 실행, 컴파일 UP-TO-DATE. 최신 XML은 이 클래스 **63건, failure/error/skip0**, suite time36.11s이며 최초 실패3개 이름도3/3 성공이다. 정확한 클래스 FQCN 필터로 이번 XML에는 Architecture가 포함되지 않았다. 엔진 설정을 바꾸거나 Jupiter만 선택한 것은 아니다. 앞선3+19 결과와 합산하지 않는다.
실행 전 컨테이너 목록과 신규 생성시각/Testcontainers 라벨/mate_application_* DB 존재를 대조해 이번 소유 PostgreSQL1대만 읽기 전용 관찰했다. 추출 요약에는 constraint/SQLSTATE 없는 미분류 PostgreSQL ERROR 패턴1종이 있다. 이벤트 횟수를 센 값이 아니며 전체 클래스 성공 상황에서 어느 테스트의 의도된 오류인지 특정하지 않았다. 최초 fullQC constraint의 증거로 연결하거나 원인을 추정하지 않는다. watcher는 정상 종료했고 임의 컨테이너/owner 종료·서버설정 변경 없음.
`/private/tmp/mat277-before-full-qc4-frozen.json`31파일 SHA256은 시작·종료 모두 일치. 제품/테스트/assertion/timeout/CI 설정 편집 없음. repository 변경은 이 기록뿐이다.
증거: `/private/tmp/mat277-qc4-company-class-diagnostic.log`, `/private/tmp/mat277-qc4-class-safe-db-errors.json`, 최신 CompanyRegistrationPersistenceAdapterTest XML. 원래 실패 XML은 별도 보존본 유지.
판정: **동일 조건의 클래스 전체에서도 pass하므로 클래스 내부 fixture 요인만으로는 재현되지 않았다.** 전체 suite 상호작용 또는 최초 제약 원인은 여전히 미확정이다. flaky/timeout/deadlock/JDBC 인과 또는 수정 완료로 결론내리지 않는다. 요청대로 더 반복하지 않으며 fullQC/제품수정/Git/서버/운영/다른채팅메시지 없음.

### Full QC4 임시 SQL 예외 계측 준비 — review 대기

### Full QC4 전체 일반 테스트 observer 진단 결과 — 2026-10-27

총괄의 후속 명시 승인에 따라 원본 frozen31 및 reviewed 도구4개 hash 일치를 확인하고 아래 명령을 정확히 한 번 실행했다. test filter, 추가 엔진 필터, assertion/timeout 변경 없음. 추가 Docker 로그 polling/DB metadata 관찰 없음. 이 실행은 최종 기본조건 QC가 아닌 observer opt-in 진단이다.

```sh
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe -I /private/tmp/mat277-company-diagnostic/diagnostic.init.gradle -Pmat277CompanyObserver=true clean test --rerun --max-workers=1 -Pkotlin.daemon.jvmargs=-Xmx4g
```

결과: **BUILD SUCCESSFUL in 17m 56s, exit0**. 실제 일반 XML 합계5694건, failures0/errors0/skipped4로 기준과 일치했다. skip은 MinioPresignedPutIntegrationTest1, CompanyDocumentUploadFlowIntegrationTest2, NaraRangeBoundHttpContractIntegrationTest1이다. migrationTest/build/coverage/CI는 실행하지 않았다. clean 후 프로젝트 compile/codegen은 FROM-CACHE/NO-SOURCE였으며 일반 test는 실제 실행됐다.

회사 class63메서드 각각 고정 method SHA256으로 XML test와 이벤트를 연결했다. **63/63에서 INSTALLED·TRANSACTION_INSTALLED·RESTORED·TRANSACTION_RESTORED 각1개, lifecycle 총252개**, 모든 identityVerified=true, 원 execute provider count1/transaction provider count0이 복구 시 일치했다. 실패/중첩/누락 flag0. 최초 fullQC4 실패3메서드도 최신 XML에서3/3 성공이다.

실제 SQL_EXCEPTION 이벤트4개는 모두 성공한 기존 오류·rollback 검증 메서드 `외부 REUSE 등록의 제안 알림 실패는 새 회사 소속 case까지 rollback하고 retry한다`에 연결됐다. hash는 `dad834f7b8549382a23dbdeda3bfe74c110b8ccf03bd70cff7b78b971cc226a2`, UTC는2026-10-27T09:40:33.541128Z~09:40:33.542984Z다. 해당 테스트에는 등록 실패 예상 assertion과 rollback/retry 검증이 있다. 허용 metadata는 다음뿐이다.

| phase | SQLSTATE | constraint | class |
| --- | --- | --- | --- |
| execute | P0001 | null | java.sql.BatchUpdateException |
| execute | P0001 | null | org.postgresql.util.PSQLException |
| transaction | P0001 | null | java.sql.BatchUpdateException |
| transaction | P0001 | null | org.postgresql.util.PSQLException |

이는 같은 예외 chain의 두 관찰 경로 출력이며 독립 실패4건이나 최초3실패의 원인 증거가 아니다. 실제 실행에서도 observer 두 경로의 연결을 확인했지만, 최초 실패의 제약명/SQLSTATE는 여전히 미확정이다. 판정은 **진단 조건 통과·최초 실패 미재현**이며 수정 완료/기본 QC 통과/flaky/timeout/deadlock/JDBC 인과로 결론내리지 않는다.

증거 보존: 최초 회사 XML `/private/tmp/mat277-qc4-CompanyRegistrationPersistenceAdapterTest.xml` 유지, 직전 focused XML은 `/private/tmp/mat277-company-diagnostic/before-full-diagnostic-xml/`, 최신 전체 XML은 `full-diagnostic-xml/`, 안전 이벤트는 `full-diagnostic-safe-events.json`, test/hash/flags별 집계는 `full-diagnostic-summary.json`, 실행 로그는 `full-diagnostic.log`에 보존했다. 안전 요약에 SQL/message/detail/bind는 포함하지 않는다. reviewed4/frozen31 hash는 실행 후에도 모두 동일했다. workflow check와 MAT-277-QC4-full-observer-diagnostic-record guard 후 계획만 기록했다. 제품/회사test/설정/서버/권한/Git 변경, 자동 재시도, 다른 채팅 메시지 없음. 후속 지시 대기.

### 임시 observer 준비 및 좁은 검증 기록

후속 검증 완료(2026-10-27): 정적 review PASS 이후 총괄이 승인한 컴파일·원래3메서드·순수 합성 self-check만 수행했다. 아래 준비 시점의 미실행 표시는 이 후속 결과로 보완하며 전체 suite 원인 판정은 여전히 미확정이다.

- reviewed 임시4파일 및 frozen source31개 SHA256을 실행 전후 대조해 모두 동일했다. 원래 observer/init/service/review 문서를 수정하지 않았다. 추가 helper와 init은 `/private/tmp/mat277-company-diagnostic/selfcheck/`, `selfcheck.init.gradle`에만 만들었다.
- `.agents/bin/gradle-safe -I /private/tmp/mat277-company-diagnostic/diagnostic.init.gradle compileMat277Observer --max-workers=1 --info`: PASS(5s). task graph와 실행 task는 compileMat277Observer 하나였다. project main/test/codegen task 없음. compiler toolchain은 openjdk-21.0.2, 생성 class4개 모두 major65다.
- 같은 wrapper에서 `-I .../diagnostic.init.gradle -Pmat277CompanyObserver=true test --rerun --max-workers=1` 및 원래 실패3개 exact method filter, 기존 `-Pkotlin.daemon.jvmargs=-Xmx4g`로 실행: PASS(55s). 회사3+기존 Architecture19=22건, failures/errors/skipped0. 엔진·assertion·timeout 변경 없음. 정상 test 의존 main/test compile·codegen task들은 UP-TO-DATE/NO-SOURCE였다.

| 원래 실패 메서드 | 고정 method SHA256 | 결과 | 설치/복구 |
| --- | --- | --- | --- |
| 실적 재사용 초기화와 번호 정정은 작업을 먼저 끝낸 뒤 기존 번호 실적을 모두 제외한다 | 5a84b1d7c520e2875c849b4c5490ea4190398a9c7ba3c426e9cef74125701a1f | PASS 1.809s | execute/transaction 각 install1·restore1 |
| 새 실적 기록과 번호 정정이 겹치면 기록을 마친 행까지 기존 번호 실적에서 제외한다 | 955a380318e09cc798705c84660b80e26ef8d8af1393f3b4530040198aa5a3d7 | PASS 0.512s | execute/transaction 각 install1·restore1 |
| 번호 정정과 관리자 조회 완료는 회사부터 잠가 교착 없이 정정 결과만 남긴다 | f5bbcbdb5601af989fbb0a248d93e2c0189a254e979a59fd8f9a99ae0627e63c | PASS 0.408s | execute/transaction 각 install1·restore1 |

각 hash의 flags4개, 총12개를 XML에서 확인했다. 모두 identityVerified=true, 원 execute provider1·transaction provider0이 설치/복구 시 일치했다. 설치·복구 실패/중첩 flag0, 실제 SQL_EXCEPTION 출력0. 실제 테스트에서 SQL 예외가 관찰되지 않았으므로 최초 실패의 SQLSTATE/constraint 원인은 아직 미확정이다.

별도 pure-Java self-check는 `.agents/bin/gradle-safe -I /private/tmp/mat277-company-diagnostic/selfcheck.init.gradle runMat277SyntheticCheck --max-workers=1` PASS(3s). 실행 task는 임시 helper compile/run 두 개뿐이다. Spring·DB connection·Flyway·Testcontainers를 시작하는 코드 없이 DefaultConfiguration과 proxy context, 고정 PSQLException metadata만 사용했다. derive된 configuration에서 실제 observer의 execute/rollbackStart callback을 호출하여 phase별 SQLSTATE23514, constraint mat277_synthetic_constraint, class org.postgresql.util.PSQLException을 각1건 확인했다. callback이 허용 getter 이외 context 접근을 하지 않았고 두 provider 배열 원 참조 복구 및 복구 후 derived listener 출력0을 assertion으로 검증했다. 합성 확인은 실제 DB commit 실패 재현 증거가 아니다.

안전 증거: `/private/tmp/mat277-company-diagnostic/three-safe-records.json`, `validation-summary.json`. 모든 Backend Gradle 실행은 공통 wrapper/lock과 process-only DOCKER_HOST를 사용했다. 전체suite/CI/fullQC, 제품/회사test/서버설정 변경, 인위적 DB 오류 주입, Git 변경명령, 다른 채팅 메시지 없음. 다음 전범위 진단은 총괄 후속 지시 대기.

총괄의 명시 요청에 따라 MAT-277-QC4-company-observer-preparation matrix/guard 후 도구 소스와 이 기록만 준비했다. 컴파일·Gradle·테스트 실행은 아직 금지이며 실행하지 않았다. 제품/회사 테스트 및 frozen source31개는 읽기 전용이다.

준비물은 `/private/tmp/mat277-company-diagnostic/`의 `src/mat277/diagnostic/CompanySqlObserver.java`, ServiceLoader 등록 resource, `diagnostic.init.gradle`, `REVIEW.md`다. REVIEW.md에 검토 가능한 코드 경로, 별도 컴파일/진단 실행 명령, 합성 출력과 복구 검증 조건을 기록했다. repository source/CI/의존성 수정 없음.

| Matrix | 준비 및 확인 | 실행 상태 |
| --- | --- | --- |
| 정확한 회사 테스트 FQCN만 계측 | BeforeEach에서 Spring DSLContext Configuration 조회, 타 클래스는 즉시 반환 | 미실행 |
| 기존 변환기/transaction 보존 | ExecuteListenerProvider 및 TransactionListenerProvider 배열의 원 참조·객체 identity·순서 보존, 각각 관찰자1개 추가 | 정적 확인, runtime 미검증 |
| execute/commit 실패 원인 | ExecuteContext.sqlException 및 rollbackStart의 TransactionContext.causeThrowable에서 bounded cause/nextException 순회 | 미실행 |
| 안전 출력 | 검증된 SQLSTATE/constraint/SQLException class만 출력; UTC·고정 method SHA256·고정 phase만 부가; SQL/message/detail/bind/fixture/인수 읽기·출력 없음 | 코드 검토 준비 |
| 비침습 best-effort | 설치/관찰/복구 오류는 고정 flag로만 알림; 기존 test failure로 던지지 않음; transaction/exception/SQL 수정 없음 | runtime 미검증 |
| 복구 | AfterEach와 Store cleanup에서 두 배열을 독립 복구, 개수·순서별 identity와 원 배열 참조 검증; 파생 listener 비활성화 | 모든 INSTALLED/TRANSACTION_INSTALLED에 RESTORED/TRANSACTION_RESTORED 확인 필요 |

실제 Spring Boot4.0.6 BOM은 jOOQ3.19.32이며 해당 로컬 JAR의 javap 읽기로 derive의 provider 전달과 set의 배열 참조 보존을 확인했다. DefaultDSLContext.transactionResult0의 commit 실패는 committed=false에서 원인을 TransactionContext에 저장한 뒤 rollbackStart로 전달한다. 따라서 deferred constraint 누락을 줄이기 위해 transaction 관찰자도 필요하다고 판단했다. cause(Exception)과 causeThrowable()은 같은 Throwable 필드를 사용한다. 기존 TransactionProvider/commit/rollback을 교체하지 않는다. 3.21.7 소스만을 실제 버전 근거로 쓰지 않는다.

한계: 일반 서버 ERROR 로그는 constraint 이름을 보장하지 않는다. 임시 도구도 아직 컴파일/실행되지 않아 callback 연결·복구 성공을 증명하지 않는다. 기존 listener가 먼저 throw하거나 jOOQ 밖에서 transaction이 끝나면 관찰이 누락될 수 있다. execute/transaction 중복 관찰 가능, transaction phase만으로 commit 원인 확정 불가. 동일 Configuration을 다른 테스트가 동시에 사용하는 환경까지 격리를 보장하지 않으므로 기존 순차 정책 확인이 필요하다. 별도 review 후 컴파일/실행 지시를 기다린다.


### R5 독립 review 최종 판정 (2026-10-27)

review launcher/refresh-rules/check를 실행했다. 이미 읽은 여섯 필수 Skill 관점을 적용하여 현재 승인 계약, adapter 전체 타입, path-scoped diff, 실제 catalog 단위 검증, migration 추가 assertion, 최초/최신 XML과 독립 실행 로그를 직접 검토했다. 기록은 MAT-277-R5-review-record approve/guard 후에만 추가한다.

| Finding | 처리 | 독립 근거 |
| --- | --- | --- |
| R5 — 정상 미래 V130_1 파일을 정수 전용 parser가 거절 | 반영 · 해결 | 실제 validateMigrations가 같은 파일 내부 catalog 함수를 호출한다. 전체 이름의 엄격 문법·Flyway 파싱·TreeMap 비교 기준 별칭 중복 검사를 완료한 뒤 경계 이하만 선택한다. 정상 미래 파일과 malformed/중복 미래 파일을 구분하며 지원 schema는128/129로 고정돼 있다. |
| R1~R4 | 해결 유지 | 이번 변경은 승인된 adapter1/테스트2/계획에 한정한다. 기존 제품14 및 preserved-before30파일 hash가 모두 동일하다. 이전 해결 영역을 변경하지 않았다. |

정확성/책임 검토 PASS: classpath 발견과 DB 대조는 adapter, 순수 파일명 catalog 계산은 동일 파일 internal object, 연결 수명은 기존 Connections가 소유한다. 버전은 MigrationVersion의 수치 비교 의미로 정렬·중복 판정하고 원래 script를 보존한다. 문자열 정렬/Int 변환 및 새 공용 계층·의존성·지원 schema 확대 없음.

보안/실패 검토 PASS: DB history는 raw version/script의 exact set 대조를 유지하며 미래 이력을 필터하거나 별칭 정규화하지 않는다. SQL type/success/null/duplicate 검사가 유지되고 parsing 실패는 cause 없는 SCHEMA_UNSUPPORTED다. 기존 필수 컬럼·fixed SELECT·전체 Job 집계·readOnly/RR·timeout·rollback-only/close가 diff에서 불변이다. DB 쓰기/migrate/repair/checksum 변경 없음. HTTP API 관점 N/A.

검증 무결성 PASS: Catalog33건은 실제 제품 함수에 정상·malformed·별칭 중복·숫자순서·입력순서 변경을 주며 parsing 실패 주입만 static mock으로 격리한다. 기존 MigrationTest assertion 제거/완화 없이 classpath V130_1 확인, 실제 미래130.1 history 및129.0 변조 거절/DB evidence 불변3건이 추가됐다. 기존 CLI/service/연결 검증도 유지한다.

직접 검산: 최신 일반 XML81건(Catalog33/Command26/Service3/Architecture19), migration XML32건 모두 failures/errors/skipped0. 최초 XML 실패18개 class/test가 최신 XML에서18/18 성공이다. 독립 로그에서 test/migrationTest 실제 실행과 BUILD SUCCESSFUL(57s), 스타일 BUILD SUCCESSFUL(37s)을 확인했다. frozen source3/3, 기존 제품14/14, preserved-before30/30 SHA256 일치, git diff --check PASS.

최종 판정: R5 해결, 추가 finding 없음. 미해결 P0=0/P1=0/P2=0/P3=0, 독립 review PASS. 총괄 inspect의 전체 clean build/coverage QC 재개 가능. 이번81/32는 과거 결과와 합산하지 않으며 전체 QC 통과·coverage 충족·기존skip4 해소를 증명하지 않는다. 합성 ALTER와 실제 후속V131/V132 실행은 별개이고 후속 실제 migration/운영 부하 검증은 이 focused 범위 밖이다. review에서는 제품/테스트 편집, Gradle 실행, commit/push/PR·서버·외부 상태·다른 채팅 메시지를 수행하지 않았다.
