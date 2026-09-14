---
status: approved
readiness: ready
active_track: MAT-216-parameter-store-runtime
linear_issue: MAT-216
repository: mate-backend
parent_issue: none
---

# MAT-216 Spring Parameter Store 직접 연동과 테스트 환경 안전 경계

## 승인 근거와 경계

2026-09-08 사용자는 부모 대화에서 설계를 승인하고 “너가 서브에이전트한테 리뷰하고 피드백하면서 진행해”라고 세부 구현 전략·step 리뷰를 총괄에게 위임했다. 총괄은 아래 전체 2-step 전략과 첫 config-data-foundation step을 승인했다. step 2는 step 1 결과 리뷰 후 별도 승인한다. commit/push/PR/merge는 구현 담당 권한 밖이다.

전용 worktree mate-backend-mat216, branch codex/MAT-216-parameter-store-runtime, 기준 origin/main cdb16f0. 기본 저장소 MAT-181 변경은 포함하거나 수정하지 않는다. 이 worktree의 MAT-210 계획만 이번 승인 계획으로 대체한다. Linear MAT-216 본문 및 2026-09-08 부모 승인 댓글이 범위 원천이며 최신 사용자 합의가 과거 임시 필수값 목록보다 우선한다.

## 합의한 동작

- 공유 개발(dev)과 VM 테스트는 /mate/test/backend/, 운영(prod)은 /mate/prod/backend/를 Spring Config Data로 직접 읽는다. local은 독립 개발, test는 자동화 테스트로 보존하고 AWS를 읽지 않는다.
- Spring dotted 속성명으로 직접 바인딩한다. Mac은 SPRING_DATASOURCE_URL로 VM 테스트 DB 주소만 덮어쓴다. AWS 인증은 SDK 기본 체인(aws login, credential_process)을 사용한다. Python 로더·장기키·동적 reload는 도입하지 않는다.
- 필수 경로/설정 누락과 접근 거부는 시작 실패다. 값·토큰·자격증명을 오류에 노출하지 않는다. dev는 mate_test/mate_test_app, prod는 mate_prod/mate_prod_app 및 verify-full을 검사하되 이는 물리 DB 격리를 대체하지 않는다.
- 자동화 테스트는 실제 AWS/RDS 없이 가짜 설정과 격리된 의존 서비스를 사용한다.
- local/dev/test의 외부 메일 전달과 자동 스케줄러/Airflow 우회를 차단한다. 공유 dev 메일은 VM Mailpit으로만 전달하며 실제 설치는 infra 범위다. 비활성 Airflow와 Mailpit SMTP에는 운영 자격증명을 요구하지 않는다.
- 전역 스케줄러 스위치와 기존 개별 스위치를 함께 적용한다. Airflow 비활성 요청은 HTTP·DB run/job/event 생성 전에 명확히 거절한다.

## step 1: config-data-foundation (승인됨)

예상 파일: build.gradle.kts, application.yml 및 config/application-{db,mail,api}.yml, global/config/runtime 하위 bootstrap 검증 클래스, META-INF 등록, Backend 실행 문서.

Boot4 호환 Spring Cloud AWS4 BOM/starter를 추가하되 기존 SDK BOM2.49.6은 호환될 경우 유지한다. ConfigData credentials 생성 시점과 일반 AWS Bean 생성 시점 차이를 공식 문서·SDK 코드로 확인한다. dev/prod 중간 placeholder 제거 및 환경변수 우선순위를 검증한다. 필수값은 환경·기능별로 판단하고 DB URL의 중복 query·credential override·multi-host 우회를 검사한다. 금지 bootstrap key는 이미 import한 뒤 막았다고 주장하지 않고 ConfigData 등록 전 방어와 infra 쓰기권한을 구분한다. 만능 설정 엔진은 만들지 않는다.

검증: .agents/bin/gradle-safe compileKotlin, 기존 설정 focused test, dependencyInsight 및 격리된 진단. 실제 credentials와 원격 AWS 호출은 사용하지 않는다. 설정값을 담을 수 있는 예외 원인을 그대로 연결하지 않는다.

## step 2: test-side-effect-boundary (승인됨, 검증 중)

2026-09-09 총괄이 step 1 리뷰 후 이 step을 승인했다. 예상 파일: SchedulerConfig, AirflowProperties/클라이언트 및 수동 수집 서비스·port·오류, 메일 안전 설정 클래스, 프로필 YAML. Airflow 서비스 create 진입에서 저장 전에 거부하고 adapter에서도 HTTP 전 방어한다. SchedulerConfig 전체 예약 등록을 조건화하되 일반 요청과 실시간 알림 lifecycle은 유지한다. Mailpit endpoint는 실제 IP를 하드코드하지 않고 신뢰된 배포 입력으로 제한하며 SSM에서 안전정책을 변경하지 못하도록 한다.

리뷰 보완도 동일 step으로 승인됐다: 예약 키의 Spring relaxed 이름 차단, SSM 원문의 placeholder를 원격 응답에 한정한 공식 escape로 보존, dev/prod Flyway false 및 별도 migration 계약, dev SMTP health 유지, 합법적 보조 프로필 허용, dev/prod 공식 BindHandlerAdvisor와 marker 전용 FailureAnalyzer를 통한 값 없는 오류. 독립 테스트에서 발견한 SDK modeled exception 타입 제약에 따라 오류 subtype을 유지하는 toBuilder 정리도 승인됐다. test 파일은 독립 담당만 수정한다.

검증: 기존 scheduler/airflow/mail focused test와 compile. 독립 test 담당이 no-HTTP/no-write, 프로필 격리, 잘못된 설정 반례를 검증한다.

## step 1 실행 근거 (2026-09-08)

- dependencyInsight: Cloud AWS 4.0.2의 SDK 2.42.36 제약보다 기존 AWS SDK 2.49.6이 선택되어 auth/ssm/signin을 같은 버전으로 유지한다. 공식 AWS Java 문서와 2.49.6 ProfileCredentialsUtils 소스에서 login_session→signin 모듈, credential_process 분기를 확인했다.
- compileKotlin 성공. Hikari driver 속성 우회 검사 추가 뒤 Binder nullable Map 오류 1건을 isNullOrEmpty로 수정하고 동일 집중 검증을 통과했다.
- PropertiesBindingTest 25, LocalDatabaseConfigurationTest 4, JwtPropertiesTest 2, harness ArchitectureTest 19: 총 50개 실패/오류 0.
- /private/tmp/mat216-config-probe.Nkiryp의 throwaway fake SsmClient 진단으로 dev/prod SpringApplication ConfigData 로딩, dotted key, 한글/개행 보존, classpath import 유지와 dev 실행 URL 우선순위를 확인했다. 금지 bootstrap 키를 응답 단계에서 거부했다. 실제 AWS/DB 네트워크 client는 사용하지 않았다.
- ktlintMainSourceSetCheck 성공, git diff --check 성공. 기존 Kotlin/플러그인 deprecated warning은 범위 밖으로 유지했다.
- 기존 prod profile을 쓰는 HealthProfileConfigurationTest/ForwardedHeaderProfileConfigurationTest는 현재 가짜 env placeholder 방식이다. 원격 호출 없이 독립 test 단계에서 fake SSM fixture로 정렬해야 하므로 수정 없이 실행하지 않았다. 실제 로그인/VM 세션·SSM/RDS 검증은 미수행이다.

step 1 자체 점검: scope/의존 방향/예외 원문 비노출/단일 JDBC 형태/ConfigData 등록 전 키 제한 PASS. 원격 응답 정책, DB URL 해석, 환경 최종값 검증은 별도 책임 클래스로 분리했다. 공개 callback initialize/beforeExecution/modifyResponse/modifyException/getOrder/postProcessEnvironment 및 validate에는 한국어 입력·반환·실패 계약을 적용했다. private allowedKey/requiredValue/validateKey는 정책·보안 이유 주석, valid는 단순 검사 위임으로 별도 KDoc 생략. 전체 slice 완료/audit는 step 2와 독립 검증 후 수행한다.

## 추가 step: range-runtime-boundary (2026-09-13 승인)

최신 main `6616a10` 반영 후 사용자는 Admin이 연결한 테스트 백엔드에서는 자동·수동 수집 모두 차단하고 운영 백엔드는 기존 권한·설정에 따라 허용하도록 확정했다. 총괄은 범위 수집 접수 서비스와 Airflow 범위 클라이언트에 기존 공통 정책을 적용하는 단일 step을 승인했다.

승인 범위는 `NaraRangeCollectionRequestService`, `AirflowRangeCollectionClient`, 소유 input/output port 계약, 해당 unit/HTTP 회귀 및 기존 범위 수집 DB fixture 6파일이다. 서비스는 기존 요청 조회보다 먼저 거절하고 adapter는 POST/GET 모두 HTTP 전에 RT001을 그대로 전달한다. 허용 환경의 멱등성·예약·시간 제한·응답 판정은 유지한다. DB fixture의 정책 mock은 실제 영속성 검증을 위한 허용 조건이며 별도 회귀에서 real availability adapter의 거절과 저장소 무상호작용·HTTP 0건을 검증한다.

전체 QC session 31344 자연종료 후에만 이 step 편집을 시작했다. 해당 QC에서 확인된 `local,test` 혼합 프로필 fixture 실패는 이 step 범위가 아니며 자동 수정하지 않는다. 집중검증 후 독립 리뷰를 요청하며 전체 재실행·commit·PR은 총괄에 인계한다.

추가 step 검증 완료: session 79153의 scoped ktlintFormat 및 범위 수집 service/HTTP/PostgreSQL 집중 테스트가 2분 48초에 exit 0으로 끝났다. 실제 XML 202개 중 201개 통과, 기존 opt-in Python HTTP 1개 생략, 실패·오류 0이다. 구조 검사 19개와 서비스 8개, HTTP 6개가 포함된다. 독립 리뷰에서 R1 해결과 기존 assertion 유지가 확인됐고 신규 finding은 없었다. 이번 step self-audit는 승인계약·책임·의존·데이터·실패·프레임워크·주석·검증 무결성 모두 PASS다. 공개 계약을 소유 input/output port에 갱신하고 구현 override 두 개에는 검사 순서의 한국어 이유 주석을 남겼다. 기존 full QC 실패와 전체 slice 최종 검증은 별도 인계하며 PR 준비 완료를 주장하지 않는다.

## 추가 step: admin-notification-test-profile (2026-09-13 승인)

전체 QC에서 관리자 알림 HTTP/SQL 경계 검증 두 클래스의 `local,test` 혼합 활성화가 단일 실행 프로필 계약과 충돌했다. 사용자는 이 fixture 충돌의 해결을 승인했다. 두 클래스는 자동화 `test` 프로필 하나만 사용하며 실제 Testcontainers·인증 mock·HTTP/DB assertion을 유지한다. HTTP의 로그 비노출 검증은 기존 production logback 로딩을 보존하고 테스트 속성으로 local과 같은 root INFO/application DEBUG/jOOQ INFO 관찰 레벨을 명시한다. positive control과 비밀 sentinel 검사는 그대로이며 메서드 이름만 실제 local 실행이 아닌 동등한 로그 레벨 검증임을 나타낸다. SQL의 DEBUG 진단·원래 레벨 복원·positive control은 기존대로다. production 프로필 검증·로그 설정·공유 test 자원은 바꾸지 않는다.

집중검증은 두 클래스와 자동 포함 구조 검사로 한정하며, 통과 후 독립 리뷰와 최종 전체 QC를 인계한다.

집중검증 완료: session 17319 exit 0, 1분 34초. 실제 XML HTTP 10개·SQL 9개·구조 검사 19개 총 38개 모두 통과했고 생략·실패·오류는 없다. 기존 로그 관찰 positive control과 비노출 assertion, DB timeout·트랜잭션·예외 경계 assertion은 유지했다. self-audit는 승인범위·검증무결성·로그 관찰 조건 보존 PASS이며 production 함수 변경이 없어 production 책임·주석 변경은 N/A다. 최종 전체 QC는 독립 담당에게 인계한다.

## 추가 step: source-job-db-fixture (2026-09-14 승인)

최신 전체 QC의 유일 실패는 `NaraSourcePayloadProcessingJobPersistenceAdapterTest`의 DB fixture 접수가 새 범위 수집 정책을 만나 RT001로 거절된 것이다. 사용자와 총괄은 이 클래스의 `ManualCollectionAvailabilityPort`만 허용 mock으로 지정하도록 승인했다. 실제 DB·복구 쿼리·closed/expired row 필터·limit assertion과 production 실행 차단은 그대로 유지한다. 수정 전 실패 XML은 `/private/tmp/mat216-source-job-fixture-failure.xml`에 보존했다. 이 클래스 집중검증과 독립 리뷰 후 소스 동결 및 최종 전체 QC 준비 완료를 독립 검증 담당에 통보한다.

집중검증 완료: session 5656 exit 0, 1분. 실제 XML 대상 15개와 구조 검사 19개 총 34개가 생략·실패·오류 없이 통과했다. 승인한 import/mock/주석 4줄 외 테스트 본문은 무변경이며 production 변경도 없다. step 자체 승인범위·검증무결성·DB 계약 유지 self-audit PASS, production 함수 주석은 변경 없음으로 N/A다.

## 추가 step: cleanup-expiry-coverage (2026-09-14 승인)

전체 기능·마이그레이션 검증 통과 뒤 coverage 기준 미달이 확인된 원본 cleanup 저장소와 합치기 만료 서비스의 미실행 계약을 검증한다. 사용자·총괄은 `CompanyDocumentOcrJobPersistenceAdapterTest`의 실제 DB source cleanup identity 조회/불일치 거절/정확한 1회 완료/반복·없음 결과 보강 및 신규 `ProcessCompanyMergeExpiryServiceTest`의 고정 Clock 전달·true/false 보존·예외 전파 검증을 승인했다. production·coverage 기준·제외·스케줄러는 바꾸지 않는다. 원본 전체 XML·migration XML·JaCoCo 보고서를 `/private/tmp/mat216-coverage-before.hl4Lnv`에 보존했다. 집중검증·독립 리뷰 통과 후 소스 동결 및 최종 전체 QC를 인계한다.

집중검증 완료: 신규 cleanup의 초기 직접 pending SQL fixture는 lifecycle constraint 때문에 실패하여 실제 OCR claim·완료 경로로 정정했다. 제약은 그대로 유지했다. session 6027 exit 0, 55초, DB 27개·expiry 2개·구조 19개 총 48개가 생략·실패·오류 없이 통과했다. 승인범위·검증무결성·DB 불변식·시각/결과/예외 계약 self-audit PASS, production 함수 변경이 없어 production 주석은 N/A다. 전체 coverage 판정은 최종 QC 담당에게 인계한다.

## 비범위·위험·인계

## 추가 step: discovery-service-coverage (2026-09-14 승인)

CI 34824064335의 일반·마이그레이션·build 통과 뒤 최신 main에서 추가된 `DiscoverFinalizedCompanyMergeCleanupService` 직접 검증 공백(라인 75%)을 보완한다. 승인 범위는 신규 동일 이름 ServiceTest와 계획이며 production·coverage 기준·제외·기존 assertion은 변경하지 않는다. 고정 Clock의 offset/nanosecond와 limit 정확 전달·호출 1회·등록 건수 0/양수 보존·동일 예외 전파를 검증했다. 첫 집중 실행은 일반 interface를 lambda로 만든 fixture 컴파일 오류로 실패하여 명시 object override로 정정했다. session 85808의 동일 집중 검증이 exit 0, 35초에 끝났고 실제 XML 신규 2개+구조 19개 총 21개 모두 통과했다. 해당 클래스 JaCoCo는 LINE 4/4, INSTRUCTION 20/20, METHOD 2/2이다. 승인범위·시험계약·검증무결성 self-audit PASS, production 변경 없음으로 함수 문서 N/A. 최종 CI와 PR 반영은 총괄 책임이며 focused 통과를 전체 검증 통과로 간주하지 않는다.

AWS/VM/infra repo 변경, 비밀값 조회·생성, DB schema/비즈니스 정책 변경, Airflow/AI/Backend 배포는 하지 않는다. MAT-181 추가 scheduler는 이 branch에 없으므로 merge 시 공통 guard 적용을 확인한다. 모든 Gradle은 .agents/bin/gradle-safe 공통 lock을 사용한다. step 완료 후 승인을 만료시키고 총괄에게 결과를 보고한다. 모든 production 함수의 한국어 계약 주석, 책임 응집도와 보안 경계를 self-audit한다. 최종 full test/review/inspect 및 장기 문서 갱신 여부는 독립 단계에 인계한다.

## step 2 self-audit 초안 — 완료 판정 아님

2026-09-09 production 동결 시점의 정적 점검이다. 최종 컴파일·집중 검증 및 독립 리뷰 결과를 받기 전에는 구현 완료로 판정하지 않는다.

현재 독립 검증 전달 근거: 집중 140개 중 139개 통과, 혼합 프로필 fixture 1개는 test 담당이 수정했다. SSM literal/Binder 소비, alias, SDK 오류 타입·로그, Mailpit, scheduler, Airflow 경계가 이 집중 검증에 포함됐다. 전체 clean build는 main lint 5건에서 중단됐고 승인된 두 runtime 파일의 줄바꿈만 수정했다. 이후 우리 client 종료와 공통 실행 상태를 총괄·test 담당이 정리 중이므로 구현 담당은 신규 Gradle을 실행하지 않는다. 전체 build/coverage 통과를 아직 주장하지 않는다.

| 항목 | 현재 근거 / 남은 확인 |
| --- | --- |
| 승인 계약 | dev/prod 직접 import, 환경 DB 검사, Airflow no-write/no-HTTP, 전체 scheduling switch, Mailpit trusted 입력을 각각 소유 클래스에 구현했다. 최종 실행 검증 대기. |
| 범위 | 기본 MAT-181 worktree와 AWS/VM/infra를 변경하지 않았다. spring.factories는 승인 plan에 있고 Linear allowed_files 명시 보완을 총괄에 요청했다. |
| 책임·의존 방향 | runtime의 ConfigData 응답/최종 환경/DB URL/메일/바인딩 진단을 분리했다. application은 AvailabilityPort만 호출하고 HTTP 구현을 참조하지 않는다. |
| 데이터 불변식 | create 첫 진입에서 비활성을 거절하여 기존 멱등성·저장·감사·이벤트 흐름 전에 차단한다. 스키마·SQL 변경 없음. |
| 실패·수명 | 비활성 adapter는 RestClient 지연 생성 전 거절, RT001은 기존 일시실패 재시도 대상이 아니다. 기존 HTTP timeout/retry/transaction은 유지. |
| 외부·프레임워크 | CloudAWS customizer, SDK modeled exception, Spring placeholder, relaxed key, MailProperties typed bind, Binder advisor/FailureAnalyzer를 실제 의존성 소스로 확인했다. 최종 오류 로그 검증 대기. |
| 유지보수 | policy 오류 코드와 availability port를 하나씩 추가하고 기존 수집 서비스 변경은 진입 guard로 제한했다. 응답 escape는 SSM 전용이며 전역 resolver를 교체하지 않는다. |
| 검증 무결성 | 테스트 파일은 독립 담당 소유, production 동결 후 독립 fake SSM 검증 중이다. 초기 subtype 오류를 숨기지 않고 부모 승인 하에 수정했다. |
| 남은 위험 | 실제 IAM login/VM 세션·인증서 파일·네트워크 및 DB 권한은 배포 검증 전이다. SDK 소스 지원 확인을 실제 운영 인증 성공으로 표현하지 않는다. |

함수별 주석 점검 초안:

- ParameterStoreBootstrap.initialize, ParameterStoreBoundaryInterceptor.beforeExecution/modifyResponse/modifyException: framework callback의 입력·출력·경로 실패/비밀값 정책 KDoc 있음. private allowedKey는 정규화 우회 방지 이유 주석.
- ParameterStoreLiteralValues.escape: 원문·escape 소비 계약 KDoc, private hasClosingBrace는 미완결/중첩 문법 이유 주석.
- RuntimeConfigurationEnvironmentPostProcessor.getOrder/postProcessEnvironment: 실행 시점·프로필·필수값·실패 계약 KDoc. private requiredValue/validateKey는 오류 원문 제거 이유, final값 검사 단계는 본문 주석. Hikari relaxed 키 누락 후보는 실제 SpringApplication의 ConfigurationPropertySources attach 후 getProperty가 동일 별칭을 검출한다는 독립 재현으로 기각하여, 불필요한 Binder 조회 변경을 복원했다.
- RuntimeDatabaseBoundary.validate: DB/계정/TLS 및 물리 격리 한계 KDoc. private valid는 고정 키 오류의 단순 check 위임이므로 상세 KDoc 생략.
- NonProductionRuntimeBoundary.validate: off 정책과 실패값 비노출 KDoc. private validateMail/executionValue는 신뢰된 실행 원천·자동화 포트·SSM 정책 우회 차단 이유 주석.
- RuntimeConfigurationBindingSafety.runtimeConfigurationBindHandlerAdvisor: 서버 failclosed/성공 위임 KDoc. 익명 onFailure framework callback에도 입력·실패·원인값 미연결 KDoc을 보완했다.
- RuntimeConfigurationBindingFailureAnalyzer.getOrder/analyze: marker 전용 순서·입력·안전한 결과 KDoc.
- ManualCollectionAvailabilityPort.requireAvailable: 저장 전 거절 계약 KDoc. AirflowAvailabilityAdapter.requireAvailable은 이 application-defined 계약을 그대로 구현하여 KDoc 반복 생략.
- 두 수동 수집 service.create: 소유 input port의 비활성 오류·결과·입력 계약을 갱신했고 구현에는 저장 전 검사 순서 이유만 둔다.
- 두 Airflow client.trigger: 소유 output port의 RT001/no-HTTP 계약을 갱신했고 구현에는 재시도/복원 경로의 방어 이유를 둔다.
- AirflowProperties.toString: 비밀값 비노출 반환 계약 KDoc. 초기화 블록은 활성 상태에서만 검사한다는 클래스 계약/실행 문서와 연결한다.
- SchedulerConfig.lockProvider는 본문·호출 계약을 변경하지 않은 기존 함수다. 전체 @EnableScheduling 등록 조건만 변경했다.
