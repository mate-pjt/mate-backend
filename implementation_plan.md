---
status: approved
readiness: ready
active_track: MAT-271-airflow-http-timeouts
linear_issue: MAT-271
repository: mate-backend
parent_issue: none
---

# MAT-271 — Airflow 토큰 발급을 연결·읽기 타임아웃으로 단순화

## 1. 승인 근거와 실행 경계

2026-10-13 KST에 총괄이 전달한 사용자 승인:

> 전체 3초 제한은 없애고, 공공데이터처럼 HTTP 클라이언트의 연결·읽기 타임아웃으로 처리하자. 그렇게 수정하고 테스트랑 리뷰까지 진행해줘. 운영 적용은 아직 하지 말고.

기능 범위 안의 설계·구현·테스트·리뷰와 별도 workflow 대화 전달은 일괄 승인되어 있다. 새 정책, 새 의존성, 권한 또는 다른 기능 확장은 이 승인에 포함되지 않는다. 총괄은 2026-10-13 KST에 계획 전체와 handoff를 검토하고 최신 사용자 승인 범위 안의 계획으로 채택했다. 이에 같은 design 상태에서 metadata를 `status: approved`, `readiness: ready`로 갱신하고 `.agents/bin/workflow approve plan`을 기록한다. 별도 implement 대화 시작은 총괄이 담당한다. 이미 승인된 방향을 사용자에게 다시 묻는 gate는 만들지 않는다.

- 작업 checkout: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat271`
- branch: `codex/MAT-271-airflow-http-timeouts`
- 시작 HEAD와 로컬 origin/dev: `2badb92f23279e1e6d159589653a926536ea2f73`; 원격 최신 확인은 총괄 전달 근거이며 이 대화에서는 fetch하지 않았다.
- 시작 working tree는 clean. base에 있던 MAT-267 계획은 이번 issue-specific 계획으로 교체한다.
- 실제 Linear MAT-271을 읽음: In Progress, parent 없음, related MAT-252/MAT-270, blocking dependency 없음. 관련 이슈를 parent로 추정하지 않는다.
- 현재 설계 대화는 `implementation_plan.md`만 수정한다. 제품 수정·Gradle·Linear 쓰기·commit·push·PR·운영·SSM·VM 변경은 수행하지 않는다.
- **자원 조정:** 총괄의 Infra 실이미지 테스트가 진행 중이다. 이후 implement/test/review/inspect도 첫 Gradle 실행 전 총괄의 명시적 자원 release 확인이 필요하다. release 이후에도 모든 Gradle은 이 checkout root의 `.agents/bin/gradle-safe`로만 실행한다. lock이 비었다는 사실만으로 release를 추정하지 않는다.
- primary와 MAT-270/MAT-265 dirty checkout은 읽기·변경·정리 대상이 아니다. MAT-270의 full QC 5,579건/1실패/4skip 기록은 이번 checkout의 실행 근거가 아니다.

직접 수행한 준비: 정확한 checkout의 AGENTS, design launcher/workflow, refresh-rules/check, 필수 `design-first-gate`, `backend-architect`, `grill-me`, `api-design-principles`, `security-auditor`, `to-issues` 읽기. Mate architecture/layer/exception/infra/API/testing/comment 규칙과 mate-docs router에서 선택한 `docs/runtime/collection/overview.md`의 수집 경계를 대조했다. 코드로 확인 가능한 사항은 추가 사용자 선택 없이 조사했다.

## 2. 실제 Linear 계약 대조

범위 원천은 [MAT-271](https://linear.app/mate-pjt/issue/MAT-271)이다. 아래는 읽은 계약과 설계의 대응이며 별도의 기능 범위 원천을 만들지 않는다. Linear에는 기능·진행 요약만, 구체 경로와 명령은 이 로컬 계획에만 기록한다.

| Linear 항목 | 대조와 설계 위치 |
| --- | --- |
| goal | 토큰의 전체 3초를 제거하고 기존 연결·읽기 설정 사용 → §3–6 |
| done_when | 진행 중인 응답 허용, 정체 시 안전한 일시 실패, 공유·캐시·갱신·정리·비노출 유지 → §4–7, §10 |
| non_goals | 운영·설정값·권한·수집 실행·연결·읽기 타임아웃 무제한화·검증 이미지·coverage 변경 제외 → §1, §8 |
| allowed_files / validation | 토큰 HTTP·공유 대기·수동 연결과 관련 회귀 테스트/계획 → §9–11의 정확한 목록 |
| risk_checks | 별도 필드는 없으며 done_when/validation의 정체·3초 초과·동시성·취소·갱신·비노출을 matrix로 구체화 → §10 |
| dependency | 코드·배포·schema 선행 이슈 없음. Infra 자원 release만 실행 조정 조건 |

한 Backend slice로 토큰 발급과 두 종류 caller를 함께 바꾼다. HTTP만 바꾸고 provider/manual의 3초를 남기는 별도 PR로 나누면 사용자 결과가 완성되지 않는다. API/DB 전환 없이 독립 merge/test/review/revert 가능하다.

## 3. 현재 코드에서 확인한 원인과 기존 설정

| 위치 | 현재 동작 | 변경 판단 |
| --- | --- | --- |
| `AirflowTokenClient` | JDK HttpClient connect 3초 고정, caller deadline을 3초로 축소, request timeout·scheduler·완료 후 deadline 검사·custom BodySubscriber | 토큰 전체 제한 전부 제거. 설정 기반 HTTP 클라이언트로 단순화 |
| `AirflowAccessTokenProvider` | 첫 caller 마감과 3초 중 짧은 값이 Pending의 발급 마감. finish도 그 마감 검사 | 발급 수명과 caller 대기를 분리. 첫 caller가 공유 발급 시간을 정하지 않음 |
| `AirflowManualRequest` | 최초와 401 뒤 각각 `tokens.get(after(3s))` | 두 경로 모두 caller 전체 마감 없이 HTTP 제한에 따라 발급 대기 |
| `AirflowRangeCollectionClient` | 인증부터 401 복구·DAG body까지 전체 15초, DAG body read-idle 10초, body 256KiB, connect 3초 | 별개 업무 계약. production 파일 변경 없음 |
| `AirflowRequestDeadline` | range 전체 시간과 실패 억제에 필요한 단조 시간 계산; `limitedTo`는 토큰 제한에만 쓰임 | 불필요해진 `limitedTo`만 제거. range/5초 계산 유지 |

`mate-api/src/main/resources/config/application-api.yml:150–158`의 저장소 기본값은 연결 `${MATE_AIRFLOW_CONNECT_TIMEOUT:3s}`, 읽기 `${MATE_AIRFLOW_READ_TIMEOUT:10s}`, outer retry delay `${MATE_AIRFLOW_RETRY_DELAY:500}`다. `AirflowProperties`에 connectTimeout/readTimeout이 이미 있다. dev의 enabled=false/prod의 enabled=true 구분을 유지한다. 운영 실제값이나 비밀 store는 조회하지 않았다.

공공데이터의 `PublicProcurementStatisticsHttpConfiguration`은 Spring RestClient + SimpleClientHttpRequestFactory에 connect/read 설정을 전달한다. 이번 요구의 공통점은 **HTTP 통신 단계의 제한을 클라이언트가 처리**한다는 것이다. 토큰의 공유 취소·실제 소켓 종료·실패 body 미수신 계약을 위해 아래 기존 Apache 구현을 사용한다.

## 4. 라이브러리·runtime 결정과 timeout 의미

### 4.1 결정

**이미 존재하는 Apache HttpClient 5 classic을 직접 사용하고, HTTP blocking 작업을 이 빈이 소유한 JDK 21 virtual-thread executor에서 실행한다.** 새 dependency/config key/공유 HTTP framework는 추가하지 않는다. 기존 `CompletableFuture<AirflowIssuedToken>` 반환 계약은 유지한다.

확인 근거:

- `mate-api/build.gradle.kts`의 production `software.amazon.awssdk:apache5-client`, AWS BOM 2.49.6.
- 캐시의 `apache5-client-2.49.6.pom`은 `org.apache.httpcomponents.client5:httpclient5`와 `org.apache.httpcomponents.core5:httpcore5`를 compile dependency로 선언한다.
- 현재 사용 중인 Spring Boot 4.0.6 BOM은 각각 5.5.2와 5.3.6을 관리하며 해당 jar/source jar가 로컬에 존재한다. Gradle dependency resolution 실행은 아직 하지 않았다.
- 따라서 `build.gradle.kts` 수정은 필요하지 않다. 후속 compile에서 실제 classpath가 이 근거와 다르면 임의 의존성 추가를 하지 말고 총괄에 정확한 차이를 보고한다. 명시적인 직접 선언을 선택하더라도 차이는 version 없는 `implementation("org.apache.httpcomponents.client5:httpclient5")` 한 줄이며 현재 계획에는 포함하지 않는다.

`HttpClient.newBuilder()`를 유지하며 read-idle scheduler를 새로 직접 만드는 안은 사용자 요구의 단순화 이점이 작다. SimpleClientHttpRequestFactory는 일반 요청에는 맞지만 여기서는 future 취소를 구체 request/socket까지 연결하는 수단이 필요하다. Apache async로 다시 custom subscriber를 만드는 것도 필요 없다.

### 4.2 실제 HTTP 설정

토큰 전용 `CloseableHttpClient`와 전용 connection manager를 소유한다. SES나 다른 외부 API의 client/connection pool을 공유하거나 닫지 않는다. classic HTTP/1.1을 사용한다.

| 단계 | 적용값과 의미 |
| --- | --- |
| connection manager에서 연결 획득 | RequestConfig.connectionRequestTimeout = connectTimeout; library의 기본 3분 대기를 남기지 않음 |
| TCP 연결 | ConnectionConfig.connectTimeout = connectTimeout |
| TLS handshake | TlsConfig.handshakeTimeout = connectTimeout; 일반 trust/hostname 검증 그대로 |
| socket 읽기 기본값 | SocketConfig.soTimeout 및 ConnectionConfig.socketTimeout = readTimeout |
| 헤더와 성공 body 읽기 | RequestConfig.responseTimeout = readTimeout; classic에서는 실제 socket SO_TIMEOUT에 적용 |
| 토큰 전체 경과시간 | 별도 제한 없음. request/future에 3/10/15초 전체 deadline을 다시 만들지 않음 |

readTimeout은 각 blocking socket read에서 다음 데이터가 오지 않는 정체를 제한한다. 응답 전체 완료 시간이 아니다. 데이터가 계속 오면 전체 3초나 readTimeout 길이를 넘겨도 성공할 수 있다. body 최대 크기는 그대로 적용한다. Apache 5.5.2 `InternalExecRuntime.execute`가 responseTimeout을 endpoint socket timeout에 설정하는 것을 source에서 확인했다.

DNS 해석은 OS/JDK resolver에 의존하고 TCP connect timeout을 DNS까지 포함한 전체 wall-clock 보장으로 표현하지 않는다. 이번 범위에서 별도 DNS resolver/타이머/전체 토큰 deadline을 도입하지 않는다. 작은 인증 request write에도 별도 전체 예산이나 재시도 정책을 추가하지 않는다.

설정 검증은 `AirflowProperties`에서 enabled 여부와 무관하게 수행한다. 두 Duration을 **1ms 이상, Int.MAX_VALUE ms 이하**로 먼저 비교하고 나서 밀리초로 변환한다. 0·음수·1ms 미만·overflow 범위는 안전한 고정 메시지로 거절한다. 중간 fractional ms는 기존 SimpleClientHttpRequestFactory와 같은 밀리초 절삭을 사용하되 0이 되지 않는다. 이는 socket API와 기존 manual factory에서 유한한 양수로 표현 가능한 범위이며 새로운 업무 최대 10/15/30초 정책이 아니다. connect≤read 조건도 추가하지 않는다.

자동 redirect, automatic HTTP retry, cookie 저장, 자동 HTTP 인증, content compression/자동 protocol upgrade를 끈다. 토큰 로그인은 정확히 한 번의 POST이고 기존 outer retry와 401 복구만 재시도를 결정한다. 실패 body를 consume하려고 자동 response handler를 쓰지 않는다.

### 4.3 라이브러리 근거

공식 [RequestConfig 문서](https://hc.apache.org/httpcomponents-client-5.6.x/current/httpclient5/apidocs/org/apache/hc/client5/http/config/RequestConfig.Builder.html)는 responseTimeout이 deadline이 아니며 classic request cancellation이 underlying connection을 끊는다고 설명한다. 웹 문서의 current URL은 5.6으로 이동하므로 **현재 BOM의 5.5.2 source jar로 같은 동작을 대조**했다.

- `InternalExecRuntime.execute`: responseTimeout → `endpoint.setSocketTimeout`.
- `HttpUriRequestBase.cancel/setDependency`: cancel-before-attach도 뒤늦게 연결된 dependency를 취소.
- `InternalExecRuntime.cancel/discardEndpoint`: `endpoint.close(CloseMode.IMMEDIATE)`와 manager release.
- `DefaultHttpClientConnectionOperator`: socket을 connection에 bind한 뒤 connect timeout을 전달, TLS에는 handshake timeout을 적용.

이 source 확인은 실행 검증을 대신하지 않는다. §10의 실제 loopback socket EOF/reset 관찰이 완료 조건이다.

## 5. 토큰 HTTP와 자원 수명 계약

예정 내부 호출 형태는 `AirflowTokenClient.issue(): CompletableFuture<AirflowIssuedToken>`다. caller deadline 인자를 없애 발급 전체 제한의 재유입을 막는다. main 생성자는 AirflowProperties와 Clock을 받아 같은 검증된 설정을 사용한다. 테스트용 constructor가 필요해도 같은 제한과 HTTP 설정 경로를 우회하지 않는다.

1. enabled/closed를 검사하고 개별 request, 결과 future, worker handle의 소유 상태를 등록한다. 비활성은 REJECTED, closed는 TRANSIENT이며 HTTP를 시작하지 않는다.
2. virtual-thread 작업을 제출해 caller thread에서 HTTP가 동기 실행되지 않도록 한다. 실제 서비스 경로는 singleton provider의 single-flight 때문에 발급 하나만 실행된다. virtual-thread-per-task executor에는 별도 대기 큐나 새로운 admission 정책을 만들지 않는다.
3. 같은 origin의 `/auth/token`에 `{username,password}` JSON을 한 번 POST한다. Bearer/basic 인증을 덧붙이지 않는다.
4. HTTP 201만 body를 읽는다. bounded stream loop로 최대 16,384 bytes를 보관하며, 다음 1byte로 초과를 확인하면 저장하지 않고 즉시 중단한다. `readAllBytes`/무제한 `EntityUtils.toByteArray`를 사용하지 않는다. Content-Length 누락/거짓/chunked에도 수신 bytes 기준이다.
5. 201 이외에는 상태를 먼저 분류하고 request를 abort하여 끝없는 실패 body를 drain하지 않는다. parse나 close 실패가 이미 결정한 HTTP 실패 분류를 덮지 않게 한다.
6. 정상 body는 기존 JWT 구문·exp 검증에 전달한다. 일시 실패는 원문 없는 AirflowAuthException으로 변환한다. 성공·실패의 결과 전달 전에 해당 작업의 response 정리를 완료한다.
7. worker의 finally에서 response/stream 및 등록된 요청을 정리한다. 크기 초과·I/O 실패·취소 경로에서는 `request.cancel()`로 먼저 socket을 끊고 close가 남은 body를 drain하지 않게 한다. cancellation/cleanup 오류가 원문 cause/suppressed로 새어 나오지 않는다.

취소·종료는 future 상태 변경만으로 끝나면 안 된다.

- `issue()` 결과 future를 취소하면 해당 Apache request cancel과 worker cancel(true)까지 연결한다. `CompletableFuture.supplyAsync`의 future cancel이 thread를 중단한다고 가정하지 않는다.
- HTTP 시작 전/등록 중/worker handle 할당 전후의 취소 race에서도 뒤늦게 등록된 request·worker를 즉시 취소한다. 빠른 정상 완료와 worker 할당 race에서 성공 작업을 자기 자신에게 interrupt하지 않도록 한다.
- client.close는 closed를 먼저 표시하고 소유한 활성 발급을 취소한 다음 HTTP manager/client를 즉시 닫고 executor.shutdownNow로 끝낸다. 진행 요청을 무한히 기다리는 executor.close를 사용하지 않는다. 반복 close는 안전하고 이후 issue는 새 I/O를 시작하지 않는다.
- provider.close는 공유 결과를 안전한 TRANSIENT로 해제하고 소유한 issue future를 cancel한다. 두 Spring bean의 종료 순서에 기대지 않는다. 후발 callback은 캐시를 다시 채우지 못한다.
- 정상 완료한 연결은 client 소유 pool에서 재사용 가능하지만 실패·취소·닫힘의 활성 socket은 실제 종료되어야 한다.

## 6. 공유 발급과 caller 대기 분리

예정 provider issuer 타입은 `() -> CompletableFuture<AirflowIssuedToken>`이다. `Pending`은 generation/result/issuance만 소유하며 deadline은 없다. `finish`에서 발급 경과시간을 검사하지 않는다.

공개하지 않는 adapter 내부 API는 `get()`와 `get(deadline)` 또는 같은 의미의 `get(deadline: AirflowRequestDeadline? = null)`로 표현한다.

- `get()`은 HTTP client가 끝내는 발급을 기다린다. manual 최초와 401 갱신은 이 경로를 사용한다. `Long.MAX_VALUE` 등의 가짜 deadline은 만들지 않는다.
- `get(deadline)`은 range의 기존 15초 마감까지 자기 대기만 제한한다. 만료된 caller는 캐시 반환/새 발급 이전에도 실패하고, 기다린 뒤에도 마감을 다시 확인한다.
- 먼저 들어온 짧은 caller도 발급 시간을 소유하지 않는다. 짧은 owner가 떠나더라도 긴 waiter는 같은 발급 결과를 받을 수 있다.
- caller timeout/interrupt는 공유 future를 cancel하지 않고 blocked 상태도 만들지 않는다. interrupt flag를 복구한다. provider가 시작한 발급은 모든 waiter가 떠나도 HTTP 완료/정체 timeout/provider close까지 소유하며, 다음 caller는 그 Pending에 참여할 수 있다. 별도 waiter 참조 계수·마지막 waiter 취소 정책은 추가하지 않는다.
- 만료된 caller에게 결과를 주지 않는 것과 유효한 토큰을 cache에 저장하는 것은 분리한다. 첫 caller 마감 후에 도착했어도 유효한 발급은 캐시될 수 있다. JWT 자체가 cacheUntil에 도달했으면 저장/반환하지 않는다.
- shared issuance의 실제 실패만 기존 TRANSIENT/REJECTED 분류로 5초 동안 억제한다. 5초는 단조 시간, JWT 캐시는 주입 Clock을 사용한다.
- cached token, generation 비교, 늦은 이전 세대 401 무시, 두 번째 401의 현재 세대 REJECTED 억제는 유지한다. I/O는 provider monitor 밖에서 시작한다.

수동 요청 두 종류는 최초/갱신의 숨은 `after(3s)`만 제거한다. RestClient의 DAG connect/read timeout, maxAttempts=3/backoff, DAG별 408 차이, 409 멱등 성공, 동일 DAG ID/body로 한 번만 401 복구는 유지한다.

range는 기존 `get(deadline)`을 계속 호출한다. 15초 뒤에는 UNKNOWN으로 돌아오고 DAG 또는 refresh의 새 I/O를 시작하지 않는다. 이미 공유 중인 토큰 발급은 다른 caller를 위해 계속될 수 있지만 range의 호출 완료 시간을 연장하지 않는다. DAG HTTP 자체의 15초/idle10초/256KiB 취소 계약은 그대로다.

## 7. 보존할 HTTP·인증·보안 계약

| 항목 | 유지 계약 |
| --- | --- |
| origin | 기존 HTTPS 검증, userinfo/query/fragment/path 금지; plain HTTP는 literal loopback/localhost만 허용; redirect 미추적 |
| 성공 | POST `/auth/token`, 201, JSON access_token 문자열, JWT 3파트/base64url/정수 exp 검사 |
| cacheUntil | min(exp, 수신 시각+1시간)−60초; now와 같거나 이전이면 실패 |
| token 실패 분류 | 201 malformed/oversize/invalid exp/transport 오류=TRANSIENT; 201 아닌 2xx·408·429·5xx=TRANSIENT; redirect·일반4xx 등 그 밖의 상태=REJECTED |
| 실패 body | 파싱·기록하지 않고 종료. header 이후 느리거나 끝없는 body가 HTTP 분류를 바꾸지 않음 |
| 보호 값 | 주소·계정·비밀번호·JWT·원문 response·원본 cause/suppressed가 상위 로그/예외/모델 toString에 노출되지 않음 |
| 기존 업무 계약 | single-flight/cache/generation/401 한 번/5초 억제, manual retry와 port exception, range outcome 불변 |
| API/DB | public endpoint/DTO/CommonResponse/port/domain/DB/schema/transaction 변경 없음 |

기존 logback은 dev root INFO, prod root WARN이며 Apache wire/header DEBUG를 활성화하지 않는다. 로그 설정 변경이나 HTTP wire logger 활성화는 하지 않는다. 테스트는 합성 sentinel로 app error chain과 현재 logging 구성의 비노출을 확인한다. 내부 HTTP 객체 전체를 로그에 출력하지 않는다.

새로 만들거나 의미가 바뀐 production 함수마다 `.agents/rules/10_code_comments.md`의 함수 계약·규칙 소유·flow·audit을 적용한다. token 단계 제한과 caller 대기, cancel의 소유권을 실제 집행 위치에 한국어로 남기고 오래된 “각 토큰 발급 3초” 주석을 제거한다.

## 8. 범위 밖과 rollback

- 운영 설정/secret·SSM·VM·배포 확인 프로그램·수집 실행은 제외한다.
- timeout 기본값과 range production 정책, 수동 업무 retry, authorization, API/DB 계약은 바꾸지 않는다.
- 새 라이브러리, 새 설정, 공용 HTTP 추상화, per-caller 정책, coverage 예외 추가는 없다.
- 기존 인증 slice를 제거하거나 MAT-270/265와 합치지 않는다.
- rollback은 이 branch의 코드·테스트 변경 revert만으로 가능하다. 설정/DB/다른 repository의 전환 순서가 없다. rollback하면 토큰 전체3초라는 이전 동작으로 되돌아간다.
- 장기 문서 최종 판정은 inspect 소유다. 현재 읽은 collection overview의 공유 경계는 변하지 않아 기본 NOT_REQUIRED 후보이며, inspect가 실제 최종 diff로 확인한다.

## 9. 최소 allowed_files — 정확한 경로

현재 design 편집 허용은 1번뿐이다. 2번 이후는 총괄 채택 뒤 implement/test/review의 승인 label과 guard를 거친 변경 목록이다. 목록 밖 경로가 필요하면 이유와 차이를 총괄에 먼저 제시한다.

| 번호 | repository-relative 경로 | 변경 이유 |
| --- | --- | --- |
| 1 | `implementation_plan.md` | MAT-271 계획과 이후 검증·audit 근거 |
| 2 | `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowTokenClient.kt` | 기존 Apache HTTP, read timeout, bounded body, 실제 취소·close |
| 3 | `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowAccessTokenProvider.kt` | 발급 deadline 제거, caller 대기 분리 |
| 4 | `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowManualCollectionClient.kt` | 최초/401 갱신의 전체3초 제거 |
| 5 | `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowRequestDeadline.kt` | 토큰만 쓰던 limitedTo 제거, 나머지 계산 불변 |
| 6 | `mate-api/src/main/java/kr/co/mate/mate_api/global/config/properties/AirflowProperties.kt` | connect/read의 유효한 유한 밀리초 범위 검증 |
| 7 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowTokenClientTest.kt` | 새 HTTP 계약과 경계·오류·비노출 |
| 8 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowAccessTokenProviderTest.kt` | 짧은 owner/다른 waiter 격리·cache 수명·종료 |
| 9 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowManualCollectionClientTest.kt` | 두 수동 caller의 3초 초과 발급·401, 공유 fixture 설정 명시 |
| 10 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowRangeCollectionClientTest.kt` | 토큰 지연 fixture가 실제 readTimeout을 지키도록 조정, range15초 유지 |
| 11 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowAuthIndependentTest.kt` | issuer 인자 변경, 세 caller·401·마감·Spring close 회귀 |
| 12 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowTransportCancellationTest.kt` | 토큰 read timeout·취소·close의 실제 peer 종료, range 기존 증거 유지 |
| 13 | `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowRequestDeadlineTest.kt` | 없어진 limitedTo 테스트 정리; exact15초·wrap 검증 유지 |
| 14 | `mate-api/src/test/java/kr/co/mate/mate_api/global/config/PropertiesBindingTest.kt` | timeout 값 검증과 기존 origin/비노출 binding 유지 |

production 5파일 + 기존 test 8파일 + plan 1파일. `AirflowRangeCollectionClient.kt`, build/dependency 파일, application*.yml, logging, harness는 allowed_files에 포함하지 않는다.

## 10. 독립 test matrix 초안

test 대화가 승인 계약과 실제 diff를 독립적으로 읽고 이 matrix를 검산·보완한다. 구현자의 “완료” 설명이나 단순 stopwatch 허용치 완화를 정답으로 삼지 않는다. fixture와 기대 결과는 동일 구현 표현을 복제하지 않는다.

| ID | 입력·상황 | 관찰해야 하는 결과 |
| --- | --- | --- |
| T01 | 설정 readTimeout이 충분한 정상 201을 3초 넘게 지연 후 완료 | 실제 성공·유효 token·단일 POST. 기존 3초 실패 테스트를 이 계약으로 교체 |
| T02 | 전체가 3초와 설정 readTimeout 모두 넘지만 각 chunk 간격은 readTimeout보다 짧은 정상 JSON | 끝까지 성공. 전체 deadline으로 잘못 대체하면 실패하도록 구성 |
| T03 | 연결 후 response header 없음 / 201 header 뒤 body 없음 / 일부 body 뒤 정체 | 각각 설정 readTimeout의 일시 실패; 임의3초가 아니라 서로 다른 짧은 설정값에 반응; peer EOF/reset 확인 |
| T04 | loopback 연결 거절 및 연결 수립 중 TLS handshake 정체 | TRANSIENT, 설정 connectTimeout 근거와 socket 정리. 거절 테스트를 connect timeout의 증거로 부풀리지 않음 |
| T05 | TCP connect timeout 전달 | 로컬 fixture에서 결정적 blackhole이 어렵다면 좁은 test socket/connection-operator seam으로 timeout 인자 전달과 SocketTimeoutException 안전 변환을 검증하고 T04 실제 TLS/socket 증거와 함께 제시. 공인 unroutable IP나 firewall 권한에 의존하지 않음 |
| T06 | 정확히16KiB/16KiB+1, 종료하지 않는 oversized stream, chunked/Content-Length 미지정 | 경계까지 허용, 초과 즉시 TRANSIENT 및 peer 종료; 응답 끝까지 읽거나 무제한 materialize하지 않음 |
| T07 | 201 malformed/JWT exp 경계·큰 exp·누락·문자열·실수; 201 외2xx/408/429/5xx/4xx/3xx | 기존 분류와 exp 계산 유지. 실패 body가 무한/정체여도 header 상태로 즉시 분류 |
| T08 | credential redirect Location을 별도 loopback server로 지정 | 두 번째 server 요청0, origin 요청1; secret/body/Authorization 미전송 |
| T09 | 긴 owner+짧은 waiter, **짧은 owner+긴 waiter**, 둘 이상의 manual/range 동시 caller | 발급1회/동일 generation; 짧은 caller만 실패하고 다른 caller 성공; 실제 HTTP도 함께 검증 |
| T10 | caller timeout/interrupt 후 발급 정상 완료, 모든 기존 waiter가 떠난 뒤 새 caller 참여 | 발급 유지·late valid cache 재사용·불필요한5초 억제 없음; interrupt flag 복원 |
| T11 | shared transport 실패와 invalid/expired issued token, 5초 직전/정확경계, wall clock 이동 | 실패 분류 공유, 만료 token 사용 금지, 단조5초 억제, 정확경계 새 발급 |
| T12 | cacheUntil 직전/정확경계, 연속 갱신과 이전 generation 늦은401 | 재사용/갱신 경계와 새 세대 보호 유지 |
| T13 | 두 수동 DAG 모두 최초 토큰 >3초, 401 뒤 갱신 토큰 >3초 | 숨은 after3초 없음; 같은 method/path/idempotent body 유지, 401은 한 번만 복구 |
| T14 | 401 두 번/403/409/408/429/5xx와 outer retry | 기존 terminal401 억제·DAG별 분류·maxAttempts/body 유지; Apache 내부 retry로 POST 횟수가 증가하지 않음 |
| T15 | range의 토큰 대기·401 갱신이 최초 마감을 소진, 정확15초 뒤 callback 도착 | UNKNOWN, 마감 뒤 DAG/refresh 새 요청 없음; 다른 manual 대기자는 성공 가능 |
| T16 | 기존 range body idle10초·continuous15초·256KiB와 취소 | 기존 socket 종료/전체15초 증거 보존. production range 변경0 |
| T17 | issue future 직접 cancel, provider.close, client.close, Spring context close | 활성 peer EOF/reset, worker 종료, 대기자 해제, 등록 누수 없음, 반복close 및 close 이후 새 HTTP0 |
| T18 | cancel/close가 worker 제출/HTTP 시작/handle 등록/정상완료와 경쟁 | 뒤늦은 I/O·late cache 없음, 성공을 cancel로 덮지 않음, 소유하지 않은 client 종료 없음. latch로 의도한 순서 제어 |
| T19 | enabled=false, 빈 계정 허용, invalid origin/누락 credential, timeout0·음수·1ms미만·Int 초과·Duration 대값 | 비활성 HTTP0; 기존 인증 설정 검증 유지; timeout은 둘 다 fail fast·안전 메시지, 1ms/Int.MAX ms 유효 경계 |
| T20 | synthetic secret sentinel을 body·token·exception cause/suppressed에 삽입 | 외부 error chain/toString/현재 logging 구성에 비밀값 없음, 원본 exception 재전달 없음 |

시간 검증 원칙:

- 실제 >3초 성공은 최소한 token 경계와 두 manual 최초/401 경로에서 확인한다. 불필요한 장시간 반복은 줄이되 계약을 provider fake만으로 대신하지 않는다.
- T02는 예를 들어 readTimeout 1초, 각 조각 <1초, 전체 >3초로 설계하되 CI 지연 여유를 충분히 둔다. 누적 시간이 readTimeout을 넘는다는 사실도 assertion으로 남긴다.
- 소켓 종료 assertion은 fixture.close가 socket을 닫기 **전에** peer의 EOF/reset을 확인한다. future 완료 여부만으로 자원 정리를 통과시키지 않는다.
- `AirflowAuthFixture`의 현재 readTimeout=1초와 token body delay=1초가 맞닿아 있다. 정상 지연 시험은 설정을 명시적으로 주입해 여유를 만들고 정체 시험은 별도 fixture로 분리한다. range15초 assertion을 느슨하게 바꾸지 않는다.
- 기존 provider의 “expired issuance cannot populate cache”는 caller 마감과 JWT 수명을 혼합한다. caller 만료 뒤 valid 발급은 cache 가능하다는 새 계약과 **JWT 자체 만료는 cache 불가**를 각각 검증한다.
- connector 단계(T05)가 test seam이면 실제 socket 정리 증거(T04/T17)와 구별해 보고한다. 외부 네트워크·환경 수정 없이 검증한다.

## 11. 구현 steps와 실행 책임

각 step의 구체 전략과 변경 파일을 implement 대화가 먼저 보고하고, 기존 일괄 승인 근거로 해당 workflow label을 기록한다. 코드로 결정할 수 없는 범위 확장만 총괄에 올린다. guard edit → 해당 step → focused validation → 완료보고/self-audit 근거 → complete step 순서를 유지한다. 자원 release 이전에는 Gradle 명령을 실행하지 않는다.

### S1 — 토큰 HTTP와 caller 연결을 함께 전환

production 5파일(§9의2–6)을 하나의 컴파일 가능한 step으로 바꾼다. 함께 바뀌어야 하는 issue/provider signature와 manual 연결을 임시 호환 overload나 가짜 deadline으로 나누지 않는다.

- 설정 유효성 → owned Apache HTTP/virtual worker → no-deadline issue → provider 개별 대기 → manual 최초/갱신 연결 순서.
- 내부 signature 변경으로 기존 test가 compile되도록 관련 test 호출·lambda를 이 step에서 최소 조정한다.
- 기존 total3초 실패와 owner-expired cache 거절 assertion은 새 계약의 성공/격리 assertion으로 교체한다. 삭제만 하지 않는다.
- `limitedTo`와 토큰 timer/subscriber 및 관련 stale 주석을 제거한다. range production 변경은 없어야 한다.
- focused 검증: compileKotlin/compileTestKotlin, token/provider/properties/deadline tests. 이 범위의 의미 있는 새 핵심 assertions는 구현 검증으로 작성하며 독립 test 대화가 이후 재판정한다.

### S2 — 실제 HTTP·공유·종료의 핵심 회귀 확인

§9의 기존 test 파일들 안에서 >3초 manual 최초/401, 첫 owner 마감 분리, 실제 peer 종료, range15초 불변의 핵심 경로를 완성한다. 합성 fixture는 read 설정을 명시하고 불필요한 sleep 대신 latch를 쓴다. 새 공용 테스트 framework/의존성은 만들지 않는다.

focused Airflow package 및 PropertiesBindingTest를 실행한다. production 교정이 필요하면 S1의 승인된 책임과 파일 안에서 원인·차이를 기록한다. 마지막 implementation self-audit은 승인 계약, 경계/동시성/보안/주석/검증을 PASS/FAIL/N/A+근거로 대조한다. 미해결 FAIL은 test로 넘기지 않는다.

### 별도 test → review → 총괄 inspect

- test: 위 matrix와 최종 diff를 독립 판정하고 부족한 반례를 보강·실행. 구현 문구를 acceptance oracle로 사용하지 않는다.
- review: source 전체와 diff·실행 증거를 독립 검토. 연결·읽기 timeout 실제 적용, cancel race, body drain, failure mapping, single-flight, 비노출, range 미변경을 필수 확인.
- inspect/full QC/장기 문서 판단/commit decision은 총괄 소유. 이번 요청은 commit/push/PR/운영까지 승인한 것이 아니다.

아래 명령은 모두 **전용 checkout root에서, 총괄 resource release 확인 후** 실행한다. wrapper가 mate-api로 이동하므로 그 안에서 ./gradlew를 직접 호출하지 않는다.

```bash
# 각 workflow 시작·재개 및 편집 gate는 해당 launcher 계약대로 별도 실행
.agents/bin/workflow check

# S1: 실제 의존성/컴파일과 핵심 계약
.agents/bin/gradle-safe compileKotlin compileTestKotlin -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest' \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowAccessTokenProviderTest' \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowRequestDeadlineTest' \
  --tests 'kr.co.mate.mate_api.global.config.PropertiesBindingTest' \
  -Pkotlin.daemon.jvmargs=-Xmx4g

# S2 및 독립 test matrix: 새 코드/증거에 맞춰 필요한 시점에 실행
.agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.*' \
  --tests 'kr.co.mate.mate_api.global.config.PropertiesBindingTest' \
  --tests 'kr.co.mate.mate_api.global.config.runtime.RuntimeBindingSafetyTest' \
  -Pkotlin.daemon.jvmargs=-Xmx4g

# 총괄 inspect: pre-PR final QC
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

새 실패·수정·미해결 위험 없이 같은 검증을 반복 확대하지 않는다. 실패 시 active workflow의 diagnose/error-recovery를 적용한다. 커버리지 우회를 위해 build.gradle을 수정하거나 다른 이슈 실패 기록을 이번 검증 결과로 전용하지 않는다.

## 12. 설계 handoff 상태

- 완료: 실제 Linear 계약·checkout/base·코드·기존 라이브러리/BOM/source·설정 기본값·관련 테스트·보안/취소 책임 조사, 최소 경로와 matrix 및 coding steps 작성.
- 미실행: 제품 편집, 모든 Gradle/HTTP 실행 검증, runtime/운영/Linear 변경.
- 추가 사용자 선택/필수 새 권한/새 의존성: 현재 설계에는 없음.
- 승인 완료: 총괄의 전체 계획 채택에 따라 approved/ready와 design plan 승인 gate를 기록한다. 다음 implement 대화는 총괄이 시작하며, Gradle은 별도의 root 자원 release 확인 이후다.


## 13. 구현 결과와 실제 검증 근거 — 2026-10-13 KST

구현 대화는 전용 checkout·branch·base를 다시 확인하고 실제 Linear MAT-271을 read-only로 대조했다. 시작 승인 계획 SHA256은 `de7db557ed78c9aa6f0053b7ce7823a20822016bd1efebb094bb321059fb5808`로 일치했다. 총괄이 전달한 사용자 일괄 승인에 따라 implement 전략 `MAT-271-S1-S2`, step `MAT-271-S1`/`MAT-271-S2` gate를 기록했다. 총괄의 정확한 `MAT-271 Gradle 자원 release` 메시지를 받은 뒤에만 Gradle을 실행했다.

### 변경 결과

- production 5파일: 기존 Apache classic HTTP와 빈 전용 virtual-thread executor, 설정 기반 connection lease/TCP/TLS/read 제한, `issue()` 전체 deadline 제거, bounded body, request/socket/worker 취소를 구현했다.
- Provider는 `get()`과 `get(deadline)`을 구분하고 Pending에서 caller 마감을 제거했다. caller 만료·interrupt는 공유 발급을 취소하거나 5초 억제를 만들지 않는다. valid late token은 cache 가능하며 JWT 자체 만료는 여전히 거절한다.
- monitor 획득 대기 중 caller 마감이 지난 경우를 안쪽에서 재확인한다. 총괄이 전달한 P2 후보와 같은 경로이며 latch+주입 시간으로 issuer 호출 0회와 억제 상태 미생성을 확인했다. 종료가 이미 확정된 Pending은 새 I/O를 시작하지 않는다.
- manual 최초·401 갱신의 전체3초를 없앴다. DAG별 retry/status/idempotent body는 그대로다. range production diff는 0이며 실제 15초 전체/10초 idle/256KiB 검증을 보존했다.
- timeout은 enabled와 무관하게 1ms..Int.MAX_VALUE ms를 변환 전에 검증한다. 새 의존성·설정 key·설정 기본값·API·DB·권한·coverage·header 정책 변경은 없다.
- 최종 변경은 §9의 정확한 14파일뿐이고 untracked 파일은 없다. `git diff --check` 통과. `git diff -- mate-api` SHA256: `6f62317a4fea43c011da5841b7693267a9553f71633098e1e234fe999a5ba65b`.

### 실행 증거

모든 Gradle 실행은 checkout root의 `.agents/bin/gradle-safe`를 사용했다. `JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home`, `-Pkotlin.daemon.jvmargs=-Xmx4g`를 유지했다. 첫 sandbox 실행은 Gradle cache lock 쓰기 거절로 JVM 검증을 시작하지 못했으며, 허용된 로컬 실행 권한으로 동일 명령을 재실행했다. 코드/테스트 실패는 없었다.

| 실제 실행 | 결과 | 근거 |
| --- | --- | --- |
| S1 `compileKotlin compileTestKotlin` | PASS — 9m31s | `/private/tmp/MAT-271-S1-compile.log`; 기존 Apache 전이 의존성으로 compile 성공 |
| S1 token/provider/deadline/PropertiesBinding | PASS — 47건, 실패·오류·skip 0; 29s | `/private/tmp/MAT-271-S1-test.log` |
| S2 Airflow 전체 + PropertiesBinding + RuntimeBindingSafety | PASS — 116건, 실패·오류·skip 0; 2m19s | `/private/tmp/MAT-271-S2-test.log`, `/private/tmp/MAT-271-S2-results/TEST-*.xml` |
| worker 종료 assertion 강화 후 직접 취소/provider close/Spring close | PASS — 3건; 32s | `/private/tmp/MAT-271-worker-check.log`; 추가 interrupt 없이 executor.shutdown 후 termination 확인 |
| 최종 chunked/Content-Length 없는 body 경계 | PASS — 1건(4입력), 실패·오류·skip 0; lint 포함39s | `/private/tmp/MAT-271-stream-boundary.log`, 최신 `mate-api/build/test-results/test/TEST-kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest.xml` |
| 승인 Kotlin 13파일만 지정한 ktlint | PASS | `/private/tmp/MAT-271-ktlint-check.log` 및 최종 경계 검증 로그; 임시 init script는 `/private/tmp/MAT-271-scoped-ktlint.gradle`, 저장소 build 설정은 변경0 |

S2 116건은 provider13/auth-independent10/manual19/range13/deadline2/token12/transport12/properties27/runtime8이다. 이후 worker3건을 강화 재실행했고 token 경계1건을 추가 실행했으므로 서로 다른 인수 테스트는 총117건이다. 이는 117건을 한 명령에서 실행했다는 뜻이 아니다. 최신 Gradle XML/JaCoCo는 마지막 focused 실행으로 덮어써졌으므로 116건의 증거는 위 별도 XML snapshot을 사용한다. 전체 build·coverage verification은 실행하지 않았다.

### 승인 matrix의 관찰 결과

| 계약 묶음 | 확인된 실제 결과 |
| --- | --- |
| T01–T02 진행 중인 응답 | 정상 body 지연3.418초 성공. chunk 간격600ms/read1500ms의 chunked 응답4.895초 성공 |
| T03 읽기 정체 | header 없음/body 없음/일부 body 뒤 정체를 read200ms/500ms로 각각 종료하고 fixture close 전에 peer EOF/reset 확인. 별도150ms/400ms 설정도 테스트 |
| T04–T05 연결 | loopback 연결 거절 안전 변환. 실제 TLS ClientHello 정체는 connect250ms/read5s에서0.382초 종료 및 peer 닫힘. TCP connect 값3초는 Apache connection-operator seam에서 전달과 SocketTimeoutException 비노출/자동 retry0 확인 |
| T06–T08 크기·실패·redirect | 16,384/16,385 bytes를 fixed/chunked/Content-Length 없음으로 확인. Content-Length1,000,000의 미완료 초과 stream 즉시 끊음. 401/503 실패 body 정체는 상태를 보존하고 read10초를 기다리지 않음. 다른 loopback origin redirect 요청0 |
| T09–T12 공유·캐시 | long owner/short waiter, short owner/long waiter, late valid cache, 만료 JWT 거절, interrupt flag, cache exact boundary, 세대와 늦은401, 단조5초 경계 및 wall clock 이동, monitor 대기 만료를 확인 |
| T13–T14 수동 DAG | 두 DAG 모두 최초와401 뒤 발급을 각각3300ms 지연해 성공. 동일 method/path/body, Bearer 교체, 409·408 차이·429/5xx max3·두 번째401·비노출 유지 |
| T15–T16 range | 실제 token16.5초 발급을 공유하는 range는15초에 UNKNOWN, manual은 이후 성공(테스트16.573초), range 추가 DAG0. 기존 idle10초/continuous15초/256KiB/peer 종료 모두 PASS |
| T17–T18 수명·경쟁 | 직접 cancel/provider close/client close/Spring close 때 peer 종료. 별도 interrupt 없이 worker 종료. 실행 전 queued worker 취소·close는 요청0, 뒤늦은 issuer handle 등록은 cancel되어 cache0, 반복close 및 이후 issue 거절 |
| T19–T20 설정·비밀값 | 비활성/빈 credential HTTP0, 기존 origin 검증, 0·음수·sub-ms·Int 초과·Duration 대값 거절, 유효 경계·fractional ms 수용. 원문 body·주소·계정·JWT·cause/suppressed 비노출. 기존 root INFO/WARN 구성 유지 |

### Implementation self-audit

필수 `implementation-self-audit`와 `mate-conventions-check`, 변경된 production 타입 전체의 `code-refactoring-refactor-clean` 검토를 적용했다. audit은 실제 최종 diff와 위 실행 결과를 근거로 하며 독립 test/review를 대체하지 않는다.

| 필수 항목 | 판정 | 근거 |
| --- | --- | --- |
| Approved contract | PASS | TokenClient.issue/execute/readBody, Provider.get/start/finish, ManualRequest.submit이 §4–7 계약을 구현. T01–T20 관찰 근거와 대응 |
| Scope | PASS | 정확한 allowed_files14, production5/test8/plan1. dependency/build/config/logging/harness/range production/다른 checkout 변경0 |
| Responsibilities | PASS | HTTP·bounded 수신·자원 수명은 TokenClient, cache/generation/wait는 Provider, DAG 복구는 기존 ManualRequest에 유지. 별도 공용 framework 없음 |
| Dependency direction | PASS | Apache는 output adapter 내부. port/application/domain/DB/generated/API 모델의 의존·계약 변경0 |
| Data and invariants | PASS | cacheUntil 계산·JWT exp 검증 원형 유지, caller 마감과 JWT 만료 분리, same generation·한 번401·monotonic5초 보존. DB/schema/idempotency 저장 변경은 N/A(영속성 경로 없음) |
| Failure and lifecycle | PASS | HTTP 상태 분류 후 abort-before-close, sanitized 오류, pre-created FutureTask와 취소 callback, closed check, shutdownNow. 실제 peer·worker·late handle·monitor 경계 증거 |
| External and framework contract | PASS | 기존 source와 실제 compile로 classic socket timeout 적용 확인. TLS/socket·POST/201·JSON·redirect·byte count·properties binding 실행. TCP blackhole 실험 대신 승인된 operator seam 사용을 명시 |
| Function documentation | PASS | 아래 함수별 판정. comment-function-contract/rule-ownership/flow/audit 모두 실제 집행 위치에 적용. 오래된 토큰 전체3초·Pending 마감·timer/subscriber 주석 제거 |
| Maintainability | PASS | 기존 adapter 5파일 안에서 최소 signature 변경. 정책은 기존 소유자에 유지. timer/custom subscriber 제거, 취소 작업 handle을 제출 전에 생성해 할당 race 축소. scoped ktlint 통과 |
| Validation integrity | PASS | 성공을 stopwatch 완화로 대체하지 않음. actual>3초 성공/real peer EOF·reset/worker termination/issuer0와 실제 body·status를 관찰. 기존 range 경계 유지. 총117 distinct tests의 실행 분포와 XML 덮어쓰기를 명시 |
| Residual risk | PASS | 아래 검증 한계·후속 책임을 명시. 미해결 구현 FAIL 없음 |

### 변경 production 함수별 주석 판정

| 함수/초기화 | 판정과 `.agents/rules/10_code_comments.md` 적용 근거 |
| --- | --- |
| AirflowTokenClient 생성자·HTTP/worker 초기화 | PASS — class KDoc의 properties/clock 의미와 코드의 timeout 설정·owned executor가 실제 HTTP adapter 책임을 설명 |
| AirflowTokenClient.issue | PASS — 전체 경과 제한 없음, 연결·읽기 제한,16KiB와 반환 future 취소 소유권 KDoc; 제출 전 handle 생성 이유 주석 |
| AirflowTokenClient.execute | PASS — response 정리 후 결과 공유 KDoc; header 상태 판정·불완전 body abort-before-close flow 주석 |
| AirflowTokenClient.readBody | PASS — 실제 수신 bytes·16KiB 다음1byte 미보관·미완료 stream 중단을 소유 위치에 설명 |
| AirflowTokenClient.close | PASS — 공개 lifecycle 함수 KDoc으로 소유 pool/virtual worker 종료와 기다리지 않는 의미 설명. 오류 비노출 catch 이유 주석 |
| AirflowTokenClient.Issuance.cancel | PASS — socket 먼저/worker 다음, 정상 완료에는 취소하지 않는 소유권 주석. 무인자 Unit 함수이므로 param/return 없음 |
| AirflowAccessTokenProvider 생성자·Pending | PASS — issuer에서 deadline을 제거한 signature와 caller 독립 수명을 class KDoc으로 설명 |
| AirflowAccessTokenProvider.get | PASS — nullable deadline의 의미와 caller 격리 KDoc, monitor 대기 뒤 마감 재확인·I/O lock 밖 실행 이유 주석 |
| AirflowAccessTokenProvider.start | PASS — 현재 Pending만 시작하고 close race의 late handle을 취소하는 KDoc과 구현 |
| AirflowAccessTokenProvider.finish | PASS — 현재 발급의 유효성/JWT cache/5초 실패 공유 규칙 KDoc. caller 시간 제한 제거가 주석과 일치 |
| AirflowManualRequest.submit | PASS — DAG/body/status 파라미터·실패 계약 KDoc, 초기 공유 token 확보와401 복구 flow. 토큰3초 stale 설명 제거 |
| AirflowProperties.init | PASS — millisecond 범위·0 무제한 방지·변환 전 overflow 거절을 실제 검증 위치의 이유 주석으로 설명 |
| AirflowRequestDeadline.limitedTo | N/A — 삭제된 함수. remainingNanos/remainingDuration/after의 동작·주석은 그대로이며 exact15초/wrap 테스트 유지 |
| TokenClient.parse/classify·Provider.reject/close·기존 trigger/prepareConnection·모델 toString | N/A(신규/의미 변경 대상 아님) — 기존 책임·판단 로직을 보존한 것을 타입 전체 읽기와 diff로 확인. 기존 KDoc 유지; 관련 회귀 검증 PASS |

### 후속 인계와 제한

- test 대화가 실제 diff·계약·실행 결과를 독립적으로 재판정할 수 있는 상태다. 구현 설명을 acceptance oracle로 삼지 않는다. 독립 test/review와 총괄 inspect/full QC는 아직 수행 완료라고 주장하지 않는다.
- DNS는 기존 OS/JDK resolver에 의존한다. TCP connectTimeout을 DNS 포함 wall-clock 제한이라고 주장하지 않는다. TCP 연결 정체의 결정적 blackhole 시험은 하지 않았으며 operator seam과 실제 TLS/socket 증거를 구분한다.
- 총괄이 전달한 별도 header 상한 우려는 baseline 검토 대상이며 새 header 정책을 추가하지 않았다. 승인된 body 한도와 read timeout 검증은 완료했다.
- 장기 문서 영향 후보: 공유 collection 경계는 불변이며 NOT_REQUIRED 후보. 최종 판정은 inspect 소유다.
- 운영·VM·SSM·수집·credential 조회/변경·Linear 쓰기·commit·push·PR·merge는 수행하지 않았다. Linear는 기존 In Progress다.

## 14. 독립 TEST matrix와 실행 근거

총괄의 정식 TEST 시작·state ownership·Gradle 자원 release 전달 후 `test` launcher, refresh-rules/check를 실행했다. 지정 branch/base와 approved/ready 계획을 대조했고 인계받은 mate-api diff SHA256 `6f62317a4fea43c011da5841b7693267a9553f71633098e1e234fe999a5ba65b`가 실제 diff와 일치했다. 기존 사용자 일괄 승인과 정식 테스트 보강 지시에 따라 matrix `MAT-271-INDEPENDENT`를 기록했다. 구현자의 PASS 보고를 실행 근거로 전용하지 않는다.

### 독립 matrix

| 위험·반례 | 기존 계약 연결 | 독립 검증과 관찰 경계 |
| --- | --- | --- |
| P1 정상 발급을 여전히 전체3초로 종료 | T01–T02/T13 | 실제 >3초 정상·chunked 성공, 두 manual 최초/401 경로의 기존 반례 재실행 |
| P1 기본3초 hardcode 또는 단계 timeout 혼동 | T03–T05 | operator seam에 서로 다른 비기본 connect 값을 전달하도록 강화. 실제 TLS/header/body 정체와 EOF 증거는 별도 유지 |
| P1 문자 수로 body 한도 계산 | T06 | UTF-8 다국어 JSON의 정확16,384/16,385 bytes 추가. 기존 fixed/chunked/길이 없음/미완료 초과 body 재실행 |
| P1 모든 waiter가 떠난 뒤 공유 발급 취소·중복 발급 | T09–T10 | 실제 HTTP 응답을 latch로 멈추고 첫 caller timeout 후 늦은 caller가 동일 발급에 참여·성공·cache 재사용하는지 추가 |
| P1 오래 걸린 실패의 억제를 발급 시작 시점부터 계산 | T11–T12 | 첫 caller가 떠난 뒤 늦은 실제 발급 실패를 완료하고 완료+5초 직전/정확경계 및 issuer 횟수 검증 추가 |
| P1 monitor 획득 대기 중 만료된 caller에게 cache 반환 | T09/T15 | 기존 issuer0 반례에 warm cache 경로 추가. 마감 caller 거절 후 정상 caller는 같은 cache 사용 |
| P1 body 수신 전 cancel/close 누수 | T17–T18 | 실제 header 대기/TLS handshake × future cancel/client close 4조합에서 fixture close 전 EOF/reset와 worker 종료 추가 |
| P1 인증·보안·Range 회귀 | T07–T08/T14–T20 | 상태 분류·실패 body 미수신·4011회·세대·5초·비노출·설정 검증·Range15초/idle10초/256KiB의 기존 실제 suite 재실행 |

편집은 기존 TokenClient/Provider/AuthIndependent/TransportCancellation 테스트 4파일과 이 계획에 한정한다. 제품 diff 시작 SHA256은 `6b2c4f3d1843bef8558eb9e7c5cac23ab746794334670741d51ede413575574a`이며 제품 파일은 수정하지 않는다. DB/transaction/public API 변경은 없어 해당 새 테스트는 N/A다.

각 추가 논리 그룹은 해당 class/메서드 focused 검증 후 QA assertion 검산을 수행한다. 최종 suite는 기존 Airflow 전체 + PropertiesBindingTest + RuntimeBindingSafetyTest를 한 번에 실행한다. 모든 Gradle은 checkout root의 `.agents/bin/gradle-safe`, Java21, `-Pkotlin.daemon.jvmargs=-Xmx4g`로 실행한다. 명령과 결과는 아래에 추가 기록한다. TCP blackhole/DNS wall-clock/신규 header 상한 정책/운영 검증은 이 matrix의 증거로 주장하지 않는다.

### Focused 실행·QA와 최초 실패 보존

| 실행 | 관측 결과 | 로그·XML 보존 |
| --- | --- | --- |
| TokenClientTest + ProviderTest | 31건 중30 PASS/1 FAIL, 오류·skip0; 2m17s. 추가된 connect175/725ms, UTF-8 경계2건, warm cache 만료, late-failure 억제는 모두 PASS | `/private/tmp/MAT-271-independent-core.log`, `/private/tmp/MAT-271-independent-core-results/` |
| 기존 `configured read timeout limits response header and body stalls` 단독 재현 | 수정 없이1 PASS; 30s | `/private/tmp/MAT-271-independent-read-repro.log`, `/private/tmp/MAT-271-independent-read-repro-results/` |
| 실제 HTTP late-join1건 + header/TLS × cancel/close4건 + scoped ktlint | 5 PASS, 오류·실패·skip0, lint PASS; 1m13s | `/private/tmp/MAT-271-independent-lifecycle.log`, `/private/tmp/MAT-271-independent-lifecycle-results/` |

최초 FAIL은 기존 read150ms 사례에서 `issue()`부터 future 완료까지 **1.466545875초**, 기존 기대 범위0.11–0.75초였다. assertion/허용시간/기대 분류는 변경하지 않았다. 단독 PASS만으로 환경 원인을 확정하지 않는다. 이 stopwatch는 worker scheduling·연결 획득·TCP·HTTP 준비도 포함한다. 해당 테스트에는 socket blocking read의 시작을 관찰하는 계측이 없으므로 이 상한은 순수 read phase 시간이나 새 전체 deadline의 증거가 아니다. 예상 원인은 phase 전후 지연이 섞인 시간 관측이며, 대안 가설은 실제 read 설정 미적용/전송 경로 정체다. 별도 실제 header/body/TLS stall·peer EOF/reset과 설정 전달 증거 및 최종 suite를 함께 판단한다. 불안정성 재현 시 임의 허용치 확대 대신 phase 관찰 경계를 다시 구성해야 한다.

QA 검산: 추가 UTF-8 두 입력은 문자열 길이가 모두16KiB 미만이지만 byte 수만 경계를 넘게 구성했다. 연결 seam은 서로 다른 비기본값을 사용해3초 hardcode를 검출한다. late-failure는 첫 waiter가 실제 timeout으로 떠난 뒤 발급 실패를 완료하고 그때부터 정확5초를 검증한다. warm-cache/empty-cache monitor 반례는 latch와 atomic 시간으로 제어한다. 실제 late-join은 server 응답 latch를 유지한 상태에서 후속 caller의 future 대기와 미완료를 확인한 후 응답을 보내며 HTTP1회·동일 cache 객체를 확인한다. 새 취소4조합은10초 설정보다 먼저 fixture close 없이 peer 종료를 확인하고, executor.shutdown(추가 interrupt 없음) 뒤 worker termination을 검증한다. 제품 결함을 재현한 반례는 현재 없다.

### 읽기 정체 assertion의 계약 정렬

최초 통합 suite는127건 모두 PASS(실패·오류·skip0, 2m56s)였다. 원본 결과는 `/private/tmp/MAT-271-independent-suite.log`와 `/private/tmp/MAT-271-independent-suite-results/`에 보존했다. 이 통과만으로 앞선 시간 실패의 원인을 확정하지 않는다.

총괄이 지적한 측정 경계를 독립 검산한 결과, `issue()`부터의150/400ms+600ms 상한은 순수 socket read 계약을 증명하지 못하는 테스트 결함이다. 수정 전에 대체안을 이 대화에 설명했다. 기존 테스트의1초 지연된 정상201 fixture를 그대로 사용하되150ms/400ms × header/body의4개 scenario로 분리한다. 각 scenario는 실제 `/auth/token` 요청 수신을 확인하고 짧은 설정에서 원문 없는 TRANSIENT 실패, 같은 응답에 read2초를 준 대조군에서 정확한 JWT와 cacheUntil 성공, HTTP 요청 총2회를 검증한다. 이로써 fixture·접속·파싱 실패를 timeout으로 오인하는 반례도 검출한다. 실제 peer 종료는 별도 raw socket 테스트가 계속 담당한다.

관찰 대상이 다른 end-to-end stopwatch를 삭제하고 입력·결과 대조를 추가한 것이며, 기존 시간 허용치를 키워 실패를 통과시키지 않았다. future/get과 takeRequest의5초는 멈춘 테스트를 끝내는 harness 제한일 뿐 제품 read phase의 상한 assertion이 아니다. 실제 blocking read 시작을 관찰했다고 주장하지 않으며, 정확한 OS socket 시간계측/전체deadline을 새 계약으로 만들지 않는다. 제품 timeout 값·권한·의존성은 변경0이다. 테스트 코드가 바뀌었으므로 새4건 focused+lint 후 최종130건 suite를 다시 실행한다.

### 최종 독립 검증 결과와 재현 명령

- 새 대조4건 + scoped ktlint: **PASS**, 실패·오류·skip0, 1m3s. `/private/tmp/MAT-271-independent-read-contract.log`, `/private/tmp/MAT-271-independent-read-contract-results/`.
- 직전 시도는 local 함수 선언 앞 빈 줄1개 누락으로 ktlint가 중단해 테스트까지 진행되지 않았다. 해당 빈 줄만 수정 후 같은 명령으로 통과했다. 최초 lint 로그도 `/private/tmp/MAT-271-independent-read-contract-lint-failure.log`에 보존했다. 기능/기대조건 수정은 없었다.
- 최종 단일 suite: **130 PASS / failures0 / errors0 / skipped0**, 2m21s. `/private/tmp/MAT-271-independent-final-suite.log`, `/private/tmp/MAT-271-independent-final-results/TEST-*.xml`. 현재 `mate-api/build/test-results/test/`도 이130건과 일치한다.
- class별: provider15, auth-independent11, manual19, range13, deadline2, token19, transport16, properties27, runtime8.
- 최초31건 실행의 시간 FAIL → assertion 그대로 단독 PASS → assertion 그대로127건 suite PASS → 채택된 phase 계약 대조4건 PASS → 최종130건 suite PASS를 각각 보존했다. 실패 기록을 최종 PASS로 덮어쓰거나 환경 원인으로 단정하지 않았다.

실제 사용한 Java는 `/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home`이다. 아래 명령은 전용 checkout root에서 실행했으며 모든 실행은 wrapper의 같은 공통 lock을 사용했다.

```bash
# 최초 TokenClient/Provider focused 검증
env JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home \
  .agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest' \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowAccessTokenProviderTest' \
  -Pkotlin.daemon.jvmargs=-Xmx4g

# 실제 late join 및 header/TLS 취소5건, 승인13개 Kotlin 파일 scoped lint
env JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home \
  .agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowAuthIndependentTest.get_allEarlierWaitersTimedOut_lateCallerJoinsRealHttpAndReusesCache' \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowTransportCancellationTest.cancelOrClose_beforeResponseBody_stopsPeerAndWorker' \
  ktlintCheck -I /private/tmp/MAT-271-scoped-ktlint.gradle -Pkotlin.daemon.jvmargs=-Xmx4g

# 채택된 읽기 단계 대조4건과 같은 scoped lint
env JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home \
  .agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest.issue_delayedValidResponse_readTimeoutDeterminesFailureOrSuccess' \
  ktlintCheck -I /private/tmp/MAT-271-scoped-ktlint.gradle -Pkotlin.daemon.jvmargs=-Xmx4g

# 최종130건 단일 suite
env JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home \
  .agents/bin/gradle-safe test \
  --tests 'kr.co.mate.mate_api.adapter.out.airflow.*' \
  --tests 'kr.co.mate.mate_api.global.config.PropertiesBindingTest' \
  --tests 'kr.co.mate.mate_api.global.config.runtime.RuntimeBindingSafetyTest' \
  -Pkotlin.daemon.jvmargs=-Xmx4g
```

최초 실패의 무수정 단독 재현은 첫 명령의 두 class selector 대신 `--tests 'kr.co.mate.mate_api.adapter.out.airflow.AirflowTokenClientTest.configured read timeout limits response header and body stalls'`를 사용했다. 이 메서드는 이후 계약 대조4건으로 교체되어 현재 selector에는 존재하지 않는다. scoped lint용 임시 init script는 기존 승인13개 Kotlin 파일만 선택하며 repository build 설정을 변경하지 않았다.

### Test self-audit와 review handoff

| 항목 | 판정·증거 |
| --- | --- |
| 독립 근거 | PASS — 실제 Linear read-only 재조회, 승인 계약·plan·전체 production 타입·path-scoped diff·기존 테스트 직접 대조. 구현자 실행 결과를 독립 실행처럼 보고하지 않음 |
| Scope/제품 보존 | PASS — 독립 test 편집은 기존 test4파일+plan. branch/base 유지, 전체 diff는 승인14파일뿐, untracked0. 제품 diff SHA256 `6b2c4f3d1843bef8558eb9e7c5cac23ab746794334670741d51ede413575574a`가 인계 전후 동일 |
| 시간 계약 | PASS — 실제 >3초 정상/연속 chunk 성공, short read 실패와 long read 성공 대조, actual header/body/TLS stall 종료. Range15초/idle10초/256KiB 원형 유지; phase 시간을 전체deadline으로 바꾸지 않음 |
| 공유·캐시·갱신 | PASS — short owner/long waiter·모든 waiter 이탈 후 실제 late join·cache identity·JWT expiry·late generation401·정확5초·warm/empty monitor 만료 검증. 초기 P2 monitor 후보는 두 경로에서 회귀 보호됨 |
| 취소·close | PASS — 실제 peer EOF/reset, client/provider/Spring close, pre-worker 등록/late handle, header/TLS/body 수신 중 취소, 추가 interrupt 없이 worker termination. fixture 정리 전에 실제 종료를 검산 |
| HTTP·보안 | PASS — 201/JWT/상태분류/실패 body 미수신, UTF-8/fixed/chunked/길이 없는16KiB경계, 다른 origin redirect0, 401한 번·DAG재시도·비밀값 비노출·설정 binding130건 suite 포함 |
| 테스트 품질 | PASS — 실제 client/provider를 SUT로 유지. 좁은 end-to-end 측정 결함은 승인된 입력·결과 대조로 해결. 최초 FAIL과 모든 후속 증거 보존. production finding 없음 |
| 검증·형식 | PASS — 최종130/130, scoped ktlint, git diff --check, workflow check. 전체 build/coverage QC는 N/A(총괄 inspect 책임이며 여기서 실행하지 않음) |

최종 `git diff -- mate-api` SHA256은 `5683db0a4ce790bd2b7ba5ff8f2a43a5d0904a3e661401de7d0039adf5fdddf6`이다. formal review가 이 diff와 위 원본 증거를 독립 판단하면 된다. test/review 완료를 혼동하지 않으며 현재 workflow는 test로 유지한다.

남은 한계: TCP connect 정체는 connection-operator seam으로175ms/725ms 전달과 안전한 실패·retry0을 검증했으며 실제 SYN blackhole 시험은 하지 않았다. TLS/read/cancel은 실제 loopback socket 증거다. DNS 전체 wall-clock, 정확한 OS blocking-read 시작 시각, 신규 header 상한 정책, 운영 배포는 검증했다고 주장하지 않는다. 최초 좁은 stopwatch 실패의 단일 원인은 확정하지 않았다.

이 test 대화의 모든 Gradle 명령이 종료됐고 공통 lock의 마지막 기록이 `idle`임을 read-only로 확인했다. 소유한 장기 실행 process는 없으며 live owner/다른 container/lock을 종료·삭제·교체하지 않았다. **Gradle 자원 release 및 review handoff 가능**. 운영·VM·SSM·수집·credentials·Linear 쓰기·commit·push·PR은 수행하지 않았다.

총괄 inspect의 최종 QC는 승인 계획대로 `env JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`다. 새 실패나 소스 변경 없이 독립 test에서 같은 suite를 다시 확대 반복하지 않는다.

## 15. 독립 REVIEW 최종 판정

**REVIEW PASS — 승인된 MAT-271 slice에서 미해결 P0/P1/P2 finding 없음.** 기존 monitor 대기 중 caller 만료 P2 후보는 구현에 반영되어 닫혔다. 새로운 재현 가능한 차단 결함은 발견하지 못했다. 이 판정은 최종 diff와 독립 TEST의 원본 실행 증거에 대한 코드·테스트 리뷰이며, inspect의 full build/coverage QC나 운영 검증 완료를 뜻하지 않는다.

### 시작 계약과 검토 입력

총괄이 TEST의 편집·state ownership 해제와 정식 REVIEW 시작을 전달한 뒤 지정 checkout에서 `review` launcher, `refresh-rules`, `workflow check`를 실행했다. 실제 Linear MAT-271을 read-only 재조회하고 approved/ready 계획, branch/base, path-scoped diff, 변경된 production 타입 전체, 관련 caller와 테스트, §14의 보존 XML·로그를 직접 대조했다. 구현자의 설명이나 PASS 표를 독립 실행 결과로 전용하지 않았다. 필수 여섯 Skill과 Mate architecture/layer/exception/infra/API/testing/comment 규칙, 공유 문서 `docs/runtime/collection/overview.md`를 적용했다.

- checkout: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat271`
- branch: `codex/MAT-271-airflow-http-timeouts`; HEAD/base: `2badb92f23279e1e6d159589653a926536ea2f73`
- production diff SHA256: `6b2c4f3d1843bef8558eb9e7c5cac23ab746794334670741d51ede413575574a`
- test diff SHA256: `fa323b8dcd8d7fa4dc365a1ce6e0b634f86ce8b78c913037b4247956dca6bf90`
- mate-api 전체 diff SHA256: `5683db0a4ce790bd2b7ba5ff8f2a43a5d0904a3e661401de7d0039adf5fdddf6`

총괄 지시대로 REVIEW에서는 Gradle·Docker를 실행하지 않았다. 판정 기록만 추가하라는 승인에 따라 `review-fixes MAT-271-REVIEW-RECORD`와 해당 `guard edit`을 사용했다. 이 label은 이 계획의 리뷰 기록에만 해당하며 제품 수정 승인이 아니다.

### 필수 Skill 관점별 결론

| 순서·관점 | 판정과 직접 확인한 근거 |
| --- | --- |
| 1. code-review-ai-ai-review | PASS — 발급 전체3초와 첫 caller 소유 deadline 제거를 실제 호출 경로에서 확인했다. HTTP connect/read/TLS 설정, 성공·실패 분류, 등록 전후 close 경쟁, future 취소, 공유 Pending 완료와 cache 교체를 검토했다. Apache 5.5.2/HttpCore 5.3.6의 로컬 source에서 timeout 전달, request dependency 취소, 즉시 connection 폐기와 응답 close의 drain 동작을 확인했다. 불완전 응답에서는 request 취소가 response.close보다 먼저다. |
| 2. code-refactoring-refactor-clean | PASS — 아래 전체 타입 책임 묶음으로 검토했다. 외부 인증 프로토콜과 그 자원 수명은 adapter가 소유하고, 공유 인증 상태와 caller 대기 정책은 provider에 남는다. 이번 변경 때문에 독립된 도메인 책임이 HTTP 타입에 추가되거나 수집 업무 경계가 이동하지 않았다. |
| 3. mate-conventions-check | PASS — adapter/port 방향과 기존 Spring bean 소유권 유지. 이 빈이 만든 HTTP client·executor·발급 요청을 자신이 정리한다. 외부 예외 원문·cause를 전달하지 않으며 wall clock은 JWT 유효기간, monotonic clock은 caller deadline/5초 억제에 사용한다. DB·transaction·migration 변경은 N/A. |
| 4. api-design-principles | N/A — 공개 HTTP URI·DTO·pagination·version·error contract 변경 없음. 외부 `/auth/token` JSON/201 계약과 두 manual DAG 요청의 URI·본문·ID·401 재전송 계약은 유지되는지 별도로 확인했다. |
| 5. security-auditor | PASS — origin 검증, redirect/retry/cookie/compression 및 자동 인증 비활성화, 201만 body 수신, byte 기준16KiB 한도, JWT 구조·expiry 검사, token/properties redaction, sanitized failure와 실패 body 미수신을 대조했다. header 상한은 아래 baseline 불확실성을 별도 기록하며 새 정책을 추가하지 않았다. |
| 6. qa-test-reviewer | PASS — seam과 실제 socket 관찰을 구분했다. 최초 시간 FAIL을 보존하고 바뀐 assertion의 양·음성 대조를 검산했다. caller 이탈·late join·세대401·완료부터5초·취소 시 실제 peer 종료·worker 종료·Range 회귀의 oracle과 실행 XML을 확인했다. coverage/build 설정 변경 없음. |

변경 production 타입의 전체 책임 묶음:

| 타입·함수 묶음 | 변경 이유와 소유권 판단 |
| --- | --- |
| `AirflowTokenClient`: 설정/`issue`/`execute`/`readBody`/`classify`/`parse`/`close` | Airflow 인증 HTTP 교환을 제한된 응답에서 안전한 발급 결과로 바꾸고 자신이 생성한 전송 자원을 정리한다. 상태 분류·JWT 검증은 이 외부 인증 프로토콜의 결과 해석이며 cache·업무 재시도는 소유하지 않는다. |
| `Issuance`: result/request/worker와 `cancel` | 한 발급 작업의 취소 핸들을 실행 전에 묶는다. 등록 후 close나 실행 전 cancel도 같은 요청·worker에 도달한다. `AirflowIssuedToken`/`AirflowAuthFailure`/`AirflowAuthException`은 redacted 결과와 원문 없는 분류를 전달한다. |
| `AirflowAccessTokenProvider`: `get`/`start`/`finish`/`reject`/`close`, `Pending`/`Blocked`/`AirflowAccessToken` | 공유 발급 한 건, cache 세대, 실패 억제, caller별 대기를 하나의 인증 상태 전이로 관리한다. I/O 연결은 monitor 밖이고 caller deadline은 공유 발급 수명에 저장하지 않는다. transport 세부 설정을 소유하지 않는다. |
| 두 manual collection adapter의 `trigger`, `AirflowManualRequest.submit`과 설정 | 각 port의 DAG·ID·외부 재시도 의미를 유지한다. 공통 요청은 인증 헤더와401 한 번 갱신·응답 분류를 담당한다. 변경은 최초/401 발급 대기에서3초 caller deadline을 제거한 부분뿐이다. 두 예외 타입의 공개 분류는 불변이다. |
| `AirflowRequestDeadline` 전체 | 단조 시간 예산·잔여 시간 계산. 토큰 전용 `limitedTo` 제거 후 Range와5초 억제용 수학은 그대로다. |
| `AirflowProperties` 전체 | 기존 설정 binding·origin/필수값 검사·redaction. Duration을 변환하기 전에1ms..Int.MAX_VALUE ms를 검사해0/overflow가 무제한 또는 잘못된 timeout이 되는 것을 막는다. |

### Finding 처리와 계약 대조

| 항목 | 최종 처리·증거 |
| --- | --- |
| 기존 P2: provider monitor 대기 중 만료된 caller의 새 발급/cache 반환 | **반영·CLOSED.** 반례는 첫 deadline 검사 후 monitor에서 기다리는 동안 마감이 지나는 경우다. `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowAccessTokenProvider.kt:37`이 cache/Pending 선택 전에 다시 검사한다. `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/airflow/AirflowAccessTokenProviderTest.kt:330`의 empty/warm cache 두 경우는 마감 caller 거절, 새 발급0, 불필요한 억제0, 후속 정상 caller의 발급/cache 사용을 확인하며 최종 suite에 포함됐다. |
| 기존 read 시간 assertion | **테스트 결함 교정 확인.** `issue()`부터의 시간은 순수 socket read 시간이 아니다. `AirflowTokenClientTest.kt:175`는 동일1초 지연 정상 응답에 read150/400ms 실패와 read2초 성공을 header/body 네 경우로 대조한다. 실제 auth 요청 수신·정확 JWT/cacheUntil·원문 없는 TRANSIENT·총 요청2회를 확인한다.5초 future/get은 harness 제한이며 제품 시간 상한의 증거가 아니다. |
| header 크기/개수 상한 후보 | **이번 baseline의 회귀로 확정하지 않음; 별도 hardening 잔여 항목.** 로컬 실행 JDK21.0.2의 HTTP/1 header parser에는 해당 총량 제한이 없고, Apache 기본 Http1Config의 line/count 값도 -1이다. JDK21.0.5부터의 기본 총량 제한과 운영 patch 불확실성은 아래에 남긴다. 범위 밖 신규 상한을 추가하지 않았다. |
| 신규 finding | 재현 가능한 신규 P0/P1/P2 없음. 추측만으로 finding을 추가하거나 제품을 수정하지 않았다. |

| Linear 계약·위험 | 판정·근거 |
| --- | --- |
| goal / 진행 응답의 전체3초 제거 | PASS — token issue/provider/manual 최초·401 경로에서 전체3초 제거. 실제 >3초 정상·연속 chunk 응답과 두 manual 경로의 성공 검증. |
| done_when / 정체 시 일시 실패 | PASS — 설정 전달과 TLS/header/body 정체 실패·안전한 분류 확인. TCP 연결 정체의 실제 SYN blackhole 시험을 의미하지 않는다. |
| done_when / 공유·cache·갱신·5초 | PASS — 첫 caller와 공유 발급 수명 분리, 모든 waiter 이탈 후 실제 late join, 늦은 성공 cache, 만료 token 거절, 늦은 세대401 보호, 실패 완료부터 정확5초를 코드와 테스트에서 대조. |
| done_when / 취소·자원·비노출 | PASS — direct cancel/client/provider/Spring close, 실행 전·등록 중·TLS/header/body 경계, fixture 정리 전 peer EOF/reset와 추가 interrupt 없는 worker 종료 증거. 실패 body/credential/token 원문이 공개 결과에 섞이지 않는다. |
| risk_checks / manual·Range 불변 | PASS — manual409 멱등·401 한 번·기존 outer retry/상태 분류 유지. Range production diff0, 인증을 포함한15초·body idle10초·256KiB 및 공유 발급과 별개인 caller 만료 검증. |
| allowed_files / non_goals | PASS — 승인14파일(제품5·기존 test8·plan) 안의 diff. 신규 dependency/config/coverage/권한/운영 파일 변경0, untracked0. 제품 cross-repo 변경 없음. |
| full QC·운영·문서 최종 판정 | N/A — inspect 책임 또는 명시적 제외 범위. REVIEW는 실행·배포·장기 문서 갱신을 수행하지 않았다. |

### 실행 증거의 독립 검산과 한계

보존된 JUnit XML을 직접 합산했다. 최초 core31건은30 PASS/1 FAIL이며 실패 actual `1.466545875S`, 기대 `[0.11S, 0.75S]`가 그대로 남아 있다. 같은 assertion의 무수정 단독1 PASS와 통합127 PASS, 추가 lifecycle5 PASS, 채택된 read 대조4 PASS, 최종130 PASS(failures/errors/skipped 모두0)를 각각 확인했다. 현재 `mate-api/build/test-results/test`도 최종130건과 일치한다. 원본 경로·명령·scoped lint 범위는 §14에 있다. 최초 FAIL의 단일 원인을 환경 탓으로 확정하지 않았고 최종 PASS로 실패 기록을 덮어쓰지 않았다. REVIEW 자체가 이 테스트를 다시 실행했다고 주장하지 않는다.

- TCP connect 증거는175/725ms의 서로 다른 값이 실제 client의 connection-operator seam까지 전달되고 안전하게 실패하며 HTTP retry가 없다는 것이다. 실제 SYN blackhole, DNS resolver 전체 wall-clock, 정확한 OS blocking-read 시작 시각을 측정하지 않았다. TLS/read/cancel에는 실제 loopback socket 증거가 있다.
- header 상한의 runtime 차이: [JDK21.0.5 release notes](https://www.oracle.com/java/technologies/javase/21-0-5-relnotes.html)의 `jdk.http.maxHeaderSize` 기본393,216bytes는 이름·값·각 header overhead32를 합산하는 JDK 정책이다. [공식 java.net.http 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/module-summary.html)와 로컬21.0.2 source/Apache5.3.6 source를 구분했다. 실제 기존 runtime이21.0.5 이상이고 해당 제한이 켜져 있었다면 transport 교체로 그 보호가 사라질 가능성은 남는다. 저장소의 pinned Java21 runtime image만으로 patch를 확정할 수 없고, 총괄은 로컬 관련 image가 없어 확인하지 못했다고 전달했다. 운영 조회·image 다운로드·신규 header 정책은 수행하지 않았으며 이를 승인 범위의 확인된 회귀로 보고하지 않는다.
- 검토한 scoped ktlint init script는 승인13개 Kotlin 파일만 대상으로 하며 repository build/coverage 정책을 바꾸지 않는다. scoped lint와130건 suite가 전체 build/coverage QC를 대체하지 않는다.

### Inspect 인계와 ownership 해제

REVIEW 편집은 이 §15 기록뿐이다. 기록 전후 production/test/mate-api diff hash가 위 값과 같고, `git diff --check`와 `workflow check`를 통과했다. Linear는 In Progress를 유지하며 외부 쓰기·운영·VM·SSM·수집·credential 조회·Gradle·Docker·commit·push·PR을 수행하지 않았다.

총괄은 자원 사용 허가가 갖춰진 뒤 §14의 inspect full QC를 수행하고 Wiki Update Check, ELI5 HTML, PR decision document와 commit·push·PR 승인 gate를 담당한다. 기존 P2의 CLOSED 처리와 최초 테스트 FAIL, header runtime 불확실성 및 검증 경계를 해당 decision document에도 보존하면 된다. REVIEW가 소유한 실행 process는 없으며 **리뷰 판정 기록을 완료하고 편집·workflow state ownership을 총괄에 반환한다.** 상태 파일의 workflow는 review로 남겨 다음 inspect 전환이 인계를 명시하도록 한다.
