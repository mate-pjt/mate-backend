---
status: approved
readiness: ready
active_track: MAT-277-contract-method-grade
linear_issue: MAT-277
repository: mate-backend
parent_issue: MAT-276
---

# MAT-277 — backend: 제한경쟁 등급과 원문 분리 보존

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
