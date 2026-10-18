---
status: approved
readiness: ready
active_track: MAT-270-maintenance-release
linear_issue: MAT-270
repository: mate-backend
parent_issue: MAT-269
---

# MAT-270 — 검증 이미지의 배포 방식과 구버전 작업 확인

## 1. 승인과 인계 경계

**현재 재개 계약:** 최초 구현과 독립 TEST의 결과는 §12–13에 보존한다. 사용자가 승인한 커버리지 합산·CLI/SDK 내부 검증 경계 보완은 §14만 수행하며, 기존 TEST FAIL을 완료/PASS로 덮어쓰지 않는다.

2026-10-13 KST 총괄이 전달한 사용자 승인:

> 일반배포유지; 중단필요만 빌드검증이미지준비 완료 → 수집 idle 최대 10분 대기 / 계속 busy면 old 유지 배포보류 → 수집차단 old 정상종료·구버전 잔여작업 확인 → new 정상확인 후 원래 수집 복구; Infra 자동화 + Backend 배포설정/read-only 검사 분리; 구현테스트리뷰 일괄진행; 최초서버도구설치/운영전환 별도확인.
>
> 이 방식으로 구현·테스트·리뷰 진행.

총괄은 이어 MAT-269 최종 §3/4의 고정 `--mate-cutover-probe`, 제한된 stdin, 이미지 labels를 대조해 이 Backend 설계를 완결하고, 동일 범위 단계별 재승인을 요구하지 말라고 지시했다. 아래는 이 승인 안에서 확정한 기술 계약이다. `approved/ready`는 별도 implement 대화가 시작할 수 있다는 뜻이다. 총괄이 최종 계획을 읽고 implement 대화를 생성하기 전 이 design 대화는 제품을 수정하지 않는다. 최초 설치·실제 배포·운영 DB 접속·수집 제어·commit/push/PR은 승인되지 않았다.

- worktree: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat270`
- branch: `codex/MAT-270-maintenance-release`
- base/조사 HEAD: `2badb92f23279e1e6d159589653a926536ea2f73` (dev)
- 시작 시 tracked/untracked 변경 없음. 기존 MAT-267 계획은 이 branch의 Git 이력에 보존된다.
- 다른 Backend checkout, MAT-265 WIP, MAT-254는 읽거나 수정하지 않았다.
- design launcher, refresh-rules, check 수행. design-first-gate, backend-architect, security-auditor, grill-me, to-issues 적용. HTTP 변경이 없으므로 api-design-principles의 HTTP 계약 검사는 N/A다.
- 최소 장기 문서: `mate-docs/docs/runtime/collection/recovery-and-readiness.md`.
- Infra는 MAT-269 worktree의 plan §3/4, 기존 compose/deploy와 IAM/Parameter Store 선언만 read-only 참조했다. 다른 대화로 직접 메시지를 보내거나 외부 상태를 변경하지 않는다.

범위 원천은 [실제 MAT-270](https://linear.app/mate-pjt/issue/MAT-270)이다. 아래 표는 직접 읽은 이슈와의 대조이며 별개의 범위 원천이 아니다. 정확한 파일·검증 목록은 총괄이 Linear에 동기화한다.

| 실제 이슈 항목 | 이 계획에서의 구현 계약 |
| --- | --- |
| goal | MAT-269가 같은 검증 이미지의 배포 방식·호환 경계를 읽고, 앱/migration 실행 전 구버전 미처리 작업을 확인한다. §3–6 |
| done_when | PR 검증만, verify→artifact ID→publish digest 유지, 고정 read-only 검사, 지원하지 않는 상태 거절, 기존 이력 불변. §3–8 |
| non_goals | MAT-267 재설계, MAT-254, MAT-265 통합, bridge, DB reset/repair/실패 정리, 운영 적용, runner 광범위 권한 제외. §1/7 |
| allowed_files | 이슈의 CI/runtime metadata/진입점/테스트 후보를 §9의 정확한 파일로 좁혔다. 현재 편집은 이 계획 하나다. |
| risk_checks / validation | 이슈의 비밀 비노출·미처리 작업 누락·schema 거절·격리 DB 검증 요구를 §5/6/10에 구체화한다. |
| dependency | parent MAT-269의 root 도구가 소비. Backend 산출물은 독립 검증 가능하고 운영 자동 전환 활성화는 두 저장소 검증과 별도 설치 승인 뒤다. |

## 2. 코드에서 확인한 문제와 책임

- `IndustrySourcePayloadJobHandler.prepare`는 `industry-master-v3` 외 버전을 영구 실패로 처리한다. 기존 v2 pending을 새 worker가 자동 승계한다고 가정할 수 없다.
- `NaraSourcePayloadProcessingJobPersistenceAdapter.findRecoveryCandidateIds`는 payload type별 전역 복구 후보를 조회한다. current pointer/특정 run readiness만으로 검사하면 누락이 생긴다.
- `NaraSourcePayloadJobRecoveryService`는 RECEIVED, RETRY_WAIT, stale PROCESSING을 다시 제출하거나 소진된 시도를 FAILED 처리한다. 배포 검사는 이를 호출하거나 이력을 바꾸지 않는다.
- `AsyncConfig`의 executor 종료 대기는 30초다. Compose의 Spring shutdown phase 5분 및 컨테이너 관찰 시간과 다른 값이다. 이 이슈는 종료 시간을 바꾸지 않는다.
- V127은 업종 raw에 current job pointer와 공통 Job/link를 도입했고, V128은 run을 도입했다. V129가 v3/부분 게시를 추가했다. 기존 migration은 전부 불변이다.
- 정상 prod main은 Spring을 시작하며 Flyway, scheduler와 worker를 활성화한다. 따라서 별도 profile로 Boot를 띄우고 일부 bean만 끄는 방식은 사용하지 않는다.

책임은 `main의 사전 분기 → CLI adapter → probe use case/service → 읽기 전용 snapshot port → SSM/JDBC adapter`다. 새 HTTP API·업무 테이블·업무 Job 상태·도메인 writer는 없다. probe만 명시적으로 생성해 주입하고 Spring component scan이나 애플리케이션 context는 만들지 않는다.

## 3. 소스 → JAR → artifact → 이미지 계약

소스의 고정 일반 파일 `ops/runtime/deployment-policy.json`:

```json
{"schema":1,"mode":"maintenance","writer_epoch":1}
```

- 정확히 세 키만 허용. duplicate key, BOM/손상 UTF-8, 추가 키, bool/문자열/실수로 된 정수, 음수/범위 초과, unknown schema/mode 거절. schema=1, mode=`rolling|maintenance`, writer_epoch=0..65535의 정수다. 현재 구현/검사 대상은 epoch 1뿐이다. 새 epoch의 검사 기능은 별도 계약이 필요하다.
- MAT-267과 호환되지 않는 기존 prod writer는 epoch 0, 이 branch의 writer는 epoch 1이다. 최초 release는 maintenance. 이후 호환 release가 rolling을 선택하려면 같은 epoch를 유지한 소스 변경으로 명시한다. mutable repo variable은 mode를 고르지 않는다.
- Gradle `processResources`가 이 파일을 `META-INF/mate/deployment-policy.json`으로 JAR에 넣는다. 소스/생성 경로를 고정하며 일반 파일이 아니면 실패한다. 일반 main/worker 동작에는 영향을 주지 않는다.
- PR에서도 실제 policy 검증, 전체 QC와 JAR의 내장 policy 일치 검사를 실행한다. PR은 artifact publish, GHCR login, self-hosted deploy를 시작하지 않는다.
- verify의 runtime context에 `deployment-policy.json`을 추가한다. 허용 파일은 `app.jar`, `Dockerfile`, `.dockerignore`, `deployment-policy.json`, `manifest.json`뿐이다. 기존 세 파일 및 policy의 sha256을 기록한다.
- manifest의 정확한 top-level 키는 `source_sha`, `run_id`, `run_attempt`, `sha256`, `deployment_policy`다. `deployment_policy`는 엄격히 읽은 policy 객체와 일치해야 한다. source policy bytes=JAR entry bytes=context policy bytes를 verify/publish 모두 확인한다. JAR의 중복 entry도 거절한다.
- publish는 immutable artifact ID, event SHA, run ID, 성공한 verify attempt, 모든 파일의 hash와 policy 동등성을 다시 검사한다. 새 checkout/Gradle rebuild를 하지 않는다. 이미지에는 검증된 app.jar만 들어가며 policy는 그 JAR 내부에 있다. 기존 Dockerfile/.dockerignore 변경은 필요 없다.
- `Validate source and runtime inputs`의 검증 결과만 GITHUB_OUTPUT의 제한된 값으로 내보내 아래 labels를 설정한다. 임의 원문을 shell/eval로 실행하지 않는다.

| 이미지 config label | 정확한 값/출처 |
| --- | --- |
| `org.opencontainers.image.source` | `https://github.com/mate-pjt/mate-backend` |
| `org.opencontainers.image.revision` | 검증한 source SHA |
| `io.mate.deploy.schema` | `1` |
| `io.mate.deploy.mode` | 검증 policy의 `rolling` 또는 `maintenance` |
| `io.mate.deploy.writer-epoch` | 검증 policy writer_epoch의 십진 문자열 |
| `io.mate.deploy.run-id` | 검증 manifest와 일치하는 GitHub run ID |
| `io.mate.deploy.verify-attempt` | 현재 publish attempt가 아니라 성공 verify의 attempt |

이미지 digest는 labels와 app.jar가 포함된 config/layers에 결합된다. 이것은 기존 신뢰된 publisher 권한을 전제로 한 결합이며 별도 서명·CI 성공 attestation을 새로 제공하는 것은 아니다.

VM job은 기존 root wrapper, 제한된 digest 인자, permissions 없음, checkout/artifact download/로그인 없음 계약을 유지한다. prod wrapper에는 digest 하나만 전달한다. prod timeout만 MAT-269의 총 budget에 맞춰 75분으로 바꾼다. test timeout/command/배포 흐름은 그대로다. `MATE_PROD_DEPLOY_ENABLED`는 기존 전체 운영 배포 on/off 용도로만 유지한다.

## 4. 고정 probe 입출력과 호환 세대

이미지의 기존 ENTRYPOINT에 인자 **정확히 하나** `--mate-cutover-probe`를 전달한다. main은 어떤 SpringApplication 호출보다 먼저 이 인자를 검사한다. `--mate-cutover-probe=...`, 오탈자 접두사, 추가 인자, Spring profile/URL/SQL/path/main-class 옵션 혼합은 Boot로 fallback하지 않고 거절한다. 이 인자가 없는 일반 앱 시작은 기존 경로를 유지한다.

stdin은 root 도구가 작성하고 EOF로 닫는 최대 256 bytes UTF-8 JSON 한 줄이다. 정확한 키:

```json
{"schema":1,"from_writer_epoch":0,"to_writer_epoch":1}
```

- schema=1, epoch=0..65535 정수. duplicate/추가/누락 키, bool/문자열/실수, 여러 줄, EOF 누락, 크기 초과, 잘못된 encoding을 거절한다.
- 지원 pair는 **0→1, 1→1만**이다. to는 내장 deployment-policy의 writer_epoch와 일치해야 한다. missing/malformed 내장 policy도 거절한다.
- from은 DB가 추측한 writer 버전이 아니라 **Infra가 확인한 ledger의 현재 writer 호환 세대**다. 출력은 검증된 입력 pair를 그대로 되돌린다. schema만 보고 ledger를 수정하거나 최초 writer를 자동 채택하지 않는다.
- `0→1`은 온전한 V128 schema만, `1→1`은 온전한 V129 schema만 지원한다. 낮은/높은/다른 schema 또는 pair/schema 불일치는 unknown이다. 실패한 전환에서 floor가 1인데 DB는 V128인 경우도 자동으로 예외 처리하지 않는다. 이는 별도 복구 검토 대상이다.
- `1→1`에서도 남아 있는 legacy/v2 nonterminal을 전부 검사한다. 같은 epoch라는 이유로 검사 결과를 0으로 만들지 않는다.

성공 또는 busy에서만 exit 0, stdout에 다음 형식 JSON 한 줄+개행, stderr는 비어 있다.

```json
{"schema":1,"from_writer_epoch":0,"to_writer_epoch":1,"status":"safe","incompatible_nonterminal":0}
```

`safe` iff count=0, `busy` iff count>0. count는 0..Long.MAX_VALUE JSON 정수다. overflow는 거절한다. 나머지 출력·누락·unknown 상태·비정상 exit·timeout은 Infra가 unknown으로 판단한다. unknown은 성공 JSON으로 출력하지 않는다.

기본 실패 exit=20, stdout 비움, stderr는 고정 코드 하나만 출력한다: `CUTOVER_PROBE_INVALID_INPUT`, `CUTOVER_PROBE_UNSUPPORTED_CONTRACT`, `CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE`, `CUTOVER_PROBE_SCHEMA_UNSUPPORTED`, `CUTOVER_PROBE_INCONSISTENT_HISTORY`, `CUTOVER_PROBE_DATABASE_UNAVAILABLE`, `CUTOVER_PROBE_TIMEOUT`, `CUTOVER_PROBE_INTERNAL_FAILURE`. 원래 예외 메시지/cause/stacktrace/SQL/설정값/ID/원문을 포함하지 않는다. stdout/stderr를 외부 SDK/JDBC 초기화 전에 격리하고 저장한 출력 스트림에는 최종 허용 응답만 쓴다. 이 정책은 별도 유한 probe process에만 적용한다.

## 5. 실행·인증·읽기 전용 경계

### 인증과 설정

- 실제 운영 credential/SSM 값은 설계·로컬 검증에서 조회하지 않는다.
- 기존 AWS SDK v2와 runtime Roles Anywhere identity를 재사용한다. `ProfileCredentialsProvider`를 고정 profile `mate-prod-runtime`, 고정 `/run/identity/config`로 명시 생성한다. env/default credential chain으로 다른 자격 증명에 fallback하지 않는다. root 관리 config의 기존 credential_process만 사용하며 probe 입력으로 명령/경로를 받지 않는다.
- region은 기존 runtime과 같은 `ap-northeast-2`, SSM endpoint는 이 region의 AWS 표준 endpoint로 고정한다. 외부 endpoint override, JVM/env URL, test/prod 선택 인자는 받지 않는다.
- 단일 GetParameters 요청(withDecryption=true)의 이름은 정확히 다음 3개다: `/mate/prod/backend/spring.datasource.url`, `/mate/prod/backend/spring.datasource.username`, `/mate/prod/backend/spring.datasource.password`. missing/duplicate/unexpected 이름/빈 값은 거절한다. 전체 prefix 조회, 메일/OAuth/업무 secret 조회는 하지 않는다.
- Infra `mate_infra/components/identity.py`에는 기존 runtime이 이 prefix의 GetParameter/GetParameters/GetParametersByPath를 읽는 권한이 이미 있다. 새 IAM/DB role/관리자 credential/Secrets Manager 접근은 없다. 실제 적용된 권한은 최초 설치 시 검증하며 선언만으로 운영 접속 성공을 주장하지 않는다.
- 기존 `RuntimeDatabaseBoundary.validate("prod", ...)`를 재사용한다. 단일 host, `mate_prod`, `mate_prod_app`, verify-full을 요구하고 probe에서는 CA 경로가 정확히 `/run/rds-ca-bundle.pem`인지 추가 검사한다. 원격 URL의 허용된 옵션이라도 timeout/ApplicationName은 고정 probe 값으로 정규화한 뒤 연결해 임의 값이 timeout을 늘릴 수 없게 한다. 실제 URL/계정/비밀번호를 command line/env/file/로그로 복사하지 않는다. credential 객체는 자동 toString이 있는 data class로 만들지 않는다.

AWS의 [외부 process credential 문서](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-process.html)는 기존 helper를 SDK에서 사용하는 경계를 뒷받침한다. 문서와 실제 고정 SDK 동작의 일치는 구현 테스트에서 확인한다.

### DB transaction과 시간 제한

- Spring/Hikari/Flyway/jOOQ codegen/worker/scheduler/HTTP/context를 실행하지 않는다. PostgreSQL JDBC connection 하나와 고정 SELECT만 쓴다. 정상 앱의 persistence는 변경하지 않는다. 이 startup 진단은 V128/V129 양쪽을 조회하므로 최신 generated record에 의존하지 않는 전용 JDBC adapter로 격리한다.
- 접속부터 `default_transaction_read_only=on`, JDBC readOnlyMode와 isReadOnly=true, autoCommit=false, REPEATABLE_READ를 고정한다. 첫 고정 statement로 READ ONLY transaction을 명시하고 `transaction_read_only=on`을 확인한 뒤 snapshot을 읽는다. 조회가 끝나면 rollback/close한다.
- `statement_timeout=5s`, `lock_timeout=1s`, `idle_in_transaction_session_timeout=10s`, connectTimeout=5s, socketTimeout=10s. 설정도 고정 SET LOCAL/driver properties이며 입력 SQL은 없다. SELECT FOR UPDATE, lock/DDL/DML, advisory lock, function/procedure 호출로 업무 상태를 바꾸는 SQL은 금지한다.
- SSM 총 API timeout=15s, attempt timeout=5s, 자동 retry는 끈다. stdin/credential process까지 포함한 전체 probe 상한은 60초. SDK helper가 이 예산을 보장하지 못하면 상위 bounded runner가 유한 종료를 보장해야 하며 timeout을 성공으로 바꾸지 않는다. 구현 시 고정 SDK의 credential_process timeout 동작을 확인한다. 새 외부 도구/권한을 추가해야 한다면 총괄에 범위 변경을 반환한다.
- Infra는 별도로 컨테이너 시간 제한/종료/ID를 확인한다. timeout 때 컨테이너가 남으면 unknown과 journal을 유지한다. 강제 제거 후 재실행하지 않는다.

[pgJDBC readOnlyMode 문서](https://jdbc.postgresql.org/documentation/use/)상 readonly의 적용은 transaction 방식에 달려 있으므로 단순 annotation/힌트만으로 주장하지 않고 실제 DB write 거절 테스트를 수행한다. 기존 app role 자체는 writer 권한이 있으므로 이것은 전용 코드·고정 SQL·DB read-only transaction 경계이며, 별도 read-only DB 계정으로 격리했다는 주장은 하지 않는다.

## 6. 정확한 schema와 잔존 Job 판정

검사는 하나의 read-only snapshot에서 다음 순서로 진행한다. 반환하는 것은 schema의 지원 여부와 집계 숫자뿐이다.

1. `public.flyway_schema_history`에서 version/type/script/success를 읽는다. 선택한 V128/V129까지의 **이미지에 포함된 실제 versioned migration 파일 목록과 정확히 같은 version/script 집합**, SQL type, success=true를 요구한다. 누락/중복/실패/baseline/unknown/future 이력은 거절한다. 버전 번호가 연속이라고 가정하지 않는다. 기존 checksum을 수정하거나 Flyway validate/migrate/repair를 호출하지 않는다. 이 probe는 모든 과거 SQL checksum의 재검산/전체 DB 무결성 검사가 아니다.
2. pg_catalog/information_schema의 고정 조회로 관련 relation이 public의 실제 table이고 필요한 컬럼의 이름/타입/nullability가 맞는지 확인한다. 대상은 `nara_source_payload_processing_jobs`, `industry_source_payload_job_links`, `industry_source_payloads`, `industry_master_sync_runs`다. V129의 `accepted_relation_pair_count` 및 실패 테이블의 `validation_revision` 존재, V128에서는 부재도 확인해 거짓 최신 버전을 통과시키지 않는다. table/view 바꿔치기, 누락 컬럼/잘못된 타입/권한 오류는 unknown이다.
3. 업종 Job 집합은 `nara_source_payload_processing_jobs.payload_type='INDUSTRY_MASTER'` **전체**다. `industry_source_payload_job_links.processing_job_id`로 연결하고 raw는 `source_payload_id`로 존재/귀속만 검산한다. link에서 역방향으로 없는 Job/다른 payload type을 가리키는 모순도 검산한다. orphan/missing link/raw, NULL/알 수 없는 status/parser/origin 등 지원하지 않는 근거는 unknown이다. current pointer와 published pointer가 가리키는 연결의 존재/동일 raw 귀속도 고정 조회로 확인한다.
4. nonterminal은 `RECEIVED`, `PROCESSING`, `RETRY_WAIT`; terminal은 `PROCESSED`, `PARTIALLY_PROCESSED`, `FAILED`다. 이 외/NULL은 unknown. 알려진 parser는 `legacy-unversioned`, `industry-master-v2`, `industry-master-v3`다. V128에 v3가 있거나 origin/version의 기존 계약이 모순이면 unknown이다.
5. incompatible_nonterminal은 **nonterminal 업종 Job 중 parser가 legacy-unversioned 또는 industry-master-v2인 고유 Job 수**다. v3 nonterminal은 이 후보가 지원하므로 이 숫자에 포함하지 않는다. unknown parser를 제외하고 0으로 만드는 경로는 없다.
6. 이 count에는 run/current/published 선택 조건을 붙이지 않는다. 다른 run, run 없음, current pointer 밖 과거 Job, soft-deleted Job, 미래 next_retry_at, stale 여부, lease/token 유무, 최대 시도 소진 여부와 상관없이 포함한다. 숨겨진 Job의 실제 실행 가능성을 추측해 제외하지 않는다. SELECT의 기준은 상태·버전이며 terminal 이력을 pending으로 세지는 않는다.
7. 다른 payload type의 Job은 이번 v2→v3 업종 호환성 변화 대상이 아니어서 count에 넣지 않는다. old의 **모든** writer 프로세스 부재는 Infra의 별도 필수 검사다. 이 count가 전체 Backend 업무 완료나 회차 게시 완료를 뜻하지 않는다.

업무 조회는 ID와 고정 enum/상태/귀속의 집계만 읽는다. payload_json, error_message, 실패 상세, 원문, 회원/회사 데이터는 읽거나 출력하지 않는다. 기존 terminal/history는 조회 중에도 수정하지 않는다. SQL 결과가 NULL/복수 summary/overflow/일관성 오류이면 unknown이다. 통계 대략값·limit/page count를 안전 판정에 쓰지 않는다. 5초 안에 완전 집계가 안 되면 timeout으로 보류하며 이 slice에서 임의 index/migration을 추가하지 않는다.

`safe`는 해당 snapshot의 호환성 사실이다. old가 살아 있는 사전 조회는 이후 쓰기를 막지 않는다. Infra는 수집 gate+HTTP 유입 차단, old 전체 정상 종료, 자동 재시작 차단을 먼저 증명한 뒤 같은 candidate digest로 다시 조회한다. **이 마지막 safe가 있어야** 일반 candidate app을 시작한다. probe 자체는 gate/배포 lock/process inventory를 소유하지 않는다.

## 7. 실패, 재시도, 최초 설치와 rollback

| 상황 | 동작 |
| --- | --- |
| artifact/policy/label 불명확 | 운영 변경 전 거절 |
| 다운타임 전 probe unavailable/unsupported | 수집/old 상태 유지, 배포 거절 |
| 사전 probe busy | 소진 대상의 관찰값. Infra가 승인된 제한 시간 동안 old에 완료 기회 제공 |
| old 종료 후 busy/unknown | candidate/Flyway 미시작. gate/journal 유지, 구체적 복구 판단 필요 |
| candidate가 일반 시작된 뒤 실패 | migration이 시작됐을 수 있으므로 old 자동 rollback/DB history repair 금지 |
| 같은 probe 재실행 | 읽기만 수행. Infra가 이전 컨테이너 종료를 확인한 경우 새 snapshot 조회 가능 |
| 같은 epoch maintenance | 1→1과 V129에서 같은 잔존 legacy/v2 검사를 수행 |

최초 한 번: MAT-269 root 도구 설치, 기존 실제 prod 이미지의 epoch 0 채택/ledger, 기존 identity/CA/mount/권한과 소비자 MAT-268 준비 확인, 실제 운영 전환은 별도 확인한다. 이번 작업에서 설치하거나 원격 상태를 조회하지 않는다.

매번 자동: Backend verify/publish와 immutable metadata, Infra가 digest를 받아 실행하는 idle 최대 10분 → gate → old 정상 종료 → 마지막 probe → candidate 정상 확인 → 이 배포가 중단한 수집만 복구. 세부 durable journal/lock/timeout/소유권은 MAT-269가 소유한다.

총괄은 test가 이미 MAT-267 dev `2badb92`로 배포됐음을 전달했다. 이를 운영 실행 결과로 재검증했다는 주장은 하지 않는다. 이번 child는 prod maintenance 전환을 지원하며 test에 prod gate/SSM probe를 연결하거나 별도 전환 플랫폼을 추가하지 않는다. test는 기존 deploy 경로를 유지한다.

코드 PR의 rollback과 운영 rollback을 구분한다. probe/metadata 기능만 되돌려도 기존 일반 app은 유지되지만, 새 root 도구는 label 누락 이미지를 거절한다. 따라서 rollback PR도 활성화된 root 계약에 맞춰 검증해야 한다. epoch 1 DB/부분 게시 이력을 epoch 0 binary로 되돌리는 것은 이 slice에서 지원하지 않는다.

## 8. Merge-safe 단위와 후속 workflow

MAT-270은 한 Backend PR이다. policy와 probe가 동일 JAR에 들어가고 CI가 그 결합을 검증해야 하나의 결과가 완성되므로 metadata만 독립 PR로 나누지 않는다. DB migration, 신규 writer 동작과 schema 변경이 없어 일반 runtime은 유지된다. Infra PR과 독립적으로 unit/격리 DB/CI contract 테스트 및 review가 가능하다.

운영 순서: 두 PR의 계약 일치와 QC → 별도 승인된 root 도구 최초 설치/기존 epoch 채택 → 호환 소비자·writer inventory 확인 → 승인된 운영 전환. 구 root wrapper는 새 metadata를 소비하지 않으므로 설치 전 prod 자동 전환을 켜지 않는다. 기존 활성화 상태가 불명확하면 총괄이 별도 운영 확인 없이 merge/deploy 준비 완료로 판단하지 않는다.

implement/test/review는 별도 visible 대화에서 수행한다. 기존 일괄 승인을 각 workflow gate의 근거로 기록하고 동일 범위를 다시 묻지 않는다. 새 기능·권한·지원 schema 확장·운영 실행은 그 승인에 포함하지 않는다. 마지막 implementation self-audit의 미해결 FAIL은 test 인계 전에 해결한다.

## 9. 정확한 allowed_files

아래 17개는 최초 구현 전체의 허용 경로다. 현재 보완 작업의 수정 권한은 추가 승인 §14.2의 **기존 6개 파일**로 좁힌다. 최초 구현·TEST 기록의 과거 범위를 현재 보완의 편집 허가로 해석하지 않는다.

다음은 MAT-270의 구현/테스트 허용 목록이며 wildcard로 제품 범위를 넓히지 않는다. 아래 이외의 변경이 필요하면 총괄에 구체 경로/이유를 반환한다. 지금 design diff는 `implementation_plan.md` 하나다.

| 경로 | 변경 책임 |
| --- | --- |
| `implementation_plan.md` | issue 계획과 후속 검증 근거 |
| `.github/workflows/ci.yml` | policy/hash/JAR 검증·labels·PR smoke·prod timeout |
| `ops/runtime/deployment-policy.json` | schema 1, maintenance, epoch 1 소스 계약 |
| `ops/tests/test_ci_contract.py` | policy/artifact/labels/기존 보안·deploy 계약 회귀 |
| `ops/verify-cutover-runtime.py` | 빌드한 JAR의 내장 policy/진입 분기 smoke, CI에서 모든 이벤트 실행 |
| `mate-api/build.gradle.kts` | 고정 policy resource packaging. 추가 사용자 승인 §14에 한해 `test`+`migrationTest` 실제 실행 자료의 보고/검증 합산과 producer task 의존성을 보완한다. 80%·기존 exclusion·대상 class·dependency library 변경은 금지한다. |
| `mate-api/src/main/java/kr/co/mate/mate_api/MateApiApplication.kt` | Spring 이전의 고정 probe 분기 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommand.kt` | bounded stdin/strict JSON/수동 wiring/출력·exit·deadline |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/deployment/CutoverProbeUseCase.kt` | 요청 pair·결과·안전 실패 계약 (관련 작은 모델 함께 소유) |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/deployment/CutoverProbeSnapshotPort.kt` | 쓰기 없는 snapshot 조회 및 내부 집계 계약 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/deployment/CutoverProbeService.kt` | pair/schema/집계→safe·busy 판정 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentials.kt` | 고정 SSM/기존 identity/접속 입력 검산·bounded client |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbePersistenceAdapter.kt` | 고정 catalog/Job SELECT·read-only JDBC transaction |
| `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommandTest.kt` | argv/stdin/policy/output/일반 main 경로 격리 |
| `mate-api/src/test/java/kr/co/mate/mate_api/application/service/deployment/CutoverProbeServiceTest.kt` | 승인 pair와 unknown/집계 정책 |
| `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentialsTest.kt` | 합성 SDK 설정·정확한 세 이름·실패 비노출/권한 fallback 없음 |
| `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbeMigrationTest.kt` | 실제 V128/V129 snapshot에서 query/read-only/이력 불변 검증 |

총 17개 경로. migration/application YAML/Dockerfile/기존 handler·recovery·AsyncConfig·auth 정책·.agents/**·mate-docs 변경은 포함하지 않는다. 기존 JDBC/SSM SDK 의존성이 이미 있어 새 라이브러리는 필요하지 않다. 작은 모델은 계약 소유 파일에 함께 두고 범용 framework/helpers를 만들지 않는다.

## 10. Coding steps와 검증 행렬

### Step 1 — 이미지 결합

policy parsing/packaging, verify manifest·동등성, publish labels, PR smoke hook와 CI tests. 기존 artifact ID/retry attempt/source digest/runner 경계를 보존한다. focused: Python 계약 tests + gradle-safe bootJar, JAR policy entry byte 일치. 아직 probe가 없는 상태를 배포하지 않는다.

### Step 2 — 앱 시작 전 전용 조회

CLI/use case/credentials/snapshot adapter와 main 분기. 고정 입력만 받고 Spring을 시작하지 않으며 실제 DB read-only transaction에서 schema와 전체 업종 Job을 읽는다. focused: 입력/인증/판정 unit tests, V128/V129 실제 DB 검사. 함수/계약/transaction 이유 주석은 `.agents/rules/10_code_comments.md`를 적용한다. public 계약은 port에, query mechanism은 adapter에 둔다.

### Step 3 — 실패 경계와 최종 결합

실제 JAR 분기 smoke 및 timeout/추가 출력/부작용 검증을 완성하고 구현 self-audit를 수행한다. 승인된 계약·파일 범위·CI chain·보안·schema/Job 누락 위험을 PASS/FAIL/N/A로 대조한다. 합성 SDK와 실제 DB 결과, 운영 미검증을 구분한다. test workflow는 아래 행렬을 독립 재판정·확장한다.

| 위험/경계 | 필수 검증과 합격 근거 |
| --- | --- |
| policy 원천 변경 | strict JSON 오류/추가·중복 키/bool/실수/epoch 범위/mode/schema, source=JAR=context=manifest equality, 링크/추가파일/변조 hash 거절 |
| verify→publish | artifact ID, source/run/성공 verify attempt, 후속 job 재실행·미래 attempt, wrong policy/duplicate JAR entry 거절; labels의 실제 값 및 고정 digest 전달 확인 |
| PR/VM 권한 | PR publish/배포 없음, hosted QC만 read 권한; VM checkout/추가 sudo/URL/path 입력 없음; 일반 test 및 rolling 선택 계약 유지 |
| 진입점 | 실제 bootJar subprocess에 malformed/추가 인자/잘못된 stdin을 넣어 exit 20·safe code, Spring banner/HTTP/Flyway/worker 없음 확인. 정상 앱 분기는 fake starter로 한 번만 전달 확인 |
| 정상 probe 조합 | 합성 SSM client+실제 PostgreSQL snapshot을 조립한 production command/use case 경로에서 0→1/V128, 1→1/V129의 safe와 busy 검증. fixture 주입은 test 코드에서만; production CLI에 테스트 URL/path/secret 입력을 추가하지 않음 |
| 모든 미처리 작업 | RECEIVED/PROCESSING/RETRY_WAIT × legacy/v2, current 밖/run 없음/다른 run/soft-delete/future retry/exhausted/stale·fresh 포함. 각 행이 count 증가; terminal은 제외; v3 compatible pending 제외 |
| 모순 근거 | orphan/link wrong type/missing raw/unknown 또는 NULL status/parser/origin/current 귀속 오류 → unknown. DB constraint를 우회하는 손상 fixture는 격리 DB에서만 생성 |
| 지원 schema | 실제 `SharedPostgresTestServers.migration.resetMigrationDatabase(128/129)` 재사용. V127/unknown future/누락·실패 history/누락 column/view/wrong type/pair mismatch 거절. no Flyway invocation during probe 확인 |
| DB 읽기 전용 | production connection factory 그대로 연 connection에서 INSERT/UPDATE/DELETE/DDL이 PostgreSQL read-only 오류로 거절. SQL spy로 probe에 고정 SELECT/transaction control만 존재 확인 |
| 데이터 보존 | 실제 probe 전후 모든 합성 관련 Job/raw/link/failure/run 및 flyway history의 값·개수/checksum 동일. datasource 권한은 read-only role로만 가린 테스트가 아니라 기존 writer와 같은 쓰기 권한을 가진 합성 role에서도 검증 |
| timeout/경합 | 별도 fixture connection의 table lock→정해진 lock timeout·고정 오류, DB 연결 실패/쿼리 실패/SSM timeout/credential process 지연/EOF 없음·초과 입력 시 유한 실패. 완전 집계 못 하면 0으로 반환하지 않음 |
| snapshot 일관성 | READ ONLY/REPEATABLE READ를 서버에서 확인. 다른 transaction의 fixture 변경으로 한 검사 안의 catalog/집계 판단이 서로 다른 snapshot을 섞지 않는지 확인 |
| 비밀 비노출 | canary URL/password/token/raw/error를 합성 실패 원인에 넣고 stdout/stderr/예외결과/child 출력에 없는지 검증. 성공 JSON과 오류 코드 외 출력 거절 |
| 일반 동작 회귀 | probe flag 없는 앱 경로/CI full suite. source payload 처리·MAT-267 이력 tests는 기존 full QC에 포함 |

DB fixture는 저장소 공유 PostgreSQL/version snapshot harness를 사용한다. 실제 운영 DB/SSM에 접속하지 않고 새 직접 PostgreSQLContainer나 Flyway clean을 만들지 않는다. Mockito-only SQL tests/문자열 검색만으로 통합 성공을 보고하지 않는다. subprocess invalid-input smoke는 **실제 AWS→prod DB 성공 검증이 아니다**. 성공 조합의 SDK만 합성이고 DB는 실제 격리 PostgreSQL임을 결과에 명시한다.

저장소 root에서 실행할 명령:

```bash
# 해당 환경에 이미 준비된 PyYAML 실행기를 사용. 없으면 ops/requirements-ci.txt의 고정 hash 설치 절차 사용.
python3 -m unittest discover -s ops/tests -p 'test_*.py' -v
.agents/bin/gradle-safe test --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeServiceTest' --tests '*CutoverProbeRuntimeCredentialsTest'
.agents/bin/gradle-safe migrationTest --tests '*CutoverProbeMigrationTest'
.agents/bin/gradle-safe bootJar
python3 ops/verify-cutover-runtime.py
```

실제 PR CI/inspect full QC:

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
python3 ops/verify-cutover-runtime.py
```

CI는 기존 pinned actionlint/hash 검증을 유지한다. 모든 Backend Gradle은 gradle-safe만 사용하고 공통 lock이 점유되면 기다린다. design에서는 build/test/container/DB 명령을 실행하지 않았다. implementation 결과 없이 이 행렬을 PASS로 기록하지 않는다.

## 11. 총괄 인계

- MAT-269 §3/4와 label 이름, policy schema, stdin/stdout schema, single flag, digest-only wrapper, prod-only maintenance를 대조했다.
- Backend가 확정한 추가 의미: 지원 pair=0→1/V128 및 1→1/V129, from은 root ledger의 신뢰 입력, count는 current/run/deleted/retry 시점에 제한되지 않는 모든 legacy/v2 nonterminal 업종 Job, busy는 exit 0이지만 배포 허용은 아님.
- Infra는 마지막 probe를 old 전체 종료 뒤 실행하고 입력 pair=검증 ledger/candidate, 출력 pair=입력, status/count 관계, 단일 출력·정상 종료를 모두 검산해야 한다. stdin EOF 및 60초 probe 상한도 호출 계약에 반영한다.
- 최초 root 설치/epoch 채택/실제 운영 identity 접속/운영 전환은 여전히 별도 확인이다. Backend schema 지원 밖의 자동 복구·권한 확대는 없다.
- 장기 문서 영향 후보: 이미지 metadata와 prod maintenance/read-only guard의 소유권. 실제 업데이트 필요 여부와 문서 위치는 inspect에서 최종 판정한다. 이 design은 mate-docs/운영 문서를 수정하지 않는다.
- 총괄은 이 파일과 정확한 파일·검증 목록을 검토/Linear 정합화한 뒤 별도 implement 대화를 생성한다. 설계 대화가 구현·테스트·리뷰 역할로 전환하지 않는다.

## 12. 구현 실행 기록 — 2026-10-13 KST

- 이 implement 대화는 전달된 사용자 일괄 승인으로 `mat270-approved-plan` strategy와 각 step gate를 기록한다. 동일 범위 재승인은 요구하지 않는다.
- Linear에는 사용자 지시에 따라 기능·진행 요약만 기록하며, 정확한 17개 경로와 검증 상세는 이 로컬 계획에 보존한다. 외부 상세 동기화 완료로 주장하지 않는다.
- `image-policy`: 완료. 실제 workflow inline validator를 실행하는 Python CI 계약 검사 43개 통과. Java 21 + `gradle-safe bootJar` 통과. 원본 policy와 `META-INF/mate/deployment-policy.json` JAR entry 바이트 일치. Spring Boot의 실제 최상위 META-INF 배치를 확인해 CI fixture도 그 경로를 사용한다.
- sandbox의 Gradle cache 쓰기 및 Python dependency network 제한은 자동 검토 승인을 받은 동일 명령으로 해결했다. 공통 Gradle lock을 우회하지 않았다. PyYAML은 repository hash 고정 requirements로 `/private/tmp/mat270-ci-venv`에만 설치했다.
- `readonly-probe`: 구현 및 focused 검증 진행 중. 첫 main compile의 trailing lambda wiring과 테스트 compile의 JDBC nullable result 선언을 각각 진단 후 수정했다. 변경 파일에만 source filter를 건 `gradle-safe ktlintFormat` 통과. dependency·coverage·harness 정책은 변경하지 않았다.
- SDK 2.49.6의 로컬 source JAR `ProcessCredentialsProvider.executeCommand`에서 stdout copy 후 무제한 `process.waitFor()`를 확인했다. SDK 자체 timeout이라고 주장하지 않으며, 전용 CLI의 daemon deadline + Runtime.halt가 stdin/credential helper/SSM/JDBC를 포함한 60초 종료 경계를 담당한다. 실제 helper credential이나 운영 identity는 읽지 않았다.

### Focused validation 최종 결과

- Python CI 계약 검사: **43 PASS**. 실제 `.github/workflows/ci.yml`의 prepare/publish inline 명령을 합성 artifact에 실행한다. strict policy, source/JAR/context/manifest 결합, hash, 중복 entry, 성공 verify attempt, labels, 기존 PR/VM 경계를 검산했다. 최종 실행은 `PYTHONDONTWRITEBYTECODE=1 /private/tmp/mat270-ci-venv/bin/python -m unittest discover -s ops/tests -p 'test_*.py' -q`다.
- Unit: **12개 서로 다른 검사 PASS** (`CutoverProbeCommandTest` 6, `CutoverProbeServiceTest` 3, `CutoverProbeRuntimeCredentialsTest` 3). 최종 main 접두사 변경 후 Command 6개를 다시 실행해 통과했다. 일반 앱 설정값 안의 `mate-cutover` 문자열은 probe로 분기하지 않는다.
- 격리 실제 PostgreSQL: **11개 서로 다른 검사 PASS**. 최초 migrationTest 9개 전체 통과, 이후 다른 run 전역 집계와 실제 SELECT 실행/connection close 2개를 보강했다. SELECT 다음 줄바꿈을 잘못 거절한 테스트 assertion 하나를 수정하고 해당 단일 검사를 다시 실행해 통과했다. production SQL은 그 수정으로 변경하지 않았다.
- JDBC read-only 검사는 writer 권한 fixture에서 실제 INSERT/UPDATE/DELETE/DDL이 SQLSTATE 25006으로 거절됨을 확인했다. 고정 SELECT 3개, rollback/close, catalog/history/Job의 같은 REPEATABLE READ snapshot, table lock timeout을 실제 DB에서 확인했다.
- 성공/busy 조립 검증은 **합성 SSM SDK 응답 + 실제 격리 DB + production command/service/adapter/connection factory**다. 실제 AWS 또는 운영 접속 성공으로 해석하지 않는다. V128/V129 schema는 공유 `SharedPostgresTestServers.migration.resetMigrationDatabase`로 준비했으며 probe 호출 중 Flyway를 실행하지 않았다.
- `gradle-safe bootJar`, `gradle-safe ktlintCheck`: **PASS**. 마지막 일반 main 분기 수정이 포함된 JAR이다. Java 21과 machine-wide lock을 모든 Gradle 호출에 사용했다. repository dependency/coverage/harness 변경 없음.
- 실제 JAR smoke: **9개 실패 경계 + 60초 EOF deadline PASS**. 내장 policy 바이트 일치, 오탈자/추가 인자/손상 UTF-8/중복 JSON/과대 입력/미지원 pair, 내장 policy 로딩 후 고정 runtime profile 부재를 확인했다. stdout은 비고 stderr는 지정한 코드 한 줄뿐이다. `/run/identity`가 존재하면 smoke 자체가 거절하므로 운영 identity를 읽는 검사가 아니다.
- SDK 실제 helper 지연/운영 인증/실제 CA/SSM IAM/운영 DB 연결은 실행하지 않았다. SDK 2.49.6의 무제한 credential process wait는 source 검토, 이를 포함하는 전체 유한 종료 경계는 실제 JAR EOF smoke로 증명했다. 별도의 유효 helper 인증 성공을 주장하지 않는다.
- 최종 변경은 §9의 **정확한 17개 경로**와 일치하고 `git diff --check`, `workflow check`가 통과했다. untracked Python cache는 생성한 파일만 제거했다.

상세 로컬 실행 근거(외부 Linear에 전송하지 않음):

| 실행 근거 | 의미 |
| --- | --- |
| `/private/tmp/mat270-focused.log` | unit 11 + 최초 실제 DB 9, BUILD SUCCESSFUL |
| `/private/tmp/mat270-final-focused.log` | unit 12 통과, 추가 DB 2 중 SELECT 공백 assertion 1 실패(아래 재검증으로 해소) |
| `/private/tmp/mat270-sql-boundary.log` | 해당 단일 실제 DB 검사 재통과 + 전체 ktlintCheck, BUILD SUCCESSFUL |
| `/private/tmp/mat270-main-routing.log` | 최종 일반 앱 분기 Command 6 재통과 + bootJar + ktlintCheck, BUILD SUCCESSFUL |
| `/private/tmp/mat270-jar-smoke.log` | 최종 JAR의 9개 실패 경계와 EOF/deadline PASS |

전체 Gradle suite/coverage QC와 Actions의 pinned actionlint는 이 implement focused 실행 결과에 포함하지 않는다. 독립 test/review 및 inspect/PR CI 책임을 대체하지 않았다. 로컬 actionlint binary는 없어 실행하지 않았으며 기존 CI의 pinned 버전·hash 검증은 유지했다.

### Implementation self-audit — PASS

최종 production 타입 전체, path-scoped diff, Linear goal/done_when/non_goals와 이 승인 계약을 다시 읽고 대조했다. `mate-conventions-check`, `code-refactoring-refactor-clean`, `implementation-self-audit`와 `.agents/rules/10_code_comments.md` 네 policy ID를 적용했다.

| 필수 항목 | 판정 | 실제 근거 |
| --- | --- | --- |
| Approved contract | PASS | `ci.yml` strict source→JAR→context→manifest 검산과 검증 output labels; `CutoverProbeCommand` 고정 argv/stdin 및 safe error; service의 0→1/V128·1→1/V129; persistence의 global legacy/v2 count. 실제 CI 43/unit 12/DB 11/JAR smoke 근거 위에 기록. |
| Scope | PASS | §9 17개 경로만 변경. migration/YAML/기존 handler·recovery/AsyncConfig/dependency/coverage/harness/다른 repo 변경 없음. source epoch 1 maintenance, test 배포 유지, prod timeout 75만 변경. |
| Responsibilities | PASS | main은 사전 분기, CLI는 형식·출력·process 수명과 명시 조립, input port는 관찰 계약, service는 pair→schema, output port는 snapshot, credentials는 SSM/TLS 경계, persistence와 같은 파일의 연결 object는 SQL/transaction mechanism 소유. |
| Dependency direction | PASS | application service는 input/output port에만 의존하며 SDK/JDBC/JSON import 없음. CLI의 concrete adapter 참조는 Spring을 시작하지 않는 승인된 수동 조립 지점이다. 최신 generated record/Flyway 실행에 의존하지 않는다. |
| Data and invariants | PASS | COUNT DISTINCT job + 전체 업종 집합; current/run/deleted/retry/attempt 필터 없음. enum/origin/parser·양방향 link/raw/pointer·schema 집합 및 컬럼 검산. NULL/unknown/negative/overflow는 safe가 될 수 없다. |
| Failure and lifecycle | PASS | cause 없는 고정 오류; stdout/stderr 격리; 60초 전체 deadline; SSM 15/5초·1 attempt; DB 5초 statement/1초 lock/10초 socket·idle/5초 connect. READ ONLY/REPEATABLE READ, rollback/close. 실제 write 거절·lock·snapshot·connection close 및 JAR timeout PASS. |
| External/framework contract | PASS | 고정 SDK 2.49.6 source의 profile/provider/credential-process wait 확인. strict Jackson 입력 반례, 실제 Boot META-INF 위치/리소스 로딩, 실제 PostgreSQL catalog/type/read-only 실행 결과로 검산. |
| Function documentation | PASS | 아래 함수별 기록. port가 관찰 의미를 소유하고 adapter는 SQL/identity/transaction 기술적 이유만 소유한다. |
| Maintainability | PASS | probe 전용 좁은 파일 경계, shared helper/framework 추가 없음. 정책 validation의 CI 중복은 publish no-checkout·정확한 runtime context 파일 목록을 보존하기 위한 작은 독립 검산이다. 운영 data/HTTP/writer 로직을 건드리지 않았다. |
| Validation integrity | PASS | 실제 workflow inline 실행, 실제 migration snapshot DB, 실제 JAR 사용. fixture 전용 trigger 우회는 숨은/손상 이력을 구성하는 test 연결뿐이고 probe는 production READ ONLY 연결을 연다. formatter는 이번 승인 Kotlin 파일만 수정했다. |
| Residual risk | PASS | 실제 운영 접속·최초 root 설치·ledger 채택·외부 권한 적용·운영 데이터량에서의 5초 집계 완료·전체 suite/coverage는 미검증 범위로 명시한다. timeout/불명확은 자동 safe로 완화하지 않는다. safe는 snapshot의 사실이며 old 전체 writer 부재와 gate는 Infra 책임이다. |
| HTTP/MateException/Clock 적용 | N/A | HTTP/업무 writer/현재 시각 정책을 추가하지 않았다. 승인된 유한 CLI 오류 계약으로 cause 없는 전용 예외를 사용한다. deadline은 경과 시간의 process 상한이며 업무 Clock 정책이 아니다. |

### Production 함수별 주석 판정

| 파일/함수 | 판정·근거 |
| --- | --- |
| `MateApiApplication.main` | PASS — Spring 이전 분기 목적과 앱/probe 입력 KDoc. |
| `dispatchApplication` | PASS — 일반 시작 callback 1회 전달과 probe 종료 의미, 두 입력 설명. |
| `CutoverProbeCommand.isProbeInvocation` | PASS — 예약 probe 형태를 판별하고 정확한 문법은 실행에서 검산한다는 입력/Boolean 결과 설명. |
| `runProcess` | PASS — stdout/stderr 격리·반환 없음·60초 deadline·SDK helper 무한 대기·최종 응답 소유권의 이유와 흐름. |
| `execute` | PASS — args/stdin/policy/wiring 의미, exit/stdout/stderr 계약, 외부 초기화 전 검산 흐름. |
| `embeddedPolicy` | PASS — 내장 리소스 누락/중복 거절과 자원 해제 목적 설명. |
| `parseRequest` | PASS — bool/문자열/소수/지수 변환 금지 이유. stdin 키/epoch binding은 CLI 소유. |
| `parsePolicy` | PASS — mode 검산과 지원 세대 선택의 service 위임 경계. |
| `strictJson` | PASS — UTF-8/중복·추가·누락/후행 JSON과 stdin에만 적용하는 boundedLine 의미. |
| `integer` | PASS — 손실 없는 정수 범위와 변환으로 축소하지 않는 이유. |
| `CutoverProbeCommand.fail` | N/A — private 단일 오류 throw로 추가 의미/부작용 없음. 별도 반복 KDoc 생략. |
| `CutoverProbeUseCase.probe` | PASS — 신뢰 입력 pair, snapshot safe/busy, 다른 writer 부재를 보증하지 않음, 실패 의미의 소유 port. |
| `CutoverProbeService.probe` | PASS — 소유 interface 계약의 의미 변경 없는 override, 중복 KDoc 생략. 같은 세대도 검사하고 schema 자동 채택하지 않는 흐름 주석. |
| `CutoverProbeSnapshotPort.countIncompatibleNonterminal` | PASS — global nonterminal/parser 기준, 정확한 schema, 완전 집계/실패 의미 소유. |
| `CutoverProbeRuntimeCredentials.load` | PASS — 고정 SSM 세 값, 비밀 메모리 수명, 실패와 timeout/AppName 정규화 이유. |
| `runtimeParameters` | PASS — 고정 profile의 credential_process만 허용하고 SDK client/provider 수명을 요청에 묶는 이유. |
| `unavailable` | N/A — private 단일 고정 오류 throw, 원문을 처리하거나 새 의미를 만들지 않음. |
| `CutoverProbePersistenceAdapter.countIncompatibleNonterminal` | PASS — output port의 의미 변경 없는 override, 중복 KDoc 생략. identity를 transaction 밖에서 읽고 snapshot 검산/rollback 흐름을 설명. |
| `validateCatalog` | PASS — table/type/nullability와 RLS/view 때문에 숨은 결과를 safe로 오판하지 않는 기술적 이유. |
| `validateMigrations` | PASS — 실제 JAR의 migration 집합과 history 비교 범위, Flyway/repair/checksum 재작성 없음 명시. |
| `countJobs` | PASS — SQL 선택 범위와 retry/deleted/current/run을 제외 근거로 삼지 않는 이유. 관찰 계약은 port에 둠. |
| `requiredColumns` | PASS — 쿼리에 필요한 타입/nullability와 V128/V129 구별 컬럼의 기술적 검산 이유. |
| `CutoverProbePersistenceAdapter.fail` | N/A — private 단일 오류 throw, 반복 설명 생략. |
| `CutoverProbeConnections.open` | PASS — writer role에서도 읽기 전용인 transaction, 접속 값/반환 연결의 rollback·close 소유권/실패 KDoc. |
| `verify-cutover-runtime.py`의 `strict_object`, `validate_policy`, `checked_jar`, `assert_failure`, `smoke`, `main` | PASS — 각 docstring에 중복 JSON, 정책 타입/범위, JAR 결합, 허용 출력, 없는 runtime identity/실제 process, CI 차단 책임을 설명. |
| `ci.yml` 두 inline block의 `strict_object`, `read_policy`, `jar_policy` | PASS — 작은 CI 검산 함수로 의미가 한 가지이며 인접 prepare/validate 주석과 이 계획 §3에 검산 소유권을 명시. Kotlin 공개 함수 KDoc 규칙은 해당 없음. |
| Gradle `processResources` callback | PASS — 원본 policy 바이트를 JAR에 넣어 metadata와 대조하는 이유 주석. named production 함수 추가 없음. |

**미해결 FAIL/blocker: 없음.** Self-audit는 독립 test/review의 결론을 대신하지 않는다. 장기 문서 영향 후보는 이미지 metadata와 maintenance probe 소유권이며, 실제 Wiki Update 필요 여부는 inspect가 최종 결정한다. Commit/push/PR, 운영 접속·설치·배포와 외부 상세 기록은 수행하지 않았다.

## 13. 독립 test workflow — 2026-10-13 KST

MAT-270 실제 Linear 기능 계약, 승인 계획, production diff와 기존 테스트를 직접 읽었다. 구현 self-audit는 참고 근거이며 아래 판정을 대신하지 않는다. 사용자 일괄 승인과 이 테스트 대화의 지시에 따라 `mat270-independent-contract` matrix gate를 기록했다. 편집은 §9의 테스트/계획 경로에 한정한다. 운영·외부 변경과 product 수정은 수행하지 않는다.

| Matrix | 위험 | 독립 시나리오와 근거 | Focused command |
| --- | --- | --- | --- |
| T1 / P0 | 이미지와 배포 정책 불일치 | 실제 CI inline prepare/publish 실행; strict 타입/키/encoding, policy 양 끝 epoch·rolling, manifest/JAR 변조·중복·누락·symlink, 검증 outputs와 labels, PR/VM/digest 경계 | `/private/tmp/mat270-ci-venv/bin/python -m unittest discover -s ops/tests -p 'test_*.py' -v` |
| T2 / P0 | 앱 시작·입력 확대·잘못된 safe | CLI strict 입력, 정확히 256/257 bytes, EOF, pair·policy 불일치, count 0/Long.MAX_VALUE, 응답 pair/음수 거절, 고정 오류와 외부 초기화 횟수; 일반 starter 1회 | `.agents/bin/gradle-safe test --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeServiceTest' --tests '*CutoverProbeRuntimeCredentialsTest'` |
| T3 / P0 | 구버전 미완료 Job 누락 | 실제 V128/V129 migration snapshot, 두 pair의 safe/busy, legacy/v2 모든 nonterminal, run/current/deleted/retry/attempt/stale 필터 없음, terminal/v3/다른 payload 구분 | `.agents/bin/gradle-safe migrationTest --tests '*CutoverProbeMigrationTest'` |
| T4 / P0 | 모순/지원하지 않는 DB를 safe로 오인 | history 누락/중복/실패/future/baseline, schema 차이, NULL/unknown parser/status/origin, 양방향 orphan/pointer/run 모순, v3 on V128; 완전 집계 불가·조회 오류 | T3와 동일 |
| T5 / P0 | DB 변경·혼합 snapshot·무한 대기 | production factory READ ONLY/REPEATABLE READ와 writer role DML/DDL 거절, snapshot 동시 변경, 실제 table lock timeout, 모든 종료 경로 rollback/close, 합성 history 전후 불변 | T3와 동일 |
| T6 / P1 | 설정 확대·비밀 출력 | 합성 SSM 정확한 3키/한 호출, TLS·CA·username/DB 경계, timeout 정규화, SDK 예외 canary; 실제 JAR 고정 profile 부재와 단일 오류/EOF 60초 종료 | T2 + `python3 ops/verify-cutover-runtime.py` |
| T7 / P1 | 기존 앱·CI 회귀 | 전체 build/test/migration/ktlint/coverage, source-JAR equality, workflow syntax | `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`; pinned actionlint 가능 여부 별도 기록 |

HTTP·권한 API·새 writer·migration 수정은 N/A다. 실제 SSM/운영 identity/DB/VM/배포는 검증 범위 밖이다. `safe`는 업종 호환성 snapshot이며 다른 업무 전체 완료·old 전체 writer 부재의 증거로 해석하지 않는다. 실행 결과와 skip/환경 한계는 아래에 실제 완료 후 기록한다.

### 테스트 변경과 QA 검산

- 테스트 대화 편집: 이 계획, `ops/tests/test_ci_contract.py`, `CutoverProbeCommandTest.kt`, `CutoverProbeMigrationTest.kt` 네 파일뿐이다. 전체 child diff는 §9의 17개 경로와 일치한다.
- CLI: 정확히 255/256/257 bytes(마지막 개행 포함), 입력 오류 때 policy read/wiring 0회, same epoch의 0/Long.MAX_VALUE 직렬화, 응답 pair 불일치·음수 count의 성공 출력 거절을 추가했다.
- CI: rolling 및 epoch 0/65535, 모든 hash/사본이 같아도 잘못된 policy 거절, publish JAR의 중복/누락 policy entry 거절과 GITHUB_OUTPUT 미작성 검사를 추가했다. 기존 manifest duplicate 검사가 boolean 오류와 섞여 regression을 숨길 수 있어 두 개의 독립 fixture로 분리했다.
- 실제 DB: V128의 legacy/v2 × 세 nonterminal 상태와 stale PROCESSING, unknown origin·양방향 orphan·타 raw pointer·없는 run·자기 자신/타 raw 선행 Job, V128로 위장한 v3, NULL/중복/non-SQL migration 이력, SQLException별 고정 오류와 rollback/close, 값이 실제 존재하는 terminal/failure/run/history 보존을 추가했다.
- `qa-test-reviewer` 검산: production command/use case/query는 실제 코드를 실행한다. SSM 요청/오류와 JDBC 오류 발생 지점만 합성했고 성공 DB·readonly·lock·snapshot은 실제 PostgreSQL이다. 기존 writer 권한 연결로 DML/DDL 거절을 확인하며 테스트용 read-only role로 결과를 가리지 않는다. 손상 fixture의 제약 우회는 격리 DB에만 적용한다. 운영 값·원문 fixture 복제는 없다.
- 최초 추가 DB 실행 29건 중 2건은 `chk_industry_run_membership`에 걸려 probe 전 fixture 구성에서 실패했다. `diagnose`/`error-recovery`로 테스트 결함으로 분류해 해당 격리 fixture의 CHECK 제거 범위를 raw까지 수정했다. 제품은 변경하지 않았고 수정된 손상 시나리오 8건은 focused 재검증에서 모두 통과했다.
- 최초 unit 실행은 Gradle cache sandbox 거절로 테스트를 시작하지 못했다. 같은 gradle-safe 명령의 표준 권한 검토 후 실행했다. lock 우회나 타 작업 process/container 정리는 없었다.

### 독립 실행 근거

| 명령/대상 | 실제 결과 | 로컬 evidence |
| --- | --- | --- |
| Python CI 계약 전체(최종) | PASS — 48 tests, 0 failures | `/private/tmp/mat270-test-ci-final.log` |
| 신규 CLI/service/credentials unit 3 classes | PASS — 25 tests, 0 skipped/failures/errors | `/private/tmp/mat270-test-unit.log`, `/private/tmp/mat270-test-evidence/test-initial-TEST-*.xml` |
| 신규 실제 DB 최초 29 scenarios | 27 PASS, 2 fixture 오류(위에서 수정) | `/private/tmp/mat270-test-db.log` |
| 수정한 손상 이력 8 scenarios | PASS — 8 tests, 0 skipped/failures/errors | `/private/tmp/mat270-test-db-recheck.log`, `/private/tmp/mat270-test-evidence/migrationTest-recheck-TEST-*.xml` |
| 수정 테스트 두 파일의 scoped ktlintFormat | PASS — product와 Gradle script는 source에서 제외 | `/private/tmp/mat270-test-format.log`, `/private/tmp/mat270-test-format.gradle` |
| CI와 동일 actionlint 1.7.12, 두 workflow | PASS — exit 0, 진단 없음 | `/private/tmp/mat270-test-actionlint.log` |
| clean build로 생성한 실제 JAR smoke | PASS — source/JAR policy, pre-Spring 실패 9건, EOF 미전달 60초 종료, 단일 stderr/빈 stdout | `/private/tmp/mat270-test-jar.log` |

actionlint는 공식 release의 darwin_arm64 archive와 공식 checksums를 임시 경로에 받아 SHA256 `aba9ced2dee8d27fecca3dc7feb1a7f9a52caefa1eb46f3271ea66b6e0e6953f`를 확인했다. CI의 Linux archive/hash나 저장소 dependency는 변경하지 않았다. 전체 QC의 최종 판정은 이어 기록한다.

### 전체 QC 중 발견한 기존 시간 경계 실패의 조사

- `AirflowTokenClientTest`의 `whole response is cancelled within three seconds even when caller permits longer`가 line 92에서 **4.340703792초**, 허용 `[2.5초, 4초]`로 실패했다. 실행 중 Gradle failure record에서 정확한 assertion을 읽었으며 최종 XML로 다시 대조한다.
- `assertFailure`의 `ExecutionException`/`TRANSIENT` 분류·cause/suppressed·비밀 비노출 assertion은 완료됐고, 그 뒤 elapsed assertion이 실패했다. 측정은 `issue()` 호출 전부터 위 assertion들이 끝난 뒤까지다. 따라서 이 수치만으로 실제 timer callback이 4.3407초에 발화했다고 결론 내릴 수 없다. `get(4초)`의 `TimeoutException` 실패도 아니다.
- 실제 코드는 caller의 15초를 `limitedTo(3초)`로 제한하고 동일 단조 시간 원천의 남은 시간으로 daemon scheduled executor와 HTTP request timeout을 설정한다. 가설 1은 worker/GC/OS 스케줄링 또는 동기 준비·반환 후 assertion의 추가 지연, 대안 가설은 timeout/cancellation 경로의 반복 가능한 지연이다. 원인 확정 전 단독 재현이 필요하다.
- `AirflowTokenClient.kt`와 `AirflowTokenClientTest.kt`는 base 대비 diff가 없다. MAT-270 main/CLI는 일반 앱을 그대로 시작하거나 전용 subprocess로 종료하고 Airflow client 경로를 변경하지 않는다. 직접 코드 회귀의 증거는 현재 없다.
- root 정정에 따르면 다른 저장소의 fixture는 DAG 추출 준비 단계에서 실패했고 임시 PostgreSQL/extraction 컨테이너만 생성 후 정리했다. **실제 Airflow 서비스/LocalExecutor 동시 실행은 없었다.** 이 준비 작업이 해당 assertion을 지연시켰다는 인과 근거도 없으므로 환경 원인으로 확정하지 않는다. root가 fixture 정리 완료·추가 heavy fixture 대기를 확인했으므로 원본 QC 종료 후 단독 재현한다.
- 정상 진행 근거는 실행 중 결과 class 기록 수 증가, output-events 파일의 지속 갱신, 현재 작업의 test worker CPU 활동이다. 전체 소스 824개 중 migration 파일은 61개이며, 단순 파일 수를 실행률이나 ETA로 사용하지 않는다.
- 현재 task graph상 일반 `test`가 끝나면 `jacocoTestReport` finalizer가 남는다. 실패로 전체 build가 중단되면 미실행 `migrationTest`, `ktlintCheck`, `verifyTestInfrastructureConventions`, `jacocoTestCoverageVerification`을 별도 실행한다. 원래 full test.exec와 결과를 보존하고 기존 80%/제외/집계 설정을 그대로 평가한 뒤, Airflow 단독 실행으로 보고서가 덮어써지는 결과와 구분한다.

### 최종 독립 테스트 판정 — FAIL (검증 gate 미충족)

제품 계약을 위반하는 잘못된 `safe` 판정이나 DB 쓰기는 이번 테스트에서 재현되지 않았다. T1–T5의 로컬 계약 검증은 통과했다. 그러나 **원본 전체 QC 실패와 신규 5개 클래스의 기존 80% 커버리지 gate 실패가 남으므로 PR-ready/PASS로 인계하지 않는다.** 기능 결함, 측정 자료 누락, 실제 미검증 SDK 경로를 아래처럼 구분해 총괄과 구현/리뷰 대화로 반환한다.

| 실행 | 최종 실제 결과 | 근거 |
| --- | --- | --- |
| `gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g` | FAIL — 1h 8m 7s. 일반 test 777 suites / 5,579 tests / 1 failure / 0 errors / 4 skipped. MAT-270 unit 25건은 모두 PASS. | `/private/tmp/mat270-test-full-qc.log`, `/private/tmp/mat270-test-evidence/full-qc/test-summary.json` |
| 미실행 QC 보완: `gradle-safe migrationTest ktlintCheck verifyTestInfrastructureConventions jacocoTestReport jacocoTestCoverageVerification -x test --continue -Pkotlin.daemon.jvmargs=-Xmx4g` | migration **61 suites / 262 tests 전부 PASS**, MAT-270 DB **29/29 PASS**, 전체 ktlintCheck·test infrastructure·기존 coverage artifact 정책 검사는 PASS. coverage verification은 아래 5개 클래스 FAIL. | `/private/tmp/mat270-test-remaining-qc.log`, `/private/tmp/mat270-test-evidence/full-qc/migration-summary.json` |
| Airflow 단독 재현: `gradle-safe test --tests '*AirflowTokenClientTest' -Pkotlin.daemon.jvmargs=-Xmx4g` | PASS — 6 tests, 0 skipped/failures/errors, BUILD SUCCESSFUL in 39s. 원본 전체 QC 실패를 지우지 않음. | `/private/tmp/mat270-test-airflow-recheck.log`, `/private/tmp/mat270-test-evidence/airflow-recheck/TEST-kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest.xml` |
| 최종 diff/workflow | PASS — `git diff --check`, `workflow check`, 정확한 17개 allowed paths. 이 대화의 편집은 테스트 3개와 이 계획뿐. | repository state |

위 명령은 모두 Java 21 `JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home` 및 repository root의 공통 gradle-safe로 실행했다. `-x test`는 이미 완료된 전체 일반 suite의 재실행을 생략한 진단 명령이며, coverage 대상/기준/제외 설정을 변경하지 않았다. 별도 보완 명령의 `jacocoTestReport`는 `-x test`로 끊긴 task dependency graph에서 compileJava/compileKotlin/processResources/jooqCodegen의 implicit dependency 검증에 걸려 XML/HTML 생성이 실패했다. **이는 진단 명령의 보고서 생성 한계이며, 별도로 실제 계산되어 출력된 5개 클래스의 coverage verification 실패와 구분한다.** 뒤의 정상 단독 `test` 실행에서는 report도 정상 생성됐으나 그 보고서는 Airflow 6건만의 자료다.

원본 `test.exec`, `migrationTest.exec`, 전체 suite별 counts/실패 요약, MAT-270/실패 XML은 `/private/tmp/mat270-test-evidence/full-qc/`에 보존했고 `evidence-sha256.json`에 checksum을 기록했다. 현재 `mate-api/build/test-results/test`와 기본 JaCoCo report는 마지막 Airflow 단독 실행으로 갱신됐으므로 전체 QC의 증거로 쓰지 않는다.

기존 4 skipped: MinIO 관련 3건은 `@Disabled("MAT-236: MinIO 이미지 확보 문제 해결 후 통합 테스트 재활성화")`, Nara range bound HTTP 1건은 `MATE_BOUND_HTTP_CONTRACT_ENABLED=true` opt-in 조건이다. 설정을 켜거나 외부 참조 repo/서비스를 실행하지 않았다. performance task는 이번 필수 matrix에 포함하지 않아 별도 실행하지 않았다.

### 5개 클래스의 coverage 원인과 실제 미검증 경로

기존 gate는 `test.exec`만 사용한다. 별도 **읽기 전용 분석**으로 같은 JaCoCo core 0.8.14에 보존한 두 exec와 현재 동일 class 파일을 넣어 class ID 불일치가 없음을 확인했다. 이 분석은 Gradle 설정이나 기존 gate를 바꾸지 않았으며 합산값을 PASS 판정으로 사용하지 않는다. 코드/출력: `/private/tmp/Mat270CoverageAudit.java`, `/private/tmp/mat270-test-coverage-analysis.tsv`.

| 클래스 | 기존 gate의 실제 LINE | migration 포함 시 분석값 | 구분 |
| --- | --- | --- | --- |
| `CutoverProbeConnections` | 0/36 = **0%** | 32/36 = **88.89%** | 실제 DB에서 읽기 전용/격리/timeout/factory 쓰기 거절을 실행했으나 gate에 migration 자료 미합산. 남은 줄은 서버 read-only 확인 실패와 open 후 예외 close 경로 등이다. |
| `CutoverProbePersistenceAdapter` | 0/91 = **0%** | 81/91 = **89.01%** | 실제 29 DB scenarios에서 schema/history/count/lock/query failure/rollback/close 검증. 미계측 줄에는 일반 Exception 처리, resource/metadata 이상, 숫자 변환 오류 등이 포함된다. |
| `CutoverProbePersistenceAdapter.Companion` | 0/35 = **0%** | 33/35 = **94.29%** | 고정 SQL/필수 컬럼 정의를 migration suite에서 실제 사용했다. |
| `CutoverProbeCommand` | 55/81 = **67.90%** | **67.90%** 그대로 | `runProcess`와 내장 resource 로딩은 일반 JaCoCo JVM 밖의 실제 JAR smoke(9 실패 + EOF 60초)로 실행했다. 일반 test coverage에는 반영되지 않는다. deadline 경쟁/프로세스 종료 전체 조합과 성공 runtime wiring까지 모두 검증했다는 주장은 하지 않는다. line 90이 미계측으로 나오지만 pair mismatch/음수 response 테스트 자체는 모두 PASS했으므로 이를 미실행 시나리오로 오인하지 않는다. |
| `CutoverProbeRuntimeCredentials.Companion` | 1/35 = **2.86%** | **2.86%** 그대로 | 합성 GetParameters callback은 실제 `runtimeParameters`의 profile/credential_process/SSM client 생성 경로를 실행하지 않는다. JAR smoke는 고정 identity 부재 실패까지만 증명한다. 정상 profile의 실제 SDK client 구성·helper 지연/응답 경계는 **실제 검증 부족**이며 단순 집계 문제와 구분한다. |

Ant 출력은 각각 0.00/0.00/0.00/0.67/0.02로 절삭 표시한다. service 7/7과 일반 credentials loader 31/32의 높은 수치로 위 5개 실패를 가리지 않는다.

**구현 대화로 반환할 최소 보완 후보(여기서 수정하지 않음):**

1. 실제 실행한 migration coverage를 기존 80% 기준으로 평가할 수 있는 연결을 총괄/설계/구현에서 결정한다. `mate-api/build.gradle.kts`의 현재 승인 책임은 resource packaging뿐이므로 집계/의존성 변경을 이 test 대화에서 임의 수행하지 않았다. 제외 추가·기준 완화는 후보가 아니다.
2. `CutoverProbeCommand.kt:38`의 process 수명 경계와 `CutoverProbeRuntimeCredentials.kt:68`의 고정 SDK 생성 경계를 운영 credentials/SSM 없이도 실제 코드로 검증할 수 있는 최소 내부 테스트 경계를 검토한다. 외부 CLI의 URL/path/profile 입력 확대나 실제 `/run/identity` 설치는 허용하지 않는다. production 구조 변경은 구현 대화가 소유한다.
3. 이후 변경 범위에 맞는 focused 검증 후 기존 full QC를 다시 수행한다. 현재 원본 실패/coverage FAIL을 focused PASS로 대체하지 않는다.

### Airflow 단독 재현 결론과 인계

Infra fixture 종료 및 추가 heavy fixture 대기 확인 뒤, Backend의 앞선 검증이 정상 종료하고 공통 잠금이 반환된 다음 실행했다. 동일 코드/설정의 6개 테스트는 전부 통과했다. 원본 클래스 시간 **30.883s → 단독 6.515s**, 실패했던 테스트의 fixture 포함 시간 **13.943s → 단독 4.252s**다. 단독의 elapsed assertion은 2.5–4초 범위를 통과했지만 별도 수치를 출력하지 않는 테스트이므로 정확한 callback/측정값을 새로 추정하지 않는다.

**분류: 전체 실행에서만 관찰된 시간 민감 실패, 단독 미재현.** 이번 diff가 해당 client/test를 바꾸지 않고 분류·비밀 비노출은 원본에서도 통과했으며 단독 실행 시간이 크게 감소한 점은 실행 지연 가설을 지지한다. 하지만 timer callback, GC, OS/worker 스케줄링, 동기 준비/반환 후 assertion 중 어느 것이 0.340703792초 초과분을 만들었는지는 현재 증거로 확정하지 못한다. 실제 Airflow 서비스 동시 실행이나 단순 flaky로 확정하지 않는다.

필요한 최소 기존 테스트 보완 후보는 `AirflowTokenClientTest.kt:89–92`에서 future 관찰 직후의 경과 시간과 나머지 오류/비밀 assertions를 분리해 무엇이 지연됐는지 관측하는 것이다. 그 경로는 MAT-270 17개 허용 목록 밖이며 여기서 수정하거나 시간 기준을 늘리지 않았다. 총괄이 범위와 필요성을 결정한다.

최종 자원 상태: 모든 gradle-safe/JAR smoke/단독 재현 process 종료. `docker ps --filter label=org.testcontainers` 결과 **0개**. 기존 Gradle/Kotlin daemon은 유지하고 어떠한 타 process/container도 종료하지 않았다. **Infra heavy fixture 자원 대기 해제 가능**을 현재 대화에 알렸다. 남은 작업은 제품 동결 상태의 정식 독립 리뷰, 위 검증 부족에 대한 설계/구현 보완 결정, 그 변경에 대한 재검증이다. Commit/push/PR/운영 접속/SSM 설정/VM/DB 배포/외부 상세 기록은 수행하지 않았다.

**TEST 소유권 인계:** 이 테스트 대화의 실행·편집을 종료한다. 공식 launcher에는 test 완료 명령이 없으므로 shared state/approval 파일을 직접 변경하거나 삭제하지 않았다. 다음 승인된 workflow의 소유자가 공식 launcher로 전환할 수 있다. 총괄은 coverage 합산과 기존 CLI/credentials 내부 검증 경계에 대한 범위 확대를 사용자에게 확인 중이라고 전달했으며, 승인 전 제품/Gradle 변경은 수행하지 않았다.

이 테스트 대화가 수정한 정확한 파일은 `implementation_plan.md`, `ops/tests/test_ci_contract.py`, `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommandTest.kt`, `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/deployment/CutoverProbeMigrationTest.kt`이다.


## 14. 추가 승인 — 실제 DB 실행 자료 합산과 probe 내부 검증 경계

### 14.1 승인 근거와 기존 실패 보존

2026-10-13 KST 총괄이 전달한 사용자 명시 승인:

> 별도로 실행한 DB 테스트 결과를 커버리지에 포함하고, 배포 확인 코드의 종료·AWS 연결 설정을 테스트하기 쉽게 내부 구조만 나눈다. 80% 기준과 외부 동작·권한 유지, 운영 미적용.
>
> 보완·테스트·리뷰 진행.

이 승인은 §9의 기존 `build.gradle.kts` packaging-only 제한에 대해 **실제 실행 자료 합산과 필요한 task 의존성 보완만** 예외로 허용한다. 기존 클래스별 LINE 80% 기준, report/verification의 기존 제외 목록과 측정 대상은 유지한다. 새로운 exclusion, 행·분기 재배치로 수치만 높이기, DB 검증을 mock으로 대체하기, gate 실패를 무시하기는 승인되지 않았다. 기존 고정 CLI/stdin/stdout·epoch/schema·read-only SQL·60초 deadline·권한·endpoint·profile·운영 절차도 바꾸지 않는다.

설계 재개 때 실제 현재 코드/Gradle 설정, §13, 보존된 `/private/tmp/mat270-test-evidence/full-qc/`와 `/private/tmp/mat270-test-coverage-analysis.tsv`를 read-only로 대조했다.

| 이전 검증 | 직접 대조한 사실과 현재 의미 |
| --- | --- |
| 전체 일반 suite | 5,579 tests / 1 failure / 0 errors / 4 skipped. 원본 전체 QC는 FAIL이며 보존한다. |
| 전체 migration suite | 262 tests 전부 PASS, 그중 MAT-270 실제 DB 29/29 PASS. |
| 기존 gate의 DB 3클래스 | `CutoverProbeConnections` 0/36, persistence adapter 0/91, companion 0/35. `test.exec`만 집계한 결과다. |
| 두 exec 합산의 분석값 | 각각 32/36, 81/91, 33/35. 이미 실행된 실제 DB 검증의 누락을 확인하는 근거이며, 승인 전 Gradle gate가 통과했다는 결과는 아니다. |
| CLI / SDK companion | CLI 55/81, SDK companion 1/35. 두 exec 합산으로도 그대로여서 실제 내부 경로 검증을 추가해야 한다. |
| Airflow 재현 | 단독 6건 PASS. 최초 전체 3초 계약의 시간 assertion 실패 원인을 확정하거나 원본 FAIL을 지우지 않는다. |

`test` 실행은 exec를 덮어쓰므로 현재 기본 report/exec를 원본 전체 QC와 혼동하지 않는다. §12의 구현 self-audit PASS는 당시 focused 계약에 대한 기록이고, §13의 독립 TEST FAIL이 현재 미충족 gate다. 두 절은 이번 보완 설계에서 수정하지 않았다.

총괄에 따르면 Airflow 전체 3초 계약 변경은 별도 MAT-271에서 해결했지만 **현재 MAT-270 branch에는 미통합**이다. 이번 승인으로 그 코드·테스트를 가져오거나 기존 시간 assertion을 완화/제외하지 않는다. 보완 뒤 full QC에서 같은 실패가 재발하면 정확히 보고하고 총괄의 별도 통합 판단으로 돌린다. 재시도 PASS만으로 실패 이력을 없애지 않는다.

실제 Linear MAT-270도 재조회했다. goal/non_goals는 유지된다. 외부 이슈에는 상세 파일 경로·검증 계획을 쓰지 않고 로컬에 보존한다는 사용자 지시가 기록되어 있으므로 이번 상세 수정은 이 계획에만 남기며 Linear를 변경하지 않는다.

### 14.2 이번 보완의 exact allowed_paths — 기존 6개

| 경로 | 이번 승인으로 허용한 책임 |
| --- | --- |
| `implementation_plan.md` | 추가 승인/단계/실제 검증 결과/인계 기록. 기존 §12–13 실패 근거 보존 |
| `mate-api/build.gradle.kts` | test·migrationTest의 실제 JaCoCo 자료 합산, report/verification 및 class/test producer 의존성, 합산 report의 실행 연결 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommand.kt` | process 출력·deadline·종료 소유권을 같은 파일의 작은 내부 함수로 분리하고 테스트 의존성 주입 경계 마련 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentials.kt` | 고정 profile 검산·실제 SDK 조립을 같은 파일의 작은 내부 함수로 분리 |
| `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommandTest.kt` | 실제 production의 출력/완료/deadline 경합 및 내장 policy 검증 경로 보강 |
| `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentialsTest.kt` | 합성 profile/process/전송 계층으로 실제 provider·SSM client 설정 및 요청/자원 수명 검증 |

이번 보완은 새 파일·라이브러리·테스트 task/platform을 만들지 않는다. 기존 DB migration test와 SQL/connection adapter, main, CI YAML, Python smoke/CI tests는 실행·참조만 하고 수정하지 않는다. MAT-271, 다른 worktree, `.agents/**`, 장기 문서, 운영 설정·권한·DB·테이블·이력·root 도구·commit/push/PR은 범위 밖이다. 목록 밖 편집이 필요하면 구체 이유를 총괄에 반환한다.

### 14.3 Step A — 실행한 검증을 동일 gate에 연결

1. 합산 입력의 원천은 **현재 build의 `test`와 `migrationTest` 두 TaskProvider가 생산한 JaCoCo destinationFile**뿐이다. report와 verification에 동일한 입력 collection을 설정한다. `*.exec` glob, 임시 보존 디렉터리, 다른 worktree, performance, 임의 subprocess/과거 실행 자료를 섞지 않는다.
2. `jacocoTestReport`는 두 test producer 및 main `classes`를 명시적으로 필요로 한다. `jacocoTestCoverageVerification`도 두 producer의 완료 및 기존 `verifyMat77CoverageArtifactPolicy`를 필요로 하며 report와 같은 class/source/exec 세대를 사용한다. 구현은 report dependency를 통해 이 경로를 공유할 수 있다. 단순 `mustRunAfter`만으로 빠진 생산 작업을 대체하지 않는다.
3. `migrationTest`가 일반 test 뒤에 실행되는 순서와 현재 migration의 `maxParallelForks=1`/snapshot 규칙을 유지한다. 이 보완으로 두 테스트의 DB 실행 병렬도를 늘리지 않는다. Backend 전체 명령은 gradle-safe로 직렬 실행한다.
4. 현재 `test.finalizedBy(jacocoTestReport)`를 그대로 두고 report에 migration dependency를 붙이면 focused 일반 test까지 전체 migration을 실행하게 된다. 따라서 그 자동 finalizer 연결을 제거하고 합산 report를 `check`의 명시 의존성으로 연결한다. `build`/full QC/명시 report·verification은 둘 다 검증하고, focused `test`/`migrationTest`는 각 선택 범위만 실행한다. `test` 직후 자동 report가 없어지는 것은 이번 집계 보완의 의도된 개발 검증 동작이다.
5. 클래스별 LINE 0.80, classDirectories와 기존 exclusion/coverage artifact 검산은 그대로 둔다. 빈/누락된 두 exec를 조용히 제외해 일부 suite만의 gate를 PASS로 만드는 동작은 거절한다. producer dependency와 입력 검증으로 필요한 자료를 확인한다. class ID mismatch/오래된 exec가 있으면 재생성 후 평가하고 경고를 무시하지 않는다.
6. full QC 판정에는 같은 소스 세대에서 완료된 전체 두 suite와 합산 gate가 모두 필요하다. filtered test로 만들어진 자료나 `-x test` 진단 명령은 full QC 성공 근거가 아니다. 최초 실패를 숨기려고 보존 exec를 기본 경로로 복사하거나 assertion/테스트 선택 조건을 바꾸지 않는다.

검증: gradle-safe의 dry-run으로 focused `test`가 migration을 끌지 않는지, 명시 report/verification 및 `build`가 필요한 두 suite·class producer를 포함하는지 확인한다. 실제 full QC 후 두 exec의 생성 근거와 합산 report/verification의 입력이 같은지 확인한다. 합산 전후 수치·테스트 수·실행 명령을 함께 기록한다. task graph를 검증하는 범용 새 framework/test task는 추가하지 않는다.

### 14.4 Step B — CLI의 종료와 deadline을 실제 내부 코드로 검증

`runProcess(args)`는 기존 실제 System 입력/출력, 60초 watchdog, `Runtime.halt(exitCode)`를 사용하는 유일한 production 진입점으로 유지한다. 내부 분리는 같은 파일에서 실행 흐름·출력 소유권·종료 요청을 작은 함수로 나누는 정도로 제한한다. 테스트에는 input/output, deadline 발화, terminal callback, 기존 use-case 공급자를 코드 수준에서 전달할 수 있으나 **CLI/env/system property로 테스트 모드나 시간·경로·URL override를 추가하지 않는다**. 실패를 Boot로 fallback하지 않는다.

- 최종 출력/종료는 AtomicBoolean 등 하나의 완료 소유권으로 조정한다. 정상 실행 완료와 deadline 중 먼저 획득한 경로만 한 번 출력·flush·종료한다. 완료 뒤의 timer와 deadline 뒤의 늦은 결과가 두 번째 출력이나 다른 exit를 만들면 실패다.
- 테스트는 production의 이 조정 함수를 실행한다. use case 결과만 읽고 같은 로직을 테스트 안에 복제하지 않는다. 실제 스트림에는 성공/busy JSON 또는 고정 오류 코드만 남고 내부 canary 출력은 격리되는지 확인한다.
- 필수 조합: safe, busy, 알려진 오류, 미지 오류, EOF 대기 중 deadline, 처리 중 deadline, 완료 후 timer 발화, deadline 후 늦은 응답, 두 경로의 동시 경합. latch/수동 deadline 신호로 결정적으로 재현하고 원래 60초 정책을 줄이지 않는다. test double의 종료 신호를 일반 Exception으로 삼켜 INTERNAL_FAILURE로 재직렬화하는 오동작도 방지한다.
- `embeddedPolicy`는 실제 생성된 classpath resource로 검증한다. 기존 입력 parser·policy 동등성·추가 인자 거절 테스트를 유지한다. global System 스트림을 조작하는 테스트라면 테스트 간 배타성과 finally 복구를 보장하며 다른 suite 출력을 삼키지 않는다.
- 기존 실제 JAR smoke의 9개 실패와 EOF 60초 종료는 그대로 실행해 실제 process 종료·pre-Spring 분기 증거로 유지한다. `Runtime.halt()`는 shutdown hook을 보장하지 않으므로 agent만 붙여 외부 smoke coverage가 저장될 것이라 가정하지 않는다. 제품에 JaCoCo API 호출을 추가하거나 halt를 약하게 바꾸지 않는다.

### 14.5 Step C — 고정 AWS 구성을 실제 SDK와 격리해서 검증

현재 생성자 전체 GetParameters callback 대체만으로는 고정 SDK 생성 코드가 검증되지 않는다. 기존 파일의 내부 함수를 `고정 profile 로딩/검산 → provider·HTTP·SSM 구성 → 요청 1회 → 자원 close` 책임으로 작게 분리한다. production은 고정 `/run/identity/config`, `mate-prod-runtime`, `ap-northeast-2`, `https://ssm.ap-northeast-2.amazonaws.com`과 기존 timeout/retry/proxy 정책을 그대로 선택한다.

- 테스트는 메모리/임시 fixture의 `ProfileFile`, 임시 합성 credential_process와 **네트워크를 보내지 않는 SDK HTTP 전송 계층**을 주입한다. 기존 SDK를 사용하며 새 모의 AWS 서버·컨테이너·라이브러리는 만들지 않는다. `/run/identity`를 설치하거나 실제 SSM/운영 credential/DB에 접속하지 않는다.
- 실제 `ProfileCredentialsProvider`와 `SsmClient`를 실행해 요청 직렬화와 서명 경계를 통과시킨다. callback으로 최종 GetParametersResponse만 반환하는 기존 테스트도 유지하지만, 그것을 SDK 구성 검증으로 세지 않는다.
- 정상 process profile, 누락 profile/credential_process, 허용되지 않은 속성(static credential·다른 provider 등), 잘못된 helper 응답/실패를 검증한다. 정상 fixture credential과 응답은 합성 canary 값만 쓰고 출력하지 않는다. 인증 fallback이나 임의 credential chain을 추가하지 않는다.
- 캡처한 전송 요청으로 공식 endpoint/region, 정확한 parameter 세 이름, WithDecryption, 단일 요청·retry 없음, 실패 비노출을 확인한다. 실제 client/HTTP builder에 적용하는 고정 timeout(SSM 15초/attempt 5초, HTTP 연결·읽기·획득 5초)과 proxy env/system 비사용 설정도 production과 공유한 구성 경로 및 SDK 공개 설정 API를 통해 검산한다. 상수만 확인하고 builder에는 전달하지 않는 테스트는 부족하다.
- 합성 전송 계층으로 성공/SDK 실패를 만들고 client/provider/http 자원 종료를 검증한다. 실제 production Apache client는 접속 없이 구성·close할 수 있으며 단순 생성만으로 네트워크 timeout의 실측을 주장하지 않는다. helper/요청 대기의 전체 60초 한계는 Step B의 process 경계와 기존 JAR smoke로 교차 확인한다.
- SDK의 공개 API로 관찰하기 어려운 설정 때문에 범용 추상화나 제품 runtime 옵션을 늘리지 않는다. 내부 함수의 구체 형태는 이 범위 안에서 구현자가 결정하되 실제 고정 설정을 테스트가 우회하지 않도록 리뷰한다. 테스트 때문에 새 외부 입력·권한이 필요하면 구현하지 않고 총괄에 반환한다.

### 14.6 단계별 검증과 새 완료 판정

기존 일괄 승인으로 별도 구현 대화가 전체 보완 전략과 각 step gate를 기록해 수행한다. 동일 범위를 재질문하지 않는다. design은 계획만 변경하고, implement는 위 6개 파일 안의 Step A/B/C를 구현하며 함수별 주석·self-audit를 새로 남긴다. 독립 test/review는 기존 FAIL을 기준으로 해소 여부와 실제 외부 계약 보존을 재판정한다.

저장소 root에서 모든 Gradle은 `.agents/bin/gradle-safe`만 사용한다. 실행 순서 예시:

```bash
# Step A graph 확인(Gradle 실행이므로 이 명령도 공통 gate 사용)
.agents/bin/gradle-safe test --dry-run
.agents/bin/gradle-safe jacocoTestReport jacocoTestCoverageVerification --dry-run
# Step B/C focused 검증
.agents/bin/gradle-safe test --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeRuntimeCredentialsTest'
# 수정하지 않은 실제 DB 계약 회귀
.agents/bin/gradle-safe migrationTest --tests '*CutoverProbeMigrationTest'
.agents/bin/gradle-safe bootJar ktlintCheck
python3 ops/verify-cutover-runtime.py
# 최종 독립 full QC — filtered exec나 과거 보존 자료를 대신 쓰지 않음
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
python3 ops/verify-cutover-runtime.py
```

새 보고에는 (1) 기존 FAIL 근거, (2) 보완 변경과 focused 결과, (3) 전체 두 suite의 실제 실행 건수/실패/skip, (4) report·verification의 동일 exec 입력과 80% 판정, (5) JAR smoke, (6) 남은 Airflow/MAT-271 미통합 여부를 구분한다. 실제 DB 검증·기존 제외·80%를 그대로 보존했다는 diff 근거도 남긴다. clean full QC 중 Airflow 시간이 다시 실패하면 전체 QC는 FAIL로 남기며 이 설계에서 토큰 코드를 고치지 않는다. 필요한 진단 실행과 그 한계는 별도로 기록하고, 원본 FAILED 실행을 삭제하지 않는다.

합산 gate만 통과하거나 내부 tests만 PASS한 상태를 PR-ready로 보고하지 않는다. 반대로 DB suite 자료 누락을 제품 SQL 결함이라고 보고하지 않는다. 새로운 실패가 승인된 6개 파일 밖을 요구하면 총괄이 범위를 결정한다. 운영 적용·최초 설치·commit/push/PR은 여전히 수행하지 않는다.

### 14.7 설계 완료와 state ownership 인계

이 design 재개는 plan/state만 소유한다. §1/9의 현재 범위 안내와 이 §14를 갱신하며 기존 §12–13은 원본 그대로 보존한다. `status: approved`, `readiness: ready`, `active_track: MAT-270-maintenance-release`는 이번 명시 승인에 근거해 유지하고 공식 `workflow approve plan`으로 기록한다. 이는 보완 구현의 시작 허가이며 기존 검증 gate 통과를 의미하지 않는다.

계획 검증 후 이 설계 대화의 실행·편집 소유권을 종료한다. 별도 release 명령이 없는 shared workflow state/approval 파일은 직접 삭제·변조하지 않는다. 다음 구현 대화가 총괄 지시 아래 공식 `.agents/bin/workflow implement`, `workflow check`, 기존 승인에 근거한 strategy/step gate로 소유권을 이어받을 수 있다. 설계 대화는 그 뒤 제품·계획·state를 추가 편집하지 않는다. 총괄이 구현→독립 test→review 인계를 관리한다.


## 15. §14 보완 구현 완료와 독립 TEST 인계

### 15.1 실제 변경 범위와 동작

이번 보완은 아래 기존 6개 파일만 편집했다. 새 repository 파일·의존성·테스트 task·외부 옵션은 없다. §12–14를 포함한 보완 전 계획은 byte 단위로 보존하고 이 절만 덧붙였다.

1. `implementation_plan.md` — 이 실행 결과와 self-audit/인계 기록.
2. `mate-api/build.gradle.kts` — 두 Test TaskProvider의 실제 destinationFile을 동일 report/verification 입력으로 연결. 두 producer와 classes dependency, 누락·빈 exec 거절, test finalizer 제거 및 check→report 연결.
3. `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommand.kt` — 출력 격리·완료/deadline 단일 소유권을 같은 파일의 `runLifecycle`로 분리. 실제 진입점의 60초 watchdog/Runtime.halt 유지.
4. `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentials.kt` — 고정 파일 선택, profile 검산, 실제 HTTP/SSM 구성, 요청/close 책임 분리. SDK가 provider를 중복 close하지 않도록 자격 증명 조회만 위임하고 실제 provider는 바깥 use가 소유한다. Optional의 오류 supplier는 기존처럼 예외 객체를 반환한다.
5. `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/cli/deployment/CutoverProbeCommandTest.kt` — 실제 완료 조정 함수, classpath policy, 출력 격리와 종료/마감 경합 검증. 전역 스트림은 Isolated 실행과 finally 복구, 자체 worker는 종료/합류한다.
6. `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/deployment/CutoverProbeRuntimeCredentialsTest.kt` — 실제 provider/helper/SSM 서명·직렬화, 고정 path/configuration, 성공·실패 자원 종료 검증.

기존 CLI/credential 테스트 메서드 본문, coverage classDirectories/제외 목록/클래스별 LINE 0.80 블록은 보완 전 내용과 직접 대조해 동일함을 확인했다. DB adapter/SQL/migration test, main, CI/Python, policy와 MAT-271 경로는 이번 보완에서 편집하지 않았다.

### 15.2 기본 production 경로와 합성 경계

- Production: 기본 생성자 → 고정 `/run/identity/config`/`mate-prod-runtime` → 실제 ProfileCredentialsProvider → 고정 Apache/SSM → GetParameters 1회 → client/HTTP/provider close. CLI/env/system property로 주입하는 옵션은 없다.
- 기본 진입점 테스트는 실제 기본 생성자를 호출한다. ProfileFile의 파일 생성 경계만 합성하고 실제 builder에 전달하는 고정 경로를 정확히 1회 검산한다. SDK의 메모리 profile 구성은 실제 코드로 동작한다. SDK 보조 설정 공급자도 테스트 builder에서 메모리 fixture로 고정해 개발자 기본 profile에 의존하지 않는다.
- 실제 ProfileCredentialsProvider가 임시 합성 helper를 실행하고 실제 SsmClient가 서명·직렬화한다. HTTP 전송은 메모리 응답으로 대체하므로 AWS/운영 DB 요청은 없다. 기본 경로의 HTTP builder도 실제 고정 설정을 적용하되 build 결과를 합성 transport로 바꾼다. 별도 검증은 같은 production HTTP 구성으로 실제 Apache client를 연결 없이 생성·close한다.
- Endpoint/서명 region, 세 parameter 이름/WithDecryption, SSM 15초/attempt 5초, HTTP 연결·읽기·획득 각 5초, retry 1회, proxy env/system 비사용을 실제 요청 및 SDK 공개 설정/builder 호출로 확인했다. 실제 네트워크 timeout이나 운영 권한 성공을 측정했다는 의미는 아니다.
- 실제 `/run/identity` 파일 설치, 운영 신원 조회, 운영 AWS/DB 호출은 수행하지 않았다. 원래 JAR smoke는 identity mount가 없는 환경에서 기존 9개 실패와 실제 60초 EOF 종료를 검증한다.

### 15.3 실행 근거

모든 Gradle은 repository root의 gradle-safe, Java 21, `-Pkotlin.daemon.jvmargs=-Xmx4g`로 실행했다.

| 검증 | 최종 결과와 근거 |
| --- | --- |
| Step A dry-run | focused test에 migration/report 없음. 명시 report/verification/build에는 test→migrationTest→report→verification 및 classes 포함. `/private/tmp/mat270-complement-graph-focused.log`, `/private/tmp/mat270-complement-graph-coverage.log` |
| 최종 생산 코드 회귀 | `gradle-safe test --tests '*CutoverProbeCommandTest' --tests '*CutoverProbeRuntimeCredentialsTest' --tests '*CutoverProbeServiceTest' migrationTest --tests '*CutoverProbeMigrationTest' bootJar ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g`: **BUILD SUCCESSFUL**, 1m 27s. 일반 58건(MAT-270 CLI 26 + SDK 10 + service 3, 추가 Architecture 19), DB 29건, 실패/오류/skip 0. `/private/tmp/mat270-complement-final-validation.log` |
| 마지막 fixture 격리 확인 | 제품 변경 없이 SDK 보조 profile을 메모리로 명시 격리한 뒤 동일 focused 3 suite + ktlintCheck: **BUILD SUCCESSFUL**, 37s. 일반 58건 모두 PASS, 실패/오류/skip 0. `/private/tmp/mat270-complement-final-isolated-focused.log` |
| 최종 JAR smoke | 기존 `ops/verify-cutover-runtime.py` 그대로 실행. 내장 policy/9개 사전 Spring 오류/실제 60초 EOF 종료/출력 격리 PASS. `/private/tmp/mat270-complement-final-jar-smoke.log` |
| JAR SHA256 | `b94ad0442569ef842f09a62a23be9ead0a41c029ee112ba56f8c5923e4c54c93`. 이후 제품 소스 변경 없음. |
| 합산 분석 | 같은 production class와 실제 focused test.exec/migrationTest.exec를 JaCoCo 0.8.14로 읽기 전용 분석. class ID mismatch 없음. `/private/tmp/mat270-complement-final-coverage-analysis.tsv` |

합산 분석값은 CLI **74/88=84.09%**, SDK loader **32/32=100%**, SDK companion **45/46=97.83%**, DB connections **32/36=88.89%**, persistence adapter **81/91=89.01%**, companion **33/35=94.29%**다. 이 분석은 final-validation의 자료에 대한 값이며, 그 뒤 제품 변경 없이 fixture 격리만 보완하고 focused를 다시 통과했다. 범용 전체 report/verification gate PASS로 주장하지 않는다.

중간 실패(테스트의 Jackson 3 배열 assertion 컴파일, 실제 SDK provider 중복 close, lint, 기본 profile fixture의 SDK 내부 구성 간섭)는 승인된 파일 안에서 수정했다. 마지막 fixture는 파일 생성만 합성하고 메모리 구성 동작을 유지한다. 실패 로그는 `/private/tmp/mat270-complement-*.log`에 남아 있으며 성공 결과로 원본 §13 실패를 지우지 않았다.

원본 독립 TEST 실패 근거는 `/private/tmp/mat270-test-evidence/full-qc/`, `/private/tmp/mat270-test-coverage-analysis.tsv`, §13에 그대로 있다. 새 증거는 `/private/tmp/mat270-complement-evidence/final/`, 마지막 fixture 증거는 `/private/tmp/mat270-complement-evidence/isolated-focused/`에 분리한다. 보존 exec를 build 경로로 복사하지 않았다.

### 15.4 보완 구현 self-audit

| 항목 | 판정과 근거 |
| --- | --- |
| Approved contract | PASS — §14 A/B/C의 실제 자료 합산, 내부 종료 소유권, 고정 SDK 경로를 구현. 외부 CLI/epoch/schema/권한/60초 계약 유지. |
| Scope | PASS — 위 기존 6개 파일만 보완. threshold/제외/측정 대상/의존성/DB 병렬도 불변. |
| Responsibilities | PASS — process 수명은 CLI, profile/SDK/close는 credential adapter 안에서 분리. 업무 판단 및 DB SQL 책임 이동 없음. |
| Dependency direction | PASS — 기존 main→CLI→use case→snapshot adapter 흐름 유지. framework나 test seam이 port/domain에 추가되지 않음. |
| Data and invariants | PASS — 세 SSM 값, 정확한 epoch/count 출력, 오류 비노출 유지. 기존 실제 DB 29건 회귀 PASS. |
| Failure and lifecycle | PASS — 완료/deadline 중 한 번만 출력·flush·종료. 종료 callback 예외는 응답으로 재직렬화하지 않음. SDK/HTTP/provider 성공·실패 close 및 retry 없음 확인. |
| External/framework contract | PASS — 실제 SDK 요청 서명/JSON과 configuration/builder 검산. 실제 classpath policy와 executable JAR smoke 확인. 운영 접속 성공은 판정하지 않음. |
| Function documentation | PASS — 아래 함수별로 전체 주석 정책과 네 policy ID를 대조. 규칙 소유 위치와 코드의 의미 일치. |
| Maintainability | PASS — 같은 파일의 구체적인 내부 함수로 분리. 새 범용 abstraction/platform/외부 옵션 없음. 자원 소유권을 한 곳에서 닫음. |
| Validation integrity | PASS — 기존 assertions/DB test와 coverage 정책 유지. 실제 SDK/완료 함수를 검증하며 합성 경계 및 filtered exec의 한계를 구분함. |
| Residual risk | PASS — 독립 전체 QC 미실행/최초 Airflow 실패/MAT-271 미통합/운영 미검증을 아래에 명시. 보완 구현의 미해결 FAIL 없음. |
| 운영 적용·장기 문서 최종 판단 | N/A — 이번 구현 범위가 아니며 운영 작업은 미승인, Wiki 최종 판단은 inspect 소유. |

변경 production 함수별 주석 판정:

- `CutoverProbeCommand.runProcess` — PASS: 원래 진입 인자, 반환 없음, 고정 60초/halt 수명과 종료 소유권 대기를 KDoc/흐름 주석으로 설명.
- `CutoverProbeCommand.runLifecycle` — PASS: 입력/출력/마감/종료/policy/use-case 공급 계약을 KDoc에 명시. 출력 격리→단일 완료 소유권→종료 오류 변환 밖 호출 순서를 본문에 설명.
- `CutoverProbeRuntimeCredentials.runtimeParameters(request)` — PASS: 고정 파일 선택과 요청 수명 위임의 의미를 기존 private KDoc과 고정 경로 코드로 보존.
- `runtimeParameters(request, file, httpClient)` — PASS: profile/전송 자원 소유권, 오류 변환의 소유자, 역순 close를 KDoc/흐름 주석으로 설명.
- `runtimeCredentials` — PASS: 허용 profile 속성과 기본 인증 fallback 거절을 규칙 실행 위치에 설명. Optional supplier는 기존 오류 생성 방식 유지.
- `runtimeHttpClient` — PASS: 각 5초 timeout/proxy 비사용과 반환 builder의 자원 소유권을 설명.
- `runtimeSsmClient` — PASS: 고정 endpoint/region/요청 예산 및 외부 provider/HTTP 수명 소유권을 설명. 자격 증명 위임 lambda에도 SDK 중복 close 방지 이유를 명시.
- Gradle의 실행 자료 provider/검증 lambda — PASS: 현재 두 producer만 합산하는 의미와 누락/빈 자료를 skip 대신 거절하는 이유를 주석으로 설명.

### 15.5 TEST 인계와 소유권 종료

보완 구현은 인계 가능하지만 **전체 QC/PR-ready 판정은 아직 미충족**이다. 이번 대화는 clean full QC를 실행하지 않았다. §13의 일반 5,579건 중 최초 Airflow 실패는 그대로 유효한 이력이고, MAT-271 변경은 이 branch에 통합하지 않았다. 전체 두 suite와 합산 80% gate의 최종 판정은 총괄이 별도 TEST 대화에 배정한다.

최종 17개 slice 파일(계획 포함)의 정확한 경로별 SHA256과 그 정렬 manifest의 SHA256은 `/private/tmp/mat270-complement-evidence/handoff-sha256.txt` 및 `handoff.json`에 기록한다. 이번 보완 6개 파일 목록도 같은 인계 정보에 명시한다.

마지막 coding step 완료로 편집 승인을 만료하고 workflow check 후 이 대화의 파일 편집/state/실행 소유권을 종료한다. 공유 workflow state/lock은 삭제·직접 변조하지 않는다. 실행한 Gradle/JAR/helper 작업은 종료했고 실제 DB 검증 뒤 Testcontainers label의 실행 container는 0이었다. 공용 daemon이나 타 작업 process는 종료하지 않았다. commit/push/PR/Linear 변경/운영 적용은 하지 않았다.

## 16. §14 보완 후 독립 TEST 재검증

총괄의 정식 TEST 인계와 §14 사용자 승인에 근거해 `test` workflow를 재개했다. Matrix label은 `mat270-complement-independent`다. §13 원본 FAIL과 증거는 보존하며 아래 결과와 구분한다. 인계 manifest의 17개 파일 SHA-256 및 JAR SHA-256을 독립 검산해 모두 일치했다. 제품/Gradle/기존 DB·Python 테스트는 변경하지 않는다. 허용된 CLI·SDK 두 테스트의 assertion/합성 경계를 독립 검토했으며 필수 시나리오 누락이나 false PASS를 발견하지 않아 테스트도 그대로 실행한다.

| 위험 | 독립 검증과 반례 | 판정 근거 |
|---|---|---|
| C1 / P0: DB coverage 누락·focused 범위 확대·기준 완화 | 원본 대비 Gradle diff, focused 및 전체 graph, 같은 clean build의 test/migrationTest exec와 report/verification | 기존 CLASS LINE 80%·제외 목록 유지, 정확한 두 producer, migration 단일 fork/일반 test 이후 실행, 빈/누락 입력 fail 조건 확인 |
| C2 / P0: CLI 중복 출력·비밀 노출·deadline 유실 | safe/busy, 알려진/모르는 예외, 종료 callback 예외, EOF·처리 중 deadline, 양방향 늦은 결과 및 동시 경합 | 실제 runLifecycle, 정확한 출력·flush·exit 1회, Isolated/finally 전역 복구와 worker join 검토; 실제 JAR smoke 재실행 |
| C3 / P0: SDK fallback·설정 확대·retry·자원 누수 | 고정 파일 선택, 실제 합성 credential_process/provider/SSM 서명·직렬화, 잘못된 profile/helper, 500 응답·transport 생성 실패 | 실제 client public configuration/Apache builder 적용값, 정확한 3키·복호화·endpoint/region·1 request, provider/client/http close 및 고정 오류 검토 |
| C4 / P1: 전체 회귀·기존 Airflow 실패 재발 | 원래 clean build + coverage 명령을 1회 실행하고 모든 실패/skip를 보존 | Java 21·gradle-safe·compiler 4GB, MAT-271 미통합, assertion 완화/선택 제외/반복 재시도 금지 |

전체 QC: `JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`, 이후 `python3 ops/verify-cutover-runtime.py`. 두 테스트를 수정하지 않아 중복 focused 실제 실행은 생략하고 전체 suite에서 직접 평가한다. graph dry-run은 실행 결과와 구분한다. 운영 identity/SSM/DB/VM/배포, 외부 상태 변경, commit/push/PR은 이번 TEST 범위 밖이다.

### 독립 재검증 결과 — PASS

| 검증 | 실제 결과 | 증거 |
|---|---|---|
| 원래 clean full QC 1회 | **PASS — BUILD SUCCESSFUL in 26m 49s**, exit 0. test → migrationTest → jacocoTestReport → check/build → jacocoTestCoverageVerification 완료 | `/private/tmp/mat270-retest-full-qc.log` |
| 일반 test | 777 suites / 5,593 tests / 0 failures / 0 errors / 4 skipped. MAT-270 CLI 26 + SDK 10 + service 3 = 39건 모두 PASS | `/private/tmp/mat270-retest-evidence/full-qc/test-summary.json` |
| 실제 DB migrationTest | 61 suites / 262 tests / 0 failures / 0 errors / 0 skipped. MAT-270 DB 29건 모두 PASS | `/private/tmp/mat270-retest-evidence/full-qc/migrationTest-summary.json` |
| lint·인프라·coverage 정책 | PASS. 동일 입력의 ktlint KotlinScript/Main/Test 결과는 Gradle cache에서 복원됐으며 test/migration/report/verification은 실제 실행했다. 인프라 규칙 및 MAT-77 artifact policy 검산 완료 | 전체 QC task log |
| report·80% verification | PASS. 이번 clean 실행의 `test.exec` 4,043,839 bytes와 `migrationTest.exec` 347,186 bytes만 사용. 일반 test 종료 후 저장한 exec hash는 migration/report 종료 뒤에도 동일 | 보존한 두 exec, XML, `test-after-ordinary.sha256` |
| 독립 합산 대조 | PASS. JaCoCo Core로 보존한 두 exec와 현재 클래스만 읽어 MAT-270 line-bearing 11개 클래스의 합산 결과를 report와 대조, 전부 일치. class ID mismatch 없음 | `/private/tmp/mat270-retest-coverage-analysis.tsv`, `/private/tmp/mat270-retest-evidence/full-qc/report-union-verification.json` |
| 실제 JAR smoke | PASS — source/JAR 정책 원본 바이트·단일 entry, pre-Spring 실패 9건, EOF 미전달의 실제 60초 종료, 고정 stderr/빈 stdout. script 변경 없음 | `/private/tmp/mat270-retest-jar.log` |
| Python CI 계약 | 48 tests PASS, 11.823s | `/private/tmp/mat270-retest-ci.log` |
| actionlint 1.7.12 | CI와 같은 `-config-file ops/tests/actionlint.yaml` 및 두 workflow로 PASS, exit 0 | `/private/tmp/mat270-retest-actionlint-ci.log` |
| focused/full graph | PASS. focused test는 migration/report를 끌지 않고 full graph는 두 producer와 main classes를 포함 | `/private/tmp/mat270-retest-graph-focused.log`, `/private/tmp/mat270-retest-graph-full.log` |

actionlint의 최초 보조 호출은 CI의 custom runner config를 빠뜨려 기존 `mate-deploy`/`mate-deploy-prod` label을 unknown으로 보고했다. 호출을 실제 CI 명령으로 교정했으며 저장소 설정이나 workflow는 수정하지 않았다. 최초 진단은 `/private/tmp/mat270-retest-actionlint.log`에 보존했다. 전체 Gradle QC는 재시도 없이 한 번 통과했다.

### 기존 coverage FAIL의 해소 근거

기존 CLASS LINE 80%, report/verification 제외 목록과 측정 대상은 원본 diff 대비 유지됐다. 아래는 이번 실제 전체 실행 자료이며 filtered focused 자료나 JAR subprocess 계측을 합산하지 않았다. 보존 exec의 독립 읽기 분석은 gate 실행을 대체하지 않으며, 실제 gate PASS와 수치 일치를 보조 검산한다.

| 기존 실패 클래스 | §13 기존 일반 test | 이번 전체 test 단독 | 이번 test + migration / 실제 gate |
|---|---:|---:|---:|
| `CutoverProbeCommand` | 55/81 = 67.90% | 74/88 = 84.09% | **74/88 = 84.09%** |
| `CutoverProbeRuntimeCredentials.Companion` | 1/35 = 2.86% | 45/46 = 97.83% | **45/46 = 97.83%** |
| `CutoverProbeConnections` | 0/36 = 0% | 0/36 = 0% | **32/36 = 88.89%** |
| `CutoverProbePersistenceAdapter` | 0/91 = 0% | 0/91 = 0% | **81/91 = 89.01%** |
| `CutoverProbePersistenceAdapter.Companion` | 0/35 = 0% | 0/35 = 0% | **33/35 = 94.29%** |

SDK loader는 32/32, service는 7/7로 모두 100%다. C1–C4 독립 검증표는 PASS이며 제품·Gradle·테스트 추가 수정 없이 승인된 보완 소스 자체를 평가했다. 빈/누락 exec의 fail 조건과 정확한 두 task provider 연결은 구성 diff로 확인했으며 실제 음성 실행을 위해 정상 evidence 파일을 삭제하거나 바꾸지 않았다.

skip 4건은 기존 MAT-236 `@Disabled` MinIO 3건과 `MATE_BOUND_HTTP_CONTRACT_ENABLED=true`가 필요한 opt-in HTTP 계약 1건이다. 새 skip이나 assertion 완화는 없다. AirflowTokenClientTest도 이번 full suite에서 6건 모두 PASS했다(클래스 시간 5.354s). 이는 이번 실행에서 기존 시간 assertion이 통과했다는 뜻이며 §13의 4.340703792s 실패 원인이 해결됐다고 단정하지 않는다. MAT-271은 미통합이고 원본 실패/단독 재현 증거는 그대로 남는다.

### 최종 인계와 소유권

- 인계 JAR와 이번 clean build JAR의 SHA-256은 동일하다: `b94ad0442569ef842f09a62a23be9ead0a41c029ee112ba56f8c5923e4c54c93`.
- 기존 계획 §1–15 전체 prefix의 SHA-256은 인계 manifest의 `08a3b3dc174fce108acf14a7da9b497f5f3bfa856c64d52206c8130a0459b165`와 같아 §13 원본 FAIL을 포함해 바이트 단위 보존을 확인했다.
- 이번 TEST 편집은 이 §16 기록뿐이다. 인계된 나머지 16개 파일은 해시가 동일하다. 최종 17개 source hash manifest와 JAR hash/실행 요약은 `/private/tmp/mat270-retest-evidence/handoff-sha256.txt`, `/private/tmp/mat270-retest-evidence/handoff.json`에 남긴다.
- 실행한 Gradle와 JAR smoke/helper process는 모두 종료했고, `docker ps --filter label=org.testcontainers`의 실행 container는 0개다. 공통 Gradle 잠금은 정상 종료로 반환됐으며 공용 daemon이나 타 process/container는 종료하지 않았다.
- **TEST의 파일 편집·workflow state·Gradle/JAR 실행 소유권을 해제한다.** 공식 test 완료 명령이 없어 shared state/approval 파일은 그대로 두며 다음 정식 review 소유자가 launcher로 이어받는다. 이 PASS는 독립 TEST 판정이며 review/inspect와 PR 승인 gate를 대체하지 않는다. 운영 작업, Linear 변경, commit/push/PR은 수행하지 않았다.
