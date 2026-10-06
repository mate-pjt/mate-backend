---
status: approved
readiness: ready
active_track: MAT-252-airflow-service-auth
linear_issue: MAT-252
repository: mate-backend
parent_issue: MAT-237
---

# MAT-252 — Airflow 서비스 계정 JWT 자동 취득·갱신

## 범위 원천과 사용자 승인

- 범위 원천은 [Linear MAT-252](https://linear.app/mate-pjt/issue/MAT-252)다. 실제 issue의 `goal`, `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`, dependency를 읽고 기존 설계 초안과 일치함을 확인했다. 계약 필드 전체를 이 계획에 중복 저장하지 않는다.
- 상위 결과는 [MAT-237](https://linear.app/mate-pjt/issue/MAT-237), 전용 계정·권한·SSM 준비는 별도 Infra [MAT-253](https://linear.app/mate-pjt/issue/MAT-253)이 소유한다. 두 child 모두 In Progress임을 확인했다.
- **2026-10-06 KST 사용자 승인:** 총괄 대화에서 인증 변경 범위 설명 후 “그렇게 수정해”, 이어서 “승인할테니 쭉 진행해줘”라고 직접 승인했고 총괄이 이 설계 대화에 전달했다. 이 승인은 설명된 두 child의 등록 및 범위 내 계획·구현 단계의 연속 진행에 적용한다. 동일 범위의 step마다 승인 질문을 반복하지 않는다. 범위 확대나 새 외부 영향에는 별도 승인이 필요하다.
- 이 승인을 신규 track에 기록한다. MAT-239 계획/승인 기록을 재사용하지 않는다. 이전 계획은 Git history에 보존된다.
- 설계 대화는 이 계획과 plan 승인 기록까지만 변경한다. 실제 제품 구현은 별도 implement 대화에서 수행하며, 그 대화는 위 지속 승인을 근거로 현재 strategy/step label을 기록하고 guard·검증·완료 보고를 수행한다. 단계별 작업/검증 절차는 생략하지 않는다.

## 작업 기반과 결과

- branch: `codex/MAT-252-airflow-service-auth`
- checkout: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd`
- base: 최신 확인한 `origin/main` = `323058b5d57a17fefed50caa740eb832c12fb030`. 계획 편집 전 checkout이 clean임을 확인했다. 원본 Backend/Infra checkout의 사용자 변경은 다루지 않는다.
- 결과: Backend가 전용 계정으로 단기 JWT를 자동 취득·공유·갱신하여 기존 수동 2개 및 범위 1개 Airflow 클라이언트를 인증한다.
- 업무 의미·HTTP 입력 API·application port의 타입/시그니처·service/domain·업무 DB/Flyway는 변경하지 않는다. 예외는 실제 Linear에 추가된 `NaraRangeDispatchPort.kt`의 KDoc 정합성 수정뿐이다. 이미 승인된 401 인증 복구 한 번·전체 15초를 설명하며 업무 재시도·영속 예약 규칙은 변경하지 않는다. Airflow→Backend 서비스 Bearer, 프론트, DAG 수집 코드, CI/CD와 하네스도 제외한다. 고정/무기한 JWT나 Airflow 비활성화로 대체하지 않는다.

## Backend 구현 설계


### 경계와 설정

HTTP 인증은 `adapter/out/airflow`가 소유한다. application port/service/domain 및 업무 DB 계약은 유지한다. 공통 provider를 세 클라이언트가 공유하고 외부 HTTP를 transaction 안으로 옮기지 않는다.

최종 AirflowProperties는 `authToken` 대신 `username/password`를 가진다. 활성 시 세 값이 필수이며 설정/DTO/token 객체의 문자열 표현에는 값을 넣지 않는다. 기존 공통 YAML의 빈 토큰 기본값을 빈 계정 필드로 바꾼다. prod의 `enabled=true`, dev/test의 `false`와 비운영 강제 차단을 유지한다. Bean 생성만으로 로그인하지 않는다.

baseUrl은 userinfo/query/fragment가 없는 origin이어야 한다. 자격증명을 전송하는 HTTP는 loopback으로 제한하고 그 외 주소는 HTTPS를 요구한다. 토큰 요청은 같은 origin의 고정 `/auth/token`만 사용하며 redirect를 따라가지 않는다.

### 토큰·실패·동시성 계약

1. POST JSON `{username,password}` → 201 JSON `access_token`. 응답은 최대 16KiB, 연결과 body 전체를 포함한 발급 상한 3초. 재시도 루프 없음. 상한 도달 시 실제 future/subscription을 취소한다.
2. JWT `exp`는 캐시 만료 계산용으로만 읽는다. Backend 사용자 인증에 사용하거나 서명을 자체 발급/검증하기 위해 Airflow 서명 키를 받지 않는다. 형식/필수 exp를 검사하고 캐시는 `min(exp, 수신 시각+3600초)-60초` 전까지만 사용한다. 시간 판단은 주입된 Clock, I/O 경과 제한은 주입 가능한 monotonic 시간 원천으로 검증한다.
3. 한 프로세스에서 한 발급만 진행하고 동시 caller가 공유한다. 네트워크 I/O 동안 모니터/lock을 잡지 않는다. blue/green 두 JVM 각각 하나이며 분산 lock/Redis/DB 저장은 도입하지 않는다.
4. 최초 발급은 시작자의 남은 deadline과 3초 중 작은 값으로 제한한다. 각 대기자는 자기 deadline 안에서만 기다리며, 한 대기자의 timeout이 다른 대기자의 공유 future를 임의로 취소하지 않는다. 만료/취소된 발급 결과가 새 상태를 덮어쓰지 못하게 generation을 확인한다.
5. 사용한 token generation을 기준으로 401을 무효화한다. 이미 다른 요청이 교체했다면 새 토큰을 재사용한다. API 호출당 인증 복구는 1회, 같은 method/path/body/멱등 ID로만 재전송한다. 두 번째 401은 영구 거절로 끝내고 해당 generation을 다시 사용하지 않는다. 403은 토큰을 지우거나 갱신하지 않는다.
6. 발급 실패와 연속 401 뒤에는 프로세스 공통 5초 재발급 억제를 적용한다. 그동안 같은 안전한 실패 분류를 반환하며 실패 원문을 저장하지 않는다. 만료 토큰·거절된 토큰으로 fallback하지 않는다.
7. 토큰 endpoint 408/429/5xx/timeout/I/O/잘못된 성공 응답은 일시 실패, 나머지 4xx와 redirect는 인증/설정 거절. token endpoint의 404를 DagRun NOT_FOUND로 바꾸지 않는다. 인증 body·password·token·raw URL·원본 exception cause/suppressed는 외부 예외나 로그로 전달하지 않는다.

### 호출별 불변식

| 호출 | 유지할 계약 |
| --- | --- |
| 기초금액 수동 | `mate-base-amount-manual-$requestId`, 기존 conf, 409 성공 취급, 기존 429/5xx/I/O 일시 실패 및 최대 3회 outer retry. |
| 구매품목 수동 | `mate-purchase-item-manual-$requestId-g$triggerGeneration`, 기존 conf, 409 성공 취급, 기존 408/429/5xx/I/O 일시 실패 및 최대 3회 outer retry. |
| 범위 POST/GET | `mate_range_attempt_<attemptId>`와 문자열 ID 3개 conf 대조, MATCHED/NOT_FOUND/REJECTED/UNKNOWN 분류, 256KiB 응답 상한·10초 idle 제한·redirect 금지 유지. 실행 시작부터 인증 대기·발급·첫 호출·401 복구·body 완료까지 합계 15초. 남은 시간이 없으면 요청을 새로 시작하지 않고 UNKNOWN. |

인증 일시 실패는 수동의 transient, 범위의 UNKNOWN으로 변환한다. 인증 영구 거절은 수동의 permanent, 범위의 REJECTED로 변환한다. 기존 DAG 4xx 분류를 인증 endpoint 분류와 섞지 않는다. 수동 호출의 기존 connect/read timeout과 outer retry를 유지하고, 추가 토큰 발급에만 위 상한을 적용한다. range의 단일 15초 deadline을 수동 호출에도 새 정책으로 확대하지 않는다.

### Coding steps

| 순서/label | 완성할 책임 | 예상 파일 | focused validation |
| --- | --- | --- | --- |
| 1 `airflow-token-core` | bounded 발급, 메모리 캐시, 동시 갱신/실패 억제, generation 무효화 | `AirflowTokenClient.kt`/`AirflowAccessTokenProvider.kt`/`AirflowRequestDeadline.kt` 신규 3개 + 대응 test 3개 | 아래 token core focused validation |
| 2 `airflow-auth-integration` | properties·공통 YAML 전환, 공용 bean 연결, 수동 2·범위 1의 401 처리와 기존 계약 보존 | 기존 properties/YAML/클라이언트 2개 파일 + Step 1 타입의 wiring + 허용된 fixture/test | 아래 integration validation 및 token core 재검증 |

첫 단계에는 Spring component 등록이나 기존 생성자 변경을 하지 않는다. 명시적 설정과 가짜 HTTP를 받는 타입으로 독립 검증해 기존 테스트가 컴파일되도록 한다. 두 번째 단계에서 실제 설정과 DI를 함께 전환하므로 중간에 운영 비밀번호가 없다는 이유로 기존 코드 검증이 깨지지 않는다. 두 단계는 하나의 Backend PR slice이며 첫 단계만 별도 기능 PR로 내지 않는다.

### 첫 구현 step 상세 전략 — 승인된 연속 진행

1. **결과:** 발급·캐시·401 무효화 정책이 실제 호출과 독립적으로 검증된 토큰 기능. 시작 시 외부 통신과 제품 동작 변화 없음.
2. **파일:** 위 신규 production 3개와 대응 Test 3개만. HTTP는 TokenClient, 캐시/동시성/실패 정책은 Provider, 절대 경과 제한은 Deadline이 소유한다. credential/token/failure 내부 모델은 필요한 파일 안에 두고 범용 framework를 만들지 않는다.
3. **방법:** 표준 JDK HttpClient의 취소 가능한 비동기 호출과 제한된 body subscriber를 사용한다. Provider는 공유 future와 generation으로 한 번의 발급을 조율한다. JWT exp parsing은 기존 Jackson/JDK Base64로 처리하여 dependency를 추가하지 않는다.
4. **불변식:** 3초·16KiB 상한, redirect 금지, 원문 예외 제거, 만료 60초 전 갱신, 5초 실패 억제, 늦은 401 무효화 방지, deadline 이후 새 요청 금지, 종료 시 소유 자원 해제.
5. **위험/검증:** 합성 JWT/가짜 HTTP/주입 Clock 및 monotonic 원천으로 동시 최초 발급 1회, 만료 경계, 갱신 실패 공유, stale 401, 400/401/403/429/5xx·잘못된 응답, 느린/초과 body 취소, sentinel secret의 모든 오류·로그 비노출을 확인한다. 실제 AWS·운영 Airflow를 호출하지 않는다.
6. **완료 조건:** focused validation, diff 범위, Mate 책임/주석 정책 확인 후 이 step만 완료 보고한다. 다음 step 전략을 먼저 공유하고 같은 승인 범위에서는 반복 질문 없이 지속 승인을 근거로 해당 label을 기록해 진행한다.

## 검증과 독립 인계

strategy label: `airflow-service-auth`. 모든 명령은 Backend root의 gradle-safe로 실행한다. 아래는 MAT-252 검증 계약의 실행 명령이며 범위 원천은 Linear다. 설계 단계에서는 Gradle를 실행하지 않는다.

```bash
# Step 1: token core
.agents/bin/gradle-safe test --tests '*AirflowTokenClientTest' --tests '*AirflowAccessTokenProviderTest' --tests '*AirflowRequestDeadlineTest' -Pkotlin.daemon.jvmargs=-Xmx4g
# Step 2: integration
.agents/bin/gradle-safe test --tests '*AirflowManualCollectionClientTest' --tests '*AirflowRangeCollectionClientTest' --tests '*PropertiesBindingTest' --tests '*RuntimeBindingSafetyTest' --tests '*RuntimeSideEffectBoundaryTest' --tests '*RuntimeParameterStoreConfigDataTest' --tests '*NaraRangeCollectionRequestServiceTest' -Pkotlin.daemon.jvmargs=-Xmx4g
# Inspect full QC
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

대안 검토: 클라이언트별 로그인은 갱신/실패 정책이 중복되므로 공용 provider를 선택했다. 고정 JWT 연장, 서명 키 공유, 인증 해제는 제외한다. 캐시의 DB/분산 저장이나 dependency 추가는 필요하지 않다.

기존 gradle-safe 공용 lock을 준수한다. implementation self-audit은 최종 diff와 승인 계약을 PASS/FAIL/N/A 근거로 대조하고 미해결 FAIL 없이 별도 test/review로 인계한다. final QC·Wiki Update Check·ELI5·commit/push/PR은 총괄 inspect 책임이다.

## 운영 선행조건과 rollback

- 독립 가짜 서버 검증은 MAT-253 없이 가능하다. 자동 prod 배포가 켜져 있으면 **MAT-253의 실제 계정·권한·SSM 준비를 MAT-252 main 병합보다 먼저 완료**해야 한다. 코드 준비 완료와 실제 준비 완료를 구분한다.
- Infra 실제 준비와 최소 DAG 권한은 MAT-253의 계약을 따른다. DAG 코드나 entrypoint를 변경해 권한 준비를 우회하지 않는다. 이 Backend 계획에는 실제 주소·계정값·비밀값·운영 로그를 기록하지 않는다.
- SSM key는 `mate.api.airflow.base-url`, `mate.api.airflow.username`, `mate.api.airflow.password`이며 실제 값은 운영 secret 경로에서만 관리한다. 기존 generic SSM bootstrap을 재사용한다. Spring은 기동 시 읽으므로 자격증명 교체 후 hot reload를 약속하지 않는다.
- 설정 추가는 기존 generic 로더와 호환되지만 구버전 Backend의 필수 auth-token을 대신하지 못한다. 구버전 prod 기동 실패 상태에서 구버전 이미지 재배포를 정상 운영 rollback이라고 약속하지 않는다. candidate 실패 시 기존 routing을 유지하고 동일 인증 계약을 보존한 수정 이미지로 복구한다.
- 업무 DB migration은 없다. 코드 revert가 Infra 계정/권한/SSM을 자동 되돌리지 않는다. 계정 제거·비밀번호 교체는 사용 중인 Backend와 조율한 명시적 운영 작업이다.
- Backend readiness, 토큰·권한 확인, 실제 수집 실행은 별도 증거다. DAG paused/admission closed 상태를 유지하며 실제 수집 개방은 이 slice에 포함하지 않는다. 새 외부 영향은 승인 범위를 확인한다.

## Implement 시작 정보

이 계획의 `status: approved`, `readiness: ready` 및 신규 plan 승인 기록을 확인한 뒤 같은 checkout에서 implement workflow를 시작한다. 2026-10-06 사용자 지속 승인을 현재 strategy/step 기록의 근거로 사용하고 과거 MAT-239 ledger를 사용하지 않는다.

```bash
.agents/bin/workflow implement
.agents/bin/refresh-rules
.agents/bin/workflow check
.agents/bin/workflow approve strategy airflow-service-auth
.agents/bin/workflow approve step airflow-token-core
.agents/bin/workflow guard edit airflow-token-core
```

위 명령은 implement 대화의 시작 절차다. 설계 대화에서 제품 편집 허용 상태로 전환하지 않는다. 범위 확대/새 외부 영향만 추가 확인하며 승인 범위 내 기계적 수정과 다음 step에는 허가 질문을 반복하지 않는다.

Wiki 영향 후보: Backend→Airflow 계정·JWT 만료·교체 운영 계약. 최종 장기 문서 갱신 여부는 inspect가 판정한다.

## 구현 기록 (2026-10-06 KST)

- `airflow-service-auth` strategy와 `airflow-token-core` step을 신규 MAT-252 track에 승인 기록했다. 사용자 지속 승인에 따른 연속 진행이며 MAT-239 기록을 사용하지 않았다.
- Step 1: 신규 TokenClient/AccessTokenProvider/RequestDeadline과 대응 테스트 3개. 기존 생성자·Spring 연결을 유지한 상태에서 토큰 core focused validation **13 tests, 0 failures, BUILD SUCCESSFUL**. Gradle 캐시 sandbox 제한은 권한 실행으로 해결했고 테스트 지역 변수 이름 충돌 2건은 수정 후 통과했다.
- Step 1 책임·함수 주석·범위 확인 후 `complete step airflow-token-core`로 해당 편집 승인을 만료했다.
- Step 2 `airflow-auth-integration`: 승인 계획대로 계정 설정, singleton provider 연결, 수동 2개 및 범위 1개 클라이언트의 401 한 번 복구와 허용 fixture 전환을 수행한다. 수동 timeout/outer retry와 범위 전체 15초·256KiB·10초 idle·실패 분류를 보존한다. 지속 승인을 같은 step label에 기록하고 guard 후 편집한다.

## 독립 test matrix (2026-10-06 KST)

구현 대화 `01a10e29-3795-7d13-8f44-15a9e304b256`의 완료를 cursor wait로 확인한 다음 test/refresh/check를 수행했다. 실제 Linear MAT-252와 approved plan, 신규 파일을 포함한 diff 및 기존 테스트를 독립적으로 읽었다. 기존 지속 승인에 따라 `airflow-auth-independent` matrix를 기록했다. 제품 코드 수정은 하지 않는다.

| 위험/우선순위 | 반례·경계·오류와 증거 | 실행 범위 |
| --- | --- | --- |
| 발급 공유·수명 P1 | 기존 core의 단일 발급, 짧은 대기자 독립, exact expiry, 5초 억제, stale/terminal 401; 추가 동시 실패, interruption, close 경합 | `*AirflowAccessTokenProviderTest`, `*AirflowRequestDeadlineTest` |
| 인증 HTTP·비밀값 P0/P1 | 기존 201/exp/16KiB/redirect/status 분류; 실제 loopback socket으로 3초·초과 body·close 때 peer disconnect 확인 | `*AirflowTokenClientTest`, `*AirflowTransportCancellationTest` |
| 호출 전체 deadline P1 | 기존 15초/10초/256KiB 경계; 실제 socket의 idle/continuous/초과 응답 취소; POST/GET 모두 인증 복구가 남은 예산 소진 시 추가 DAG I/O 없음 | `*AirflowRangeCollectionClientTest`, `*AirflowTransportCancellationTest`, `*AirflowAuthIndependentTest` |
| Spring·수동 정책 P1 | 실제 빈 singleton·시작 무호출·종료 자원; AOP outer retry와 401 복구 조합에서도 동일 ID/본문, 두 번째 401/403/409/408·429 유지; 오류·로그 반사 비노출 | `*AirflowAuthIndependentTest`, `*AirflowManualCollectionClientTest` |
| 설정·기존 회귀 P0/P1 | prod 필수 credential/origin, dev/test 실제 빈의 인증 차단, generic SSM binding, 범위 application 회귀 | Linear의 7개 integration 대상 전부 |
| 범위·형식 P1 | port KDoc 제거 후 HEAD와 동일, 제품 diff 보존, ktlint와 diff 검사 | `ktlintCheck`, `git diff --check` |

모든 Gradle은 이 checkout의 `.agents/bin/gradle-safe`와 `-Pkotlin.daemon.jvmargs=-Xmx4g`를 사용한다. 신규 논리 그룹 focused 실행 후 필수 기존 integration 회귀를 실행한다. 업무 DB·VM·AWS·실계정·실Airflow·배포를 사용하지 않는다. full `clean build jacocoTestCoverageVerification`은 총괄 inspect에서 한 번 수행한다. DB/transaction 변경은 없어 이 slice의 새 DB 테스트는 N/A다.

## 구현 self-audit (원문)

최종 점검 대상은 MAT-252 branch의 변경 파일 18개(제품 동작 7개, port KDoc 1개, 테스트 9개, 이 계획 1개)다. 기본 mate-backend checkout은 수정하지 않았다. 총괄이 기존 지속 승인 범위 안의 좁은 문서 정합성 수정으로 판단해 Linear allowed_files에 KDoc-only 경로를 추가했고, 이 대화에서 실제 issue를 재읽어 확인한 뒤 같은 step guard 아래 반영했다. 아래 audit의 미해결 FAIL은 없다. 이전 MAT-239 승인을 사용하지 않았고 이 구현 대화에서는 commit/push/PR/운영 작업/Linear 상태 변경을 수행하지 않았다.

### 검증 증거

- Step 1 명령: 토큰 core 3개 대상, **13 tests / 0 failures / BUILD SUCCESSFUL**.
- Step 2 계약의 7개 대상과 토큰 core 3개 대상을 함께 실행: **150 tests / 0 failures / BUILD SUCCESSFUL (2m 39s)**.
- 실제 Spring 토큰 빈 5개를 연결한 dev/test 차단 보강: `RuntimeSideEffectBoundaryTest` **18 tests / 0 failures**. 해당 실행은 테스트가 통과했고 ktlint의 테스트 형식 2곳 때문에 명령 전체는 실패했다. 두 형식 문제를 수정했다.
- 최종 `ktlintCheck test --tests '*AirflowAccessTokenProviderTest' --tests '*AirflowManualCollectionClientTest' --tests '*AirflowRangeCollectionClientTest' -Pkotlin.daemon.jvmargs=-Xmx4g`: **35 tests / 0 failures / ktlintCheck PASS / BUILD SUCCESSFUL (1m 22s)**. 추가된 종료 경합 검증 포함. 모두 이 root의 `.agents/bin/gradle-safe`로 실행했다.
- port KDoc 및 함수 설명만 정정한 최종 상태에서 `.agents/bin/gradle-safe ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g` **BUILD SUCCESSFUL (44s)**. `git diff --check` PASS, port의 KDoc을 제거한 내용이 HEAD와 동일함을 자동 비교했다. 이후 런타임 코드 변경 없음.
- 위 검증을 합치면 서로 다른 지정 대상 case는 153개다. 검증기가 자동 포함하는 ArchitectureTest 19개도 최종 focused 실행에서 함께 통과했다(최종 실행 XML 합계 54개 = 지정 대상 35개 + architecture 19개). `git diff --check`와 변경 경로 대조도 통과했다. 150개 전체를 마지막에 다시 실행했다고 주장하지 않는다.
- 최초 Gradle 실행은 sandbox의 Gradle 캐시 접근 제한으로 실행 전 실패했고, 공통 잠금 실행기에 필요한 권한을 부여한 동일 명령으로 해결했다. compiler의 테스트 지역 변수 충돌과 ktlint 줄바꿈 위반은 각각 수정 후 통과했다. wrapper/CI/빌드 설정을 바꾸지 않았다.
- 형식 정리는 기존 ktlint 1.4.1의 읽기 전용 출력으로 패치를 생성해 변경 파일에만 `apply_patch`로 반영했다. 런타임 설정 fixture는 합성 값과 로컬 MockWebServer만 사용했다.

### 필수 audit

| Area | 판정 | 실제 diff·실행 근거 |
| --- | --- | --- |
| Approved contract | PASS (구현 범위) | TokenClient의 3초/16KiB/고정 POST, Provider의 단일 발급·만료 여유·세대 무효화·5초 억제, Manual/Range 연결에 승인 동작을 구현했다. 독립 test/review/inspect 완료는 아직 주장하지 않는다. |
| Scope | PASS | 변경 18개가 갱신된 Linear allowed_files에 포함된다. properties/YAML/신규 3개/기존 HTTP 2개와 허용 테스트, 명시적으로 허용된 port KDoc만 변경했다. port 타입/시그니처·서비스·domain·DB·Flyway·CI·하네스·새 dependency·프론트 변경 없음. |
| Responsibilities | PASS | TokenClient는 HTTP 발급/제한된 응답 해석, Provider는 캐시/동시성/실패 억제, Deadline은 단조 증가 경과 시간, 기존 클라이언트는 DAG 요청·결과 변환을 소유한다. 수동 파일의 private helper는 두 수동 클라이언트의 동일 HTTP 인증만 공유한다. |
| Dependency direction | PASS | 기존 출력 adapter → 출력 port 의존을 유지한다. 새 타입은 airflow adapter 안에서만 사용하며 application/domain/persistence에 HTTP 인증 타입을 전달하지 않는다. |
| Data and invariants | PASS | 수동 두 멱등 ID·conf, range attempt ID와 정확한 세 문자열 conf·MATCHED/NOT_FOUND/REJECTED/UNKNOWN을 유지한다. auth endpoint 404는 DAG NOT_FOUND로 번역하지 않는다. 401 재전송 method/path/body를 실제 가짜 HTTP에서 대조했다. |
| Failure and lifecycle | PASS | 원본 body/URL/cause/suppressed를 안전한 분류로 교체한다. 403은 캐시를 변경하지 않으며 두 번째 401 뒤 발급 억제를 적용한다. I/O 중 provider monitor를 잡지 않고 caller별 마감으로 기다린다. TokenClient/Range의 실제 future와 body 구독 취소, @PreDestroy 자원 정리, provider 종료 시 대기 해제를 확인했다. DB transaction 이동 없음. |
| External and framework contract | PASS (로컬 계약) | 공식 FAB 문서의 POST JSON username/password → 201 access_token을 확인하고 MockWebServer로 검증했다. properties는 origin/HTTPS/loopback/계정 누락을 검사하며 generic SSM 로더가 새 계정 필드를 바인딩한다. 실제 Spring 빈 연결도 통과했다. 실제 운영 FAB/계정/권한 확인은 MAT-253 선행조건이다. |
| Function documentation | PASS | 아래 함수별 KDoc·흐름 설명 확인. `NaraRangeDispatchPort`가 영속 예약한 업무 시도와 동일 identity의 401 인증 복구를 구분하고 전체 15초 및 DAG 404 의미를 직접 소유하도록 정정했다. 타입/시그니처/실행 코드 변경 없음. |
| Maintainability | PASS | 변경 타입 전체를 읽고 HTTP/캐시/시간/요청 책임을 대조했다. 공개 업무 계약은 복제하지 않았고 공용 provider는 한 Spring 빈이다. interface 문구도 승인된 동작과 일치한다. |
| Validation integrity | PASS | 기존 DAG 의미·실패 분류·timeout 상한 기대를 낮추지 않고 합성 토큰 fixture만 전환했다. 실제 HTTP 검증과 기존 Spring Retry 3회 검증을 유지했다. 형식 실패와 코드/검증 성공을 구분해 기록했다. |
| Residual risk | PASS (명시) | 운영 계정·권한·SSM 준비, 실제 Airflow 연결, 독립 test/review, inspect full QC·Wiki 판정은 미수행이다. MAT-253 준비 없이 자동 prod 배포되는 main 병합을 해서는 안 된다. 구현 self-audit의 미해결 FAIL은 없다. |

### 함수별 주석 정책 대조

기준은 `.agents/rules/10_code_comments.md` 전체와 `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit`이다. 아래에서 PASS는 해당 함수의 역할·필요한 입력/반환/실패·기술 정책·흐름 설명을 실제 코드에서 확인한 결과다. Public framework callback의 KDoc은 이 adapter가 소유한다.

| 함수 | 판정과 근거 |
| --- | --- |
| `AirflowRequestDeadline.remainingNanos` | PASS — 나노초 단위·경계 포함 여부 명시. |
| `AirflowRequestDeadline.remainingDuration` | PASS — 만료 시 안전한 일시 실패 의미 명시. |
| `AirflowRequestDeadline.limitedTo` | PASS — 부모 마감 연장 금지 의미 명시. |
| `AirflowRequestDeadline.after` | PASS — 경과 시간 및 주입 시간 원천 의미 명시. |
| `AirflowTokenClient.issue` | PASS — 전체 발급 상한·body 상한·실제 I/O 해제, 발급 순서와 실패 원문 제거 설명. |
| `AirflowTokenClient.classify` | PASS — 잘못된 성공과 transient/거절 상태의 외부 의미 설명. |
| `AirflowTokenClient.parse` | PASS — exp는 캐시 계산 전용, 최대 1시간과 전송 중 만료를 피하는 60초 여유 설명. |
| `AirflowTokenClient.close` | PASS — 소유 발급·HTTP·타이머 종료 설명. |
| `TokenBody.getBody` | PASS — 전체 bounded 응답 완료의 반환 의미 설명. |
| `TokenBody.onSubscribe` | PASS — 구독 입력 및 실패 body 즉시 폐기 설명. |
| `TokenBody.onNext` | PASS — 조각 입력과 복사 전 크기 검사 설명. |
| `TokenBody.onError` | PASS — 원본 오류 폐기 의미 설명. |
| `TokenBody.onComplete` | PASS — 정상 완료 bytes 반환 설명. |
| `TokenBody.cancel` | PASS — 실제 구독과 안전한 실패 종료 설명. |
| `AirflowIssuedToken.toString` | PASS — 비밀값 없는 반환 의미 설명. |
| `AirflowAccessTokenProvider.get` | PASS — caller별 마감·공유 발급 독립성, monitor 밖 발급 흐름 설명. |
| `AirflowAccessTokenProvider.reject` | PASS — 사용한 세대만 무효화, terminal 401과 새 세대 보호 설명. |
| `AirflowAccessTokenProvider.start` | PASS — 등록된 발급과 종료 경합 처리 설명. |
| `AirflowAccessTokenProvider.finish` | PASS — 현재 결과만 반영, 로그인 폭주를 막는 5초 공유, 만료 fallback 금지 설명. |
| `AirflowAccessTokenProvider.close` | PASS — 캐시 중단과 공유 발급·대기자 해제 설명. |
| `AirflowAccessToken.toString` | PASS — 세대만 반환하는 안전한 진단 의미 설명. |
| `AirflowManualCollectionClient.trigger` | N/A (공개 KDoc 반복) — 문서화된 `BidNoticeBaseAmountManualCollectionTriggerPort.trigger`의 업무 계약을 구현한다. 비활성 검사·고정 DAG 제출의 기술 흐름 주석은 유지했다. |
| `AirflowPurchaseItemManualCollectionClient.trigger` | N/A (공개 KDoc 반복) — 기존 구매품목 출력 port의 요청/제출 회차 계약을 구현한다. 기술 흐름 주석으로 설명했다. |
| `AirflowManualRequest.prepareConnection` callback | PASS — method/connection 의미와 redirect 금지 이유 명시. |
| `AirflowManualRequest.submit` | PASS — DAG·재전송 불변 body·기존 transient status의 의미, 두 실패 종류와 401 복구 흐름 설명. |
| `NaraRangeDispatchPort.execute` | PASS — 영속 예약한 업무 시도 입력, 같은 ID/본문의 401 한 번 복구, 인증을 포함한 전체 마감, token 실패와 DAG 404의 결과 의미를 소유 interface에 명시했다. |
| `AirflowRangeCollectionClient.execute` | N/A (공개 KDoc 반복) — 정정한 소유 port의 업무 계약을 구현한다. adapter에는 공유 마감과 401 복구의 기술 흐름만 설명했다. |
| `AirflowRangeCollectionClient.send` | PASS — 동일 identity·남은 시간·실제 I/O 취소 이유 명시. |
| `LimitedBody.onError` | PASS — 원문 대신 안전한 UNKNOWN 변환을 위한 실패 의미 명시. |
| `AirflowProperties.toString` | PASS — 계정/비밀번호/주소 비노출과 반환 의미 설명. init의 origin/loopback 검증 이유도 해당 설정 소유 타입에 둔다. |
| Range `matchOutcome`, `close`, `LimitedBody.getBody/onSubscribe/onNext/onComplete/cancel/armTimeout` | N/A (의미 변경 없음) — 전체 타입을 읽었고 기존 KDoc의 body 대조·256KiB/10초 idle·취소·종료 책임이 그대로 유지됨을 확인했다. |
| TokenClient/Provider/Range 주입 생성자 | PASS — lazy 인증, 공유 빈, 단조 증가 시간 원천을 class/생성자 KDoc으로 설명했다. |

### 적용한 최소 주석 정합성 수정

갱신된 실제 Linear에서 KDoc-only 허용을 확인한 경로: `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/collectionrange/NaraRangeDispatchPort.kt`.

변경은 class와 execute의 KDoc뿐이다. 타입, 파라미터, 반환값과 실행 로직은 변경하지 않았다.

1. class 및 work 설명은 호출자가 영속 예약한 한 업무 전송 시도이며 업무 재시도는 내부에서 하지 않고, 401만 같은 ID·본문으로 한 번 복구한다고 정정했다.
2. 인증 대기·발급·401 복구부터 응답 body 완료까지 전체 15초임을 명시하고 NOT_FOUND는 DAG API의 404에 한정했다.

근거: 총괄의 지속 승인 범위 판단과 실제 Linear allowed_files를 확인했다. 주석 정책에 따라 구현체에 상위 계약을 중복하지 않고 소유 interface의 설명을 정정했다. 실제 diff에서 주석 외 변경이 없음을 확인한다. test workflow로 상태를 전환하거나 독립 검증 완료를 대신 선언하지 않는다.

Wiki 영향 후보는 계획과 동일하다: Backend→Airflow 계정·JWT 수명·교체 운영 계약. 최종 판정과 문서 변경은 inspect가 소유한다.

### 구현 인계 상태

- `airflow-token-core`, `airflow-auth-integration`의 승인된 구현·focused validation을 완료했다. 마지막 guard 아래 증거를 기록하고 `complete step airflow-auth-integration`으로 해당 편집 승인을 만료한다.
- self-audit 필수 항목은 PASS이며, 반복 KDoc 생략과 의미를 바꾸지 않은 함수는 위 표에 N/A 근거를 남겼다. 미해결 FAIL 없음.
- Linear는 In Progress다. 독립 test/review 및 inspect의 full QC·최종 문서 판단·commit/push/PR은 후속 소유 대화가 수행한다. 이 대화는 harness를 test로 전환하지 않는다.

### 외부 계약 추가 확인

- [공식 FAB 토큰 발급 안내](https://airflow.apache.org/docs/apache-airflow-providers-fab/stable/auth-manager/token.html): JSON 계정 발급 및 201 access_token 확인.
- [JDK 21 HttpClient](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpClient.html): 비동기 future와 자원 종료 계약 확인. JDK 취소는 클라이언트 I/O 해제이며 이미 서버에 접수된 DAG의 취소를 뜻하지 않는다.

## 설계에서 고정한 외부 계약 근거

- [FAB 3.6.1 토큰 endpoint](https://github.com/apache/airflow/blob/providers-fab/3.6.1/providers/fab/src/airflow/providers/fab/auth_manager/api_fastapi/routes/login.py)
- [FAB 3.6.1 계정 인증과 DAG 권한](https://github.com/apache/airflow/blob/providers-fab/3.6.1/providers/fab/src/airflow/providers/fab/auth_manager/fab_auth_manager.py)
- [Airflow 3.2.1 DagRun GET/POST](https://github.com/apache/airflow/blob/3.2.1/airflow-core/src/airflow/api_fastapi/core_api/routes/public/dag_run.py)

## 독립 test 결과 (2026-10-06 KST)

**PASS — 미해결 production finding 없음.** 구현자의 테스트 통과 보고를 대체 근거로 사용하지 않고 이 test 대화에서 직접 실행했다. 서로 다른 지정 대상 **172개**, 자동 포함되는 ArchitectureTest **19개**가 통과했다. 분할 실행 결과의 합계이며 마지막 한 명령으로 전체 191개를 실행했다고 주장하지 않는다.

### 변경한 파일

- 신규 `AirflowTransportCancellationTest.kt`: 6개. 실제 loopback socket의 EOF/reset으로 토큰 3초·16KiB 초과·종료와 범위 10초 idle·15초 전체·256KiB 초과의 연결 취소를 검증한다. 테스트 소유 socket/executor도 종료한다.
- 신규 `AirflowAuthIndependentTest.kt`: parameterized case 포함 10개. 실제 Spring 빈 공유·lazy 발급·종료 자원, AOP retry+401+409, 두 번째 401의 종료·비밀값 비노출, POST/GET 마감 후 추가 I/O 금지, range redirect 차단을 검증한다.
- 기존 신규 파일 `AirflowAccessTokenProviderTest.kt`: 3개 추가. 발급 함수가 대기해도 monitor를 점유하지 않는지, interrupted waiter가 발급 소유자를 취소하지 않는지, 동시 실패와 정확한 monotonic 5초 경계를 검증한다.
- `AirflowRangeCollectionClientTest.kt`: 기존 전체 deadline 테스트의 시간 경합 fixture 1건 수정.
- 이 계획에 독립 matrix와 결과 기록. 제품 코드와 설정은 독립 test 시작 시점의 8개 변경 파일 SHA-256과 일치한다. `NaraRangeDispatchPort.kt`는 KDoc 제거 후 HEAD와 동일하다.

### 실행 증거

모두 현재 checkout root의 gradle-safe를 사용했고 공통 잠금을 우회하거나 다른 작업의 process/container를 종료하지 않았다. 각 Gradle 명령에는 `-Pkotlin.daemon.jvmargs=-Xmx4g`를 적용했다.

| 실행 | 결과 |
| --- | --- |
| `test --tests '*AirflowTransportCancellationTest'` | 6개 PASS, BUILD SUCCESSFUL. |
| `test --tests '*AirflowAuthIndependentTest' --tests '*AirflowAccessTokenProviderTest' --tests '*AirflowRequestDeadlineTest'` | 지정 21개 PASS (10+9+2), BUILD SUCCESSFUL. |
| token + Linear 필수 integration 7개 대상 최초 회귀 | 지정 145개 중 기존 deadline 테스트 1개 실패, 나머지와 Architecture 19개 통과. 아래 테스트 결함으로 분류했다. |
| `test --tests '*AirflowRangeCollectionClientTest.authentication and 401 recovery consume one total fifteen second deadline*'` | 수정한 재현 1개 PASS, BUILD SUCCESSFUL. |
| token + cancellation + Linear integration 7개 대상 최종 회귀 | XML 기준 지정 151개 및 Architecture 19개, 실패/오류/skip 0. 명령 전체는 신규 테스트 형식 문제로 FAILED였고 동작 테스트는 모두 PASS. |
| `ktlintCheck test --tests '*AirflowAuthIndependentTest'` | 형식 수정 최종 상태에서 지정 10개 + Architecture 19개 PASS, 전체 ktlintCheck PASS, BUILD SUCCESSFUL (50s). |
| `git diff --check`, workflow check, production hash/KDoc-only 비교 | PASS. |

최종 회귀 명령:

```bash
.agents/bin/gradle-safe ktlintCheck test \
  --tests '*AirflowTokenClientTest' --tests '*AirflowTransportCancellationTest' \
  --tests '*AirflowManualCollectionClientTest' --tests '*AirflowRangeCollectionClientTest' \
  --tests '*PropertiesBindingTest' --tests '*RuntimeBindingSafetyTest' \
  --tests '*RuntimeSideEffectBoundaryTest' --tests '*RuntimeParameterStoreConfigDataTest' \
  --tests '*NaraRangeCollectionRequestServiceTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

### 실패 분류와 QA 판정

- **테스트 결함 / 수정 완료:** 최초 회귀의 `authentication and 401 recovery consume one total fifteen second deadline`은 UNKNOWN·14~18초는 통과했으나 요청 수가 `expected 3, actual 2`였다. 401 응답이 전체 마감까지 도착하지 않으면 재인증 자체를 시작하지 않는 것도 승인 계약에 맞다. 기존 fixture는 재인증 시작이 마감과 경합했다. 초기 인증 1초 + 401 body 4초 + 재인증 1초 뒤 마지막 DAG body를 지속 지연시키도록 바꾸어, 네 요청·토큰 교체를 실제 확인하고 전체 15초에서 중단하는 의미를 보존했다. 단독 재현 및 전체 관련 회귀를 통과했다. 요청 수 assertion을 완화하거나 제품을 바꾸지 않았다.
- **환경 / 해결:** 최초 Gradle은 sandbox의 wrapper 캐시 접근 제한으로 테스트 시작 전 실패했다. 동일 gradle-safe 명령에 필요한 실행 권한을 적용해 검증했다.
- **형식 / 해결:** 새 테스트 두 파일의 줄바꿈과 긴 JWT fixture 표현을 수정했다. 최종 ktlintCheck PASS. 제품 formatter나 일괄 format은 실행하지 않았다.
- **qa-test-reviewer / PASS:** SUT는 실제 provider/HTTP client/Spring proxy다. 가짜 boundary만 사용한다. socket EOF/reset은 실제 취소 근거이고 단순 반환 시간 assertion으로 대체하지 않았다. canonical ID/body/auth header/status/count, cause/suppressed 및 출력 sentinel 부재를 확인했다. Clock과 monotonic 시계를 분리하고 exact boundary는 가짜 시간으로 검증했다.
- **N/A:** 업무 DB·transaction 변경이 없으므로 신규 persistence 테스트 없음. API/application port 타입·시그니처·업무 attempt/retry 변경 없음.

### 후속 인계와 미검증 범위

- test matrix의 P0/P1 위험은 PASS이며 독립 review로 인계 가능하다. 하네스 상태는 test, Linear는 기존 In Progress를 유지한다. 다른 대화에 메시지를 보내지 않았다.
- 전체 `clean build jacocoTestCoverageVerification`은 총괄 inspect에서 한 번 수행한다. 이번 focused 실행의 자동 jacoco report는 전체 커버리지 QC 통과를 뜻하지 않는다.
- 실제 Airflow 배포 버전·실계정 권한·SSM 운영 준비·실수집은 확인하지 않았다. MAT-253 및 승인된 운영 검증의 책임이다. loopback 합성 fixture만 사용했고 VM/AWS/업무 DB/운영 배포, commit/push/PR, 장기 문서는 변경하지 않았다.
