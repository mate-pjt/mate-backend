---
status: approved
readiness: ready
active_track: MAT-235-runtime-profile-cleanup
linear_issue: MAT-235
repository: mate-backend
parent_issue: none
---

# 실행 설정 정리 — 독립 PR 추출 계획

범위 원천: https://linear.app/mate-pjt/issue/MAT-235

## 승인과 작업 경계

사용자가 이미 승인하여 구현된 YAML 정리만 MAT-234 로그인 작업에서 분리하고,
독립 검증 후 dev 대상 PR 생성·병합, MAT-234 복귀·rebase·로그인 변경 복원을 요청했다.
이 계획은 PR #108 이후 남아 있던 실행 설정 정리의 전달 절차다.
새 기능 설계나 로그인 기능 변경, 실제 AWS/VM 수동 적용은 포함하지 않는다.

원본은 stash `6e97278ca31240cdc58f8e0e38e0b030b125e383`에 보존했다.
순수 설정 32개와 혼합 파일 4개를 추출한다. OAuth 전용 47개 파일 및 혼합
파일의 허용 origin 목록 동작은 MAT-234에 남긴다. logs와 과거 stash는 건드리지 않는다.

## 승인된 coding step: extract-config-only

- 공통 application-api.yml에는 환경 공통 정책과 기본값만 둔다.
- dev/prod가 환경 정책과 필수 SSM import를 소유하고 연결 풀·Flyway 값을 유지한다.
- local 설정을 제거하고 개발 실행기는 dev를 기본으로 사용한다.
- 자동 테스트는 src/test/resources/application-test.yml 합성 설정으로 격리한다.
- 필수 원격 설정의 빈 문자열/localhost 대체값을 제거한다. 공통 기본값을
  프로필에서 의도적으로 덮어쓰는 것은 허용하며 최종 적용값으로 검증한다.
- 혼합 테스트에서는 기존 단일 frontendOrigin과 프록시 설정의 실제 바인딩만
  검증한다. allowedFrontendOrigins 필드와 관련 OAuth 테스트는 포함하지 않는다.
- 운영 메일은 현재 SMTP 계약을 유지한다. SES 전환은 MAT-233 후속 범위다.

예상 파일: .agents/bin/dev-server, .agents/bin/workflow-self-test,
mate-api/src/main/resources/** 중 승인된 YAML·logback,
RuntimeConfigurationEnvironmentPostProcessor.kt,
기존 local→test 전환 테스트 및 RuntimeProfileLayoutTest.kt,
RuntimeParameterStoreConfigDataTest.kt, src/test/resources/application-test.yml,
ops/runtime-configuration.md, implementation_plan.md. 실제 36개 경로를 검증한다.

## 위험, 실패 및 rollback

SSM 필수 값 누락·원격 정책 주입·local 프로필 사용은 명시적으로 실패해야 한다.
비밀값을 환경변수나 저장소에 복사하지 않는다. 합성 테스트는 실제 AWS/VM
실행 검증을 대체하지 않는다. API·DB migration·권한·OAuth 동작은 바꾸지 않는다.
dev 병합은 기존 테스트 배포 CI를 시작할 수 있다. 운영 main은 변경하지 않는다.
실패 시 이 설정 PR만 revert할 수 있으며 OAuth 원본 백업은 계속 보존한다.

## 검증과 전달

1. 추출 diff와 36개 경로 대조, OAuth production 및 fixture 변경 부재 확인.
2. 설정·scheduler·앱 기동 focused 테스트와 lint, bootJar 내용 검사.
3. 독립 리뷰: 설정 소유권, 실제 바인딩, 필수 원격값, 테스트 격리, 로그인 분리.
4. 최종 QC:
   `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`
5. 셸 문법·launcher 기본 프로필 계약 및 YAML 구조 확인.
6. Wiki Update Check 후 ELI5 HTML과 PR decision document 제공.
7. 사용자 승인에 따라 commit·push·PR, clean CI 확인 후 dev 병합.
8. MAT-234를 origin/dev 위로 rebase하고 원본 OAuth 잔여 변경만 복원.
   원본 47개 OAuth 파일의 Git blob 및 혼합 파일 잔여 diff를 대조한다.

AWS 자격증명을 제거한 합성 테스트 환경으로 Gradle 검증하며 모든 호출은
공유 잠금이 있는 gradle-safe로만 실행한다. 검증 결과는 완료 후 추가한다.

## 추출 검증과 구현 self-audit

- focused: 설정 전체·앱 기동·두 scheduler 테스트 208개, 29 suite,
  실패·오류·skip 0. bootJar 및 ktlintCheck 통과(4분 17초).
- 배포 JAR의 YAML은 공통 두 파일과 dev/prod만 포함한다. test YAML은 없다.
- YAML 5개는 단일 문서·중복 키 없음. 셸 문법과 diff whitespace 검사 통과.
- 독립 리뷰: actionable finding 0. OAuth 전용 47개 누출 없음,
  순수 설정 32개 원본 일치, 혼합 4개 분리 확인.

| Audit | 판정과 근거 |
| --- | --- |
| Approved contract | PASS — 승인된 공통/프로필 분리·local 제거·원격 필수값 계약 추출 |
| Scope | PASS — 설정 36개 경로. OAuth 기능·외부 환경·의존성 변경 없음 |
| Responsibilities | PASS — 환경 정책은 프로필, 공통 기본값은 API YAML, 합성 값은 test resources |
| Dependency direction | PASS — runtime 설정 경계 외 production 계층 변경 없음 |
| Data and invariants | PASS — dev/prod 연결 풀·Flyway·메일 정책 유지, 원격 필수 키 검사 유지 |
| Failure and lifecycle | PASS — local 명시적 거부, dev/prod 필수 SSM 실패 계약 유지 |
| External/framework contract | PASS — 실제 Spring Config Data와 AuthenticationHttpProperties 단일 origin 바인딩 검증 |
| Function documentation | PASS — 변경 함수 postProcessEnvironment의 callback KDoc에 프로필·입력·실패 의미 반영; 기존 필수값 검사 흐름 주석 유지 |
| Maintainability | PASS — 공통 YAML의 환경 문서 제거, 테스트 설정 배포 제외 |
| Validation integrity | PASS — 분리된 상태로 208개 직접 실행; mixed tree 결과 재사용 안 함 |
| Residual risk | PASS — 실제 AWS·VPN·VM·운영 기동/메일/OCR는 이번 합성 검증 범위 밖 |

## Wiki Update Check

NOT_REQUIRED
- 기존 규칙 재사용: Backend가 실행 설정을 소유하고 비밀값을 원격에서 받는다.
- code·test·repo 운영 문서 소유: 정확한 프로필명·YAML 배치·필수 키·개발 실행기 계약.
- 장기 문서 유효 근거: mate-docs 시스템 개요의 논리 구성은 변하지 않으며,
  환경별 배포·비밀 관리는 해당 저장소 설정과 운영 계약에 위임한다.
