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

## 이전 CI 복구 조사: pin-official-minio-image — 아래 임시 비활성화 결정으로 대체

사용자는 MinIO를 합성 데이터만 사용하는 테스트용으로 유지하고, 공식 이미지를
검증하여 버전과 digest를 고정한 뒤 기존 검증·PR 병합·MAT-234 복원을 진행하도록 승인했다.
현재 태그의 Quay manifest 조회가 실패하며 CI 두 회차 모두 MinIO 컨테이너 초기화에서
실패했다. 로컬 캐시 성공을 신규 다운로드 가능성의 근거로 사용하지 않는다.

- 범위: MinioPresignedPutIntegrationTest.kt 및 CompanyDocumentUploadFlowIntegrationTest.kt의
  이미지 참조, 이 계획의 근거 기록. production/API/DB/AWS/VM 설정 변경 없음.
- 공식 배포 경로의 manifest와 linux/amd64·arm64 지원을 확인하고 가능하면 동일 버전·내용을
  유지한다. 검증되지 않은 제3자 이미지나 latest 태그를 사용하지 않는다.
- HTTP PUT·서명 변조·체크섬·버전·정확한 삭제·DB/OCR 연계 assertion은 제거하거나 완화하지 않는다.
- focused: 위 두 테스트를 자격증명 없는 gradle-safe 환경에서 실행한다.
- inspect: 전체 clean build 및 coverage 검증, 새 커밋의 GitHub CI 통과 후에만 병합한다.
- 유지보수 중단된 MinIO는 테스트용 임시 선택이며 digest는 무결성을 고정할 뿐 향후 배포
  가용성이나 보안 업데이트를 보장하지 않는다. 실제 자격증명·고객 데이터는 넣지 않는다.
- 새 capability·HTTP 계약·도메인·스키마·transaction 변경은 없어 해당 설계 항목은 N/A다.
  실패 시 이미지 참조 변경만 되돌릴 수 있으며 원본 OAuth stash는 유지한다.

### 원격 가용성 확인 결과 — 당시 조사 기록

- Docker Hub의 기존 태그와 로컬 캐시에 기록된 digest 조회는 denied/unauthorized.
  Quay 기존 태그·digest 및 마지막 정식 릴리스 후보도 manifest 접근 불가.
- 로컬에는 기존 arm64 이미지가 있지만 이를 CI의 amd64 다운로드 성공 근거로 쓸 수 없다.
- 공식 README는 source-only 배포와 유지보수 종료를 명시한다.
  https://github.com/minio/minio
- 현재 확인한 공식 경로에서 사용할 이미지 manifest를 확보하지 못했다. 영구 삭제나
  원인 자체는 단정하지 않는다. 제3자 이미지, assertion 완화, 검사 우회는 하지 않는다.
- 코드 변경·Gradle 재실행·추가 push·병합·rebase는 수행하지 않았다.
  MinIO를 계속 쓰기 위한 자체 테스트 이미지 빌드/CI 변경은 승인 범위 확장이므로
  사용자 결정 전에는 진행하지 않는다. 변경된 로컬 파일은 이 계획뿐이다.

## 2026-09-26 승인 변경: temporarily-disable-minio-tests

사용자가 실제 MinIO를 사용하는 테스트만 임시 비활성화하고 복구 이슈를 등록하도록
명시적으로 요청했다. 이미지 교체·자체 빌드 대신 이 최소 변경을 PR #109에 포함한다.
복구 추적: https://linear.app/mate-pjt/issue/MAT-236

- 두 클래스(MinioPresignedPutIntegrationTest, CompanyDocumentUploadFlowIntegrationTest)에만
  JUnit @Disabled를 붙이고 사유에 MAT-236을 남긴다. 기존 테스트 본문과 assertion,
  컨테이너 정의는 보존한다. 전체 Gradle/CI 제외 설정이나 coverage 기준은 변경하지 않는다.
- 실제 MinIO 기반 테스트 3건은 skip으로 명시한다. non-MinIO S3 단위·회사 문서 서비스·DB
  테스트는 그대로 실행한다. 이 검증들이 실제 서버와의 서명·checksum·version 및 DB/OCR
  통합 검증 공백을 완전히 대체한다고 주장하지 않는다.
- 승인 파일은 위 두 테스트 파일과 implementation_plan.md다. production 함수·HTTP·DB
  스키마·의존성·AWS/VM 변경은 없으므로 관련 설계와 함수 주석 변경은 N/A다.
- focused: 두 클래스 및 S3CompanyDocumentStorageAdapterTest를 gradle-safe로 실행하여
  정확히 3건 skip과 나머지 테스트 실행을 확인하고 ktlintCheck를 수행한다.
- inspect: 전체 clean build와 coverage 검증 및 PR CI를 확인한다. 결과는 통과 수와
  의도적 skip 수를 분리해 보고한다. CI 통과 뒤 기존 승인대로 dev 병합·MAT-234 rebase·
  OAuth 잔여 작업 복원을 진행하며 원본 stash와 logs는 보존한다.
- rollback은 두 @Disabled와 import 제거다. 재활성화 완료는 MAT-236에서 별도 검증하며
  이번 PR 병합으로 MAT-236을 닫지 않는다. Wiki Update Check는 NOT_REQUIRED다.

### 임시 비활성화 focused 검증과 self-audit

- focused + ktlintCheck: BUILD SUCCESSFUL (1분 39초). 17건 중 S3 adapter 14건 실행 통과,
  MinIO 두 클래스 3건만 skip, 실패·오류 0. 테스트 XML에서 직접 확인했다.
- 독립 리뷰: actionable finding 0. 실제 MinIO 컨테이너 의존 클래스는 두 개뿐이며,
  class-level Disabled가 beforeAll의 이미지 pull을 차단한다. 테스트 본문·assertion·
  컨테이너 정의·Gradle/CI/coverage 기준은 변경하지 않았다.

| Audit | 판정과 근거 |
| --- | --- |
| Approved contract | PASS — 사용자 승인대로 MinIO 2클래스 3건만 일시 비활성화, MAT-236 등록 |
| Scope | PASS — 테스트 파일 2개 각각 import+annotation 2줄, 계획 기록만 변경 |
| Responsibilities / Dependency direction | N/A — production 책임 및 의존 방향 변경 없음 |
| Data and invariants | PASS — 업무 코드·기존 assertion·합성 데이터 보존 |
| Failure and lifecycle | PASS — 클래스 단위 skip으로 컨테이너 시작 전 중단, 다른 컨테이너 테스트 보존 |
| External/framework contract | PASS — 실제 JUnit 실행 결과 3건 skip, 나머지 S3 14건 통과 |
| Function documentation | N/A — 변경된 production 함수 없음; 테스트 annotation에 복구 이슈와 이유 명시 |
| Maintainability | PASS — 전역 제외 없이 두 annotation 제거로 복구 가능 |
| Validation integrity | PASS — skip과 실행 통과를 구분; 승인된 검증 공백 외 assertion 변경 없음 |
| Residual risk | PASS — 실제 MinIO 통합 검증 공백을 MAT-236과 PR에 명시; 완전 검증 주장 안 함 |

## 2026-09-26 재개 승인: verify-storage-adapter-delegation

사용자가 MinIO 없는 단위 테스트 보완과 검증, PR #109 병합, MAT-234 rebase 및
기존 작업 복원을 이어서 진행하도록 승인했다. 로그인·다중 frontend origin 동작은
이 작업에서 새로 구현하지 않으며 사용자가 후속으로 이어서 한다.

- 직전 전체 QC: 일반 5,175건 및 migration 208건 실행 통과, 의도적 skip 총 4건.
  전체 판정은 FAIL이다. S3CompanyDocumentStorageAdapter의 LINE coverage가 2/6으로
  80% 기준에 미달했다. 기존 14개 S3 단위 테스트는 주로 gateway를 직접 검증하고,
  이제 비활성화한 MinIO flow가 네 위임 메서드의 실행을 담당하던 것이 원인이다.
- 대안인 coverage 기준 완화나 클래스 제외는 사용하지 않는다. production 코드는 그대로
  두고 S3CompanyDocumentStorageAdapterTest.kt와 이 계획만 추가 편집한다.
- 승인 matrix: 네 메서드가 정확한 document/version/시각·command·location을 gateway에
  한 번 전달하고 반환값을 보존하는지 검증한다. 조회 Missing, 삭제 false, gateway 오류
  전달도 검증하여 호출만 실행하는 coverage 보충이 되지 않게 한다.
- Plain JUnit과 gateway mock을 사용하고 실제 adapter를 검증한다. AWS·MinIO·네트워크와
  Spring Boot context는 추가하지 않는다. 기존 테스트와 assertion을 그대로 유지한다.
- focused: 위 S3 단위 테스트와 비활성화한 두 MinIO 클래스를 gradle-safe로 실행하고
  ktlintCheck를 수행한다. inspect에서 전체 clean build 및 coverage를 다시 확인한다.
- 새 API·도메인·DB·의존성·transaction·보안 정책·production 함수 변경은 없어 N/A다.
  실제 MinIO 통합 공백은 MAT-236에 남으며 단위 테스트가 이를 대체하지 않는다.
- 승인된 전체 전달 범위는 최신 MAT-235 allowed_files의 39개 경로다. 기존 36개 설정
  경로와 MinIO 2개, 이번 위임 단위 테스트 1개만 PR에 포함한다. logs와 원본 stash는 유지한다.
- rollback은 이번 단위 테스트 추가만 제거하는 것으로 분리 가능하다. coverage gate가
  다시 실패하면 검사 완화 없이 원인·승인 범위를 확인한다.

### 위임 단위 테스트 matrix 결과와 self-audit

- focused + ktlintCheck: BUILD SUCCESSFUL (57초). S3 단위 테스트 21건 실행 통과,
  MinIO 두 클래스 3건 skip, 실패·오류 0. 최신 XML을 직접 확인했다.
- 추가 7건은 업로드 위치·티켓·object 조회·정확한 버전 삭제의 입력과 반환값을 검증한다.
  Missing, false, 원래 저장소 오류가 다른 결과로 바뀌지 않는지도 확인했다.
- 독립 리뷰: actionable finding 0. 실제 adapter와 mock gateway 경계가 맞고,
  정확한 인자·한 번 호출·반환 결과·오류 보존 assertion을 확인했다.
- Approved contract / Scope / Validation integrity: PASS — 승인된 기존 테스트 파일 하나에
  7건만 추가, 기존 assertion·production·Gradle·CI·coverage 기준은 변경하지 않았다.
- Responsibilities / Dependency direction / Function documentation: N/A — production 변경 없음.
- Residual risk: 실제 MinIO의 서명·checksum·version·DB/OCR 통합 검증 공백은 그대로이며
  MAT-236에서 복구한다. 단위 테스트 통과를 실제 저장소 통합 성공으로 간주하지 않는다.
- 최종 전달 경로 대조: 승인 39개와 실제 39개 일치, scope_violation: 0.
- 새 bootJar에는 application.yml, config/application-api.yml, application-dev.yml,
  application-prod.yml만 있고 테스트 YAML은 없다. 셸 문법·diff check 통과.
- 원본 MAT-234 branch와 stash 존재 및 OAuth 복원 대상이 저장소 테스트 3개와 겹치지
  않음을 독립 확인했다. 전체 stash 덮어쓰기 없이 잔여 변경만 복원한다.
- 최종 전체 QC: BUILD SUCCESSFUL (24분 56초). 일반 5,186건 발견 중 5,182건 실행
  통과·4건 skip(승인 MinIO 3건 + 기존 opt-in 1건), 실패·오류 0, 745 suite.
  migrationTest 208건·55 suite는 전부 실행 통과, skip·실패·오류 0.
  clean/build/lint/coverage gate 모두 PASS. 검증 기준은 그대로 유지했다.
  위임 adapter LINE coverage는 6/6(100%)으로 확인했다.
- 최종 독립 리뷰 actionable finding 0. test_pass: true. Wiki Update Check는 위 근거대로
  NOT_REQUIRED다. GitHub 최신 commit CI·병합·MAT-234 복원은 후속 확인으로 구분한다.
