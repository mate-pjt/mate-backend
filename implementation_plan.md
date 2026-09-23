---
status: approved
readiness: ready
active_track: MAT-235-dev-parameter-store-yaml
linear_issue: MAT-235
repository: mate-backend
parent_issue: none
---

# MAT-235 Parameter Store 기반 실행 설정 정리

범위 원천: https://linear.app/mate-pjt/issue/MAT-235

## 현재 승인과 작업 경계

사용자는 Mac dev, VM dev, VM prod 실행에 필요한 Parameter Store 인프라와
Backend 설정을 설명과 합의를 거쳐 완성하도록 요청했다. 전체 구현을 일괄
승인한 것은 아니다. 현재 합의된 첫 coding step은 프로필 파일 분리다.
MAT-234 변경은 stash 7e7bd968453f5c237f3833044867b65025f9dc68에 보존했다.
사용자가 이 계획을 확인하고 “오케이”로 첫 단계 진행을 승인했다.
승인은 아래 split-profile-imports에 한정하며 이전 workflow 승인을 재사용하지 않는다.

## 첫 단계: split-profile-imports

- 대상: mate-api/src/main/resources/application.yml,
  application-dev.yml, application-prod.yml.
- application.yml의 dev/prod 문서에서 Parameter Store import와 enabled
  설정을 각 프로필 전용 파일로 옮긴다. 프로필 파일에서는 on-profile을
  반복하지 않는다. 공통 classpath import와 기본 enabled=false는 유지한다.
- 경로 /mate/test/backend/, /mate/prod/backend/ 및 필수 로딩 동작을 유지한다.
- DB·메일·API YAML, Kotlin, local/test 프로필, 원격 Parameter Store,
  Infra 파일, MAT-234 허용 Origin 기능은 이 단계에서 변경하지 않는다.
- 검증: git diff --check와 YAML 구조/이동 전후 값 비교. Spring Config Data의
  실제 로딩·우선순위 보존은 별도 focused 검증 전에는 확인됐다고 보고하지 않는다.
- Gradle 검증이 필요하면 .agents/bin/gradle-safe만 사용한다.
- 롤백: 승인된 세 파일의 분리 변경만 역패치한다. stash는 적용/삭제하지 않는다.

## 후속 설계 대상 — 편집 승인 아님

## 추가 승인: prod-startup-flyway

사용자는 운영 백엔드 기동 시 미적용 Flyway migration을 자동 적용하도록 승인했다.
application-prod.yml에 spring.flyway.enabled=true를 명시하고 기존
config/application-db.yml의 prod 문서에 있는 false를 제거해 선언을 단일화한다.
dev/local 설정, 연결 풀 수치와 baseline 설정은 바꾸지 않는다.
YAML 구조 및 중복 선언 부재를 정적으로 확인한다. 실제 DB 실행은 하지 않는다.
Infra의 운영 CLI false와 DB 앱 계정 권한/테이블 소유권 조정은 별도 저장소
변경으로 남으며, 이 YAML 변경만으로 운영 실행이 준비되었다고 판단하지 않는다.
MAT-235 후속 검증에서 실제 기동 및 migration 실패 시 트래픽 전환 방지를 확인한다.

## 이후 설계 대상 — 편집 승인 아님

## 사용자 위임: consolidate-server-profiles

사용자는 운동 중 추가 질의 없이 합의 범위의 코드 정리와 검증을 진행하고,
복귀 후 결과를 설명받기로 했다. 실제 AWS/VM/DB 변경과 새 비밀값 선택은 제외한다.
dev/prod DB 연결 풀과 메일 동작 설정을 각 프로필 파일로 이동한다.
기존 local/test는 대체 실행 검증 전까지 보존한다. prod Flyway=true 외 기존
설정값은 유지한다. 실제 Config Data focused test로 원격값 로딩과 import,
dev/prod 정책을 검증한다. API 동작·OAuth 다중 프론트 구현·SES 전환은 제외한다.
검증 명령: .agents/bin/gradle-safe test --tests '*global.config.runtime.*Test'
-Pkotlin.daemon.jvmargs=-Xmx4g. 공유 잠금을 우회하지 않는다.
추가 운영자 실행 안내는 ops/에 두며 실제 운영 검증과 구분한다.

## 미승인 외부 적용 및 후속 기능

## 추가 승인: remote-mail-port (2026-09-23)

사용자가 SMTP 포트도 Parameter Store에서 관리하도록 승인했다. dev/prod YAML의
중복 포트를 제거하고 현재 SMTP 구현의 필수 원격 키에 spring.mail.port를 추가한다.
합성 SSM fixture와 포트 로딩/누락 회귀를 갱신한다. 자동화 local/test 포트는 유지한다.
SES 전환 후 prod의 SMTP 필수 검사를 제거하는 책임은 MAT-233에 인계한다.
실제 SSM 값 변경/비밀값 조회는 하지 않으며 runtime focused 테스트로 검증한다.

## 추가 승인: yaml-owned-pool (2026-09-23)

사용자가 dev 최대/최소유휴 5/1, prod 10/2를 프로필 YAML에서 단독 관리하도록
승인했다. 기존 VM 배포의 유효 수치는 유지하고 Mac dev 기본값은 낮춘다.
Backend YAML 두 파일과 Config Data 회귀 기대값을 수정한다. 연계 Infra의
deploy.py 및 공통 Compose에서 pool 덮어쓰기를 제거하고 계약 테스트를 맞춘다.
실제 설치·배포는 하지 않는다. focused 검증은 Backend runtime 테스트와
Infra tests/test_deploy.py, tests/test_ops_contract.py로 수행한다.

## 2026-09-22 구현 중간 점검

- PASS (현재 단계): dev/prod SSM import, DB pool, 메일 동작 설정을 프로필 파일로 이동.
  공통 import와 원격 필수 키 검사를 유지했다. prod Flyway 활성화는 사용자 승인 변경이다.
- PASS (범위/책임): production Kotlin/API/DB schema와 기존 stash는 변경하지 않았다.
  YAML 설정 소유 위치만 정리했고 local/test 및 API 정책은 보존했다.
- PASS (focused validation): 실제 Spring Config Data + 합성 SSM 경계 테스트 98개 통과.
  Mac 실행 입력이 endpoint만 덮어쓰고 DB/OAuth 비밀값은 원격에 남는 회귀를 추가했다.
  중간 테스트 입력 중복 실패를 수정한 뒤 전체 focused 테스트를 다시 통과했다.
- PASS (Infra 별도 확인): 배포/계약 테스트 42개 통과. 실환경 적용은 하지 않았다.
- N/A (production 함수 주석/계층): 이 Backend 단계는 production 함수 추가/변경이 없다.
- 미완료 (전체 계약): 실제 Mac/VM/prod 기동 검증 불가. 운영 SSM은 DB 키 3개뿐이며
  Mac의 VPN DB/SMTP 접속 거절, OCR timeout, VM SSH 비대화형 인증 실패를 확인했다.
  운영 권한·테이블 소유권, MAT-233/234, local launcher와 HTTPS 결정이 남아 있다.
- 검증 한계와 복귀 후 점검 순서는 ops/runtime-configuration.md 및 MAT-235에 기록했다.
  이 기록은 독립 test/review 완료나 전체 이슈 완료를 뜻하지 않는다.

DB·메일·API 설정 출처, 로컬 실행 입력과 원격값 우선순위, 운영 격리,
불필요한 local 경로와 launcher 정리, 안전한 비밀값 공급, 환경별 기동 검증을
사용자와 기능별로 합의한다. Infra 변경은 별도 저장소에서 수행하며
Pulumi 적용/운영 변경은 계획과 영향 확인 후 승인받는다.
dev/local 프론트 허용 목록의 공급 계약은 MAT-234와 연결하되,
로그인 복귀 대상 선택 기능은 이 첫 단계에 섞지 않는다.

## 이전 계획 보관 — 현재 작업의 승인 근거가 아님

아래 MAT-231 기록은 이 브랜치의 기준 커밋에 있던 과거 작업 기록이다.
현재 실행 범위와 승인 상태는 위 MAT-235 계획만 따른다.

# MAT-231 Backend dev 검증 이미지와 VM 테스트 배포 (과거 기록)

## 승인 근거와 현재 gate

범위 원천은 [Linear MAT-231](https://linear.app/mate-pjt/issue/MAT-231)이다. 2026-09-14 이슈 본문과 이 구현 작업의 전달 메시지에서 CI/CD 설계 및 별도 구현 작업 생성 승인을 확인했다. 위 metadata는 승인된 설계의 구현 준비 상태이며, 아래 전체 구현 전략과 각 coding step의 편집 승인까지 의미하지 않는다.

- branch: `codex/MAT-231-backend-dev-cicd`
- 기준 commit: `de13c28` (MAT-216 merge), 최초 사용자 diff 없음.
- 이전 MAT-216 계획과 승인은 재사용하지 않는다. 이 파일은 MAT-231 계약을 새로 옮긴 것이다.
- 전체 전략 `verified-image-test-deploy`: 사용자의 “진행해줘”로 승인됨.
- step 1 `hosted-verification-runtime`: 사용자의 “진행해줘”로 승인, 구현·focused validation 완료.
- step 2 `publish-digest-deploy`: 사용자의 “다 진행해줘”로 나머지 구현·로컬 검증 승인, 구현 완료.
- 코드 적용 주체: 현재 MAT-231 구현 에이전트. commit/push/PR/원격 dev 생성/VM 실행/Linear 상태 변경은 승인 범위 밖이다.

## 확정된 흐름과 책임

PR은 GitHub-hosted runner에서만 검증한다. dev push는 동일 workflow run의 검증을 통과한 동일 commit bootJar를 GHCR 이미지로 게시하고, 게시 결과의 불변 digest만 VM 테스트 배포에 전달한다. main push 검증은 유지하고 운영 자동 배포는 추가하지 않는다. API, DB schema, Kotlin 제품 동작은 변경하지 않는다.

Backend는 검증 workflow와 재현 가능한 최소 이미지 빌드 컨텍스트를 소유한다. 이미지에는 Java 21, AWS RolesAnywhere aws_signing_helper 1.8.5, UID/GID 10001이 필요하다. 인프라의 `ops/runtime/Dockerfile`, `.dockerignore`, `ops/compose/backend.yaml`, `ops/deploy.py`는 읽기 전용 계약이다. Gradle 및 Testcontainers는 hosted 검증 단계에서만 실행한다.

VM job은 `[self-hosted, Linux, X64, mate-deploy]`를 사용한다. checkout, artifact 다운로드, Gradle, repo script, registry 로그인 없이 고정 digest 검증과 `sudo -n /usr/local/sbin/mate-deploy test "$BACKEND_IMAGE"` 호출로 제한한다. readiness, HAProxy 전환, drain, VM 배포 lock은 root 소유 인프라 도구가 담당한다. 도구의 비정상 종료와 `DRAIN_PENDING` 종료 코드 2를 그대로 실패로 전파한다.

## 승인된 전체 구현 전략

### step 1: hosted-verification-runtime

결과: PR/main/dev의 hosted 검증과 검증된 bootJar의 최소 runtime artifact를 만든다.

예상 파일:
- `.github/workflows/ci.yml`
- `.github/workflows/performance-tests.yml` (동일 Linux Gradle 잠금 경로 정렬 및 사용 action SHA 고정만)
- `ops/runtime/Dockerfile`
- `ops/runtime/.dockerignore`
- `ops/tests/test_ci_contract.py` (이번 CI/이미지 계약의 focused 회귀)
- `ops/requirements-ci.txt` (정적 YAML 검증 의존성이 필요한 경우, 버전·hash 고정)
- `implementation_plan.md`

구현 방식:
- CI의 앱 경로 한정 trigger를 제거해 workflow·runtime 변경도 PR 검증에 포함한다. push는 main/dev만 허용하고 PR 이벤트를 유지한다.
- hosted runner는 `ubuntu-24.04`, Java 21, 각 action의 공식 저장소 full commit SHA를 사용한다. checkout의 credential 저장을 끄고 작업별 최소권한을 둔다.
- 모든 Gradle 호출을 repository root의 `.agents/bin/gradle-safe`로 통일한다. Linux에서 존재하는 정규화된 절대 잠금 파일 경로를 지정한다. harness는 수정하지 않는다.
- 기존 `clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g` 검증 수준을 유지한다. 실제 SSM/RDS·AWS 자격증명을 전달하지 않으며 기존 test profile/Testcontainers 격리 계약을 사용한다.
- dev push에서만 검증된 bootJar 1개를 선택하고 executable JAR 구조를 확인한 뒤 `app.jar`, Dockerfile, `.dockerignore`, commit/JAR checksum manifest만 별도 staging한다. 같은 run artifact로 다음 job에 넘긴다. 재빌드 및 다른 run/branch artifact 선택을 금지한다.
- runtime Dockerfile은 infra 계약의 base image digest, helper 버전·아키텍처별 checksum, UID/GID, Java 직접 ENTRYPOINT를 반영한다. 이미지에 설정·인증서·비밀값을 넣지 않는다.

위험과 대안: publish job에서 소스를 다시 빌드하면 검증된 JAR와 게시 JAR가 달라질 수 있어 검증 산출물 전달을 선택한다. PR에 배포 secret과 package write를 주지 않는다. 빌드 컨텍스트 격리는 자격증명 유입을 막지만 외부 apt 저장소까지 byte-for-byte 재현성을 보장하지 않는다.

focused validation: workflow YAML/actionlint 정적 검사, 이벤트·권한·Gradle 경로·artifact/runtime 계약 회귀, `git diff --check`. 실제 Docker build 가능 여부와 local Gradle 의존성을 먼저 확인하며, 실행 시 모든 Gradle은 gradle-safe만 사용한다. 원격 GitHub/VM 실행은 하지 않는다.

### step 2: publish-digest-deploy

결과: dev 검증 artifact를 GHCR에 게시하고 고정 digest를 root 배포 명령에 전달한다.

예상 파일: `.github/workflows/ci.yml`, `ops/tests/test_ci_contract.py`, `ops/README.md`, 필요 시 `ops/requirements-ci.txt`, `implementation_plan.md`.

구현 방식:
- 게시/배포 job 각각 원본 저장소 `mate-pjt/mate-backend`, `push`, `refs/heads/dev`를 검사하고 성공한 upstream job에 의존한다. `pull_request_target`, `workflow_run`, 임의 digest 수동 입력은 추가하지 않는다.
- hosted 게시 job만 `packages: write`를 받는다. 동일 run의 artifact와 commit/JAR checksum을 확인하고 linux/amd64 이미지를 GHCR에 게시한다. source/revision label과 commit tag를 남기고 배포에는 action이 반환한 digest를 쓴다.
- digest는 `ghcr.io/mate-pjt/mate-backend@sha256:`와 소문자 16진수 64자리만 허용한다. shell 입력은 환경변수로 넘겨 인용한다.
- VM 배포 job은 권한 없는 GITHUB_TOKEN, 사전 구성한 test environment, 고정 root 명령만 사용한다. 정상 exit일 때만 성공으로 표시한다.
- dev workflow 전체와 테스트 배포 concurrency에 `cancel-in-progress: false`를 적용한다. 대기 실행 병합과 순서 보장의 한계, 수동 취소/runner 장애를 문서에 명시한다.
- repository/branch/environment/runner 접근 정책과 최초 실행 전제조건을 문서화한다. runner label과 workflow if는 악의적으로 변경된 별도 workflow를 막는 독립 보안 경계가 아님을 명시한다.

focused validation: actionlint, 허용/거부 이벤트 및 권한 회귀, 잘못된 digest·주입 입력 거부, mock 명령의 실패/종료 코드 2 전파, `git diff --check`와 최종 implementation self-audit. 코드 검증/이미지 빌드/원격 배포의 실제 수행 여부를 분리 보고한다.

## 외부 선행 조건과 완료 의미

첫 실제 배포 전 infra가 GHCR 비공개 root 읽기 인증, 남은 SSM 설정, 테스트 DB migration, proxy/OCR readiness, root 명령·sudoers·runner 접근 경계를 준비하고 확인해야 한다. 런타임 Flyway는 false이며 workflow가 migration을 대신 수행하지 않는다. 사용자 별도 승인 전 첫 원격 실행을 하지 않는다.

GitHub에는 dev branch 보호, CI 필수 check, workflow 변경 검토, test environment의 dev branch 제한 및 필요한 승인 정책, self-hosted runner 접근 제한, GHCR package 접근 설정이 필요하다. 정확한 설정 지원 범위는 저장소 요금제·runner group 기능에 따라 확인한다. 설정이 없어도 보호된 것으로 표시하지 않는다.

로컬 구현 및 정적/회귀검증 통과는 실제 배포 완료를 의미하지 않는다. 롤백은 workflow revert와 기존 승인 digest의 root 배포 절차를 각각 담당자가 승인하여 수행한다. DB rollback은 본 slice 범위 밖이다.

## 검증과 후속 인계

각 step 완료 후 편집 승인을 만료하고 다음 step 상세 전략 승인을 받는다. 최종 implementation-self-audit는 계약, 범위, 책임, 보안, 실패, 주석, 검증 무결성을 PASS/FAIL/N/A 근거로 닫는다. Full QC 및 장기 문서 갱신 최종 판정은 inspect의 책임이다. 현재 작업에서는 Linear와 원격 상태를 변경하지 않는다.


## step 1 완료 근거 (2026-09-15)

실제 변경은 `.github/workflows/ci.yml`, `.github/workflows/performance-tests.yml`, `ops/runtime/Dockerfile`, `ops/runtime/.dockerignore`, `ops/requirements-ci.txt`, `ops/tests/test_ci_contract.py`, 이 계획 파일이다. Kotlin·DB·harness·다른 repository는 수정하지 않았다.

- GitHub 공식 tag API에서 확인한 action pin: checkout v7.0.1 `3d3c42e5aac5ba805825da76410c181273ba90b1`, setup-java v6.0.1 `de7274f081f381c8f8158605e0321c36c376e2e6`, gradle/actions v6.3.0 `9c971963bec38e04b3d30dcc455b5382be2fdbfb`, upload-artifact v7.0.1 `043fb46d1a93c77aae656e7c1c64a875d1fc6a0a` (Node 24).
- Python 경계 회귀 18개 PASS. 실제 YAML 조건으로 PR/비신뢰 이벤트·ref·repository의 runtime artifact 생성을 거부하고, workflow에 들어 있는 실제 준비 명령을 synthetic JAR로 실행했다. JAR 누락/중복/비실행 JAR/symlink/commit 불일치/기존 staging 거부 및 허용된 4개 파일만 전달됨을 확인했다.
- actionlint 1.7.12로 변경 workflow 두 개 PASS. 공식 release checksum 검증 후 임시 디렉터리에서 실행했다. 로컬 shellcheck는 설치되지 않았으며 actionlint 자체 검사와 실제 staging shell 실행을 수행했다.
- `.agents/bin/gradle-safe bootJar -Pkotlin.daemon.jvmargs=-Xmx4g` PASS (37초, 6 actionable tasks). 코드 생성은 격리된 Testcontainers PostgreSQL을 사용했다. 실제 SSM/RDS 설정은 읽지 않았다.
- 실제 bootJar에 workflow의 동일 준비 명령을 실행해 `/private/tmp/mat231-image-6t2kh9vq/backend-runtime` 생성 PASS. JAR SHA256 `e925e58316d3ecde377661cea005ce37a69a08b0f9807d900d0c40fdd6949603`.
- 위 context로 linux/amd64 최종 이미지 빌드 PASS (`mate-mat231-backend:local`, image ID `sha256:1afc3c4066c970a5c979ec9296769b51e2c38f95e19b929f3d133bcf59cfcdc4`). registry에 게시하지 않았다.
- 네트워크 차단·read-only·cap-drop ALL 컨테이너에서 Java 21.0.12 및 helper 1.8.5 실행 PASS. 이미지 user `10001:10001`, app.jar SHA256의 staging manifest 일치 PASS. Spring 앱을 시작하거나 VM에 배포하지 않았다.
- Backend와 infra runtime Dockerfile의 주석을 제외한 모든 명령이 일치한다. infra 파일은 읽기만 했다.
- `git diff --check`, workflow check PASS. Git의 기존 autocrlf 설정에 따른 LF→CRLF 안내만 있으며 whitespace 오류는 없다.

1단계 점검: 승인 범위·hosted 권한·산출물 동일성·runtime 계약·실패 전파 PASS. 레이어/transaction/API/DB 변경 N/A. 새 production 함수 선언은 없으며 inline 산출물 준비 흐름과 Dockerfile에 소유한 검사·격리·종료 신호 이유를 한국어로 설명했다. 테스트 helper와 unittest callback은 검증 코드이며 production KDoc 대상이 아니다.

계획과의 차이: 없음. setup-java와 setup-gradle의 중복 Gradle cache 설정은 setup-gradle 하나로 모았고 PR에서는 cache-read-only를 사용한다. PyYAML은 별도 임시 venv에서 버전·hash를 검증해 설치한다. Docker image ID는 로컬 검증 결과이며 GHCR 게시 digest가 아니다.

남은 검증: 새 CI의 실제 GitHub-hosted 실행과 전체 테스트·커버리지 QC는 아직 실행하지 않았다. 로컬에서는 이 단계의 경계 회귀와 bootJar/image 검증만 수행했다. main/dev/PR 원격 이벤트 및 실제 배포 성공을 주장하지 않는다. 최종 slice self-audit는 2단계 완료 후 수행한다.

## step 2 상세 전략과 승인

사용자의 “다 진행해줘”로 아래 상세 전략과 남은 로컬 검증을 승인받았다. `.github/workflows/ci.yml`, `ops/tests/test_ci_contract.py`, `ops/README.md`, 이 계획 파일에서 다음을 구현한다.

1. hosted publish job은 `verify` 성공과 원본 저장소의 dev push 조건에서만 실행한다. `verify`가 출력한 immutable artifact ID로 같은 run의 입력을 받고 source SHA/run ID/attempt와 3개 입력 checksum을 검증한다. checkout이나 Gradle 재빌드는 하지 않는다.
2. publish job에만 `packages: write`를 주고 고정된 Docker action으로 linux/amd64 이미지를 `ghcr.io/mate-pjt/mate-backend`에 게시한다. commit tag와 source/revision label을 남기며 게시 action의 digest를 검증해 다음 job 출력으로 전달한다.
3. deploy job은 `test` environment와 `[self-hosted, Linux, X64, mate-deploy]`, `permissions: {}`를 사용한다. 고정 repository digest 형식만 허용한 뒤 `exec sudo -n /usr/local/sbin/mate-deploy test "$BACKEND_IMAGE"`를 실행한다. checkout/download/login/repo script를 넣지 않는다.
4. 전체 workflow와 테스트 배포 concurrency는 `cancel-in-progress: false`다. readiness·전환·drain은 root 도구가 소유하며 종료 코드 2를 포함한 실패가 그대로 CI 실패가 된다. 제한시간은 정상 readiness/drain/shutdown 상한보다 길게 둔다.
5. `ops/README.md`에 dev 보호, test environment의 dev branch 제한·필요 승인, runner 접근 통제와 label 한계, GHCR root 읽기 인증, SSM/migration/proxy/OCR 선행 조건, 실패·대기·롤백 및 실제 배포 미완료를 문서화한다.
6. 실제 workflow를 대상으로 권한/이벤트/동일 산출물/digest 거부와 fake 명령 종료 코드 전달을 검사하고 actionlint·diff check와 최종 self-audit를 수행한다. 실제 게시·VM 배포는 실행하지 않는다.


## step 2 완료 근거 (2026-09-15)

- publish는 성공한 verify의 immutable artifact ID와 검증 시도 출력을 사용한다. 같은 run/source SHA, 검증 시도, 파일 allowlist와 checksum을 검사한 뒤 GHCR에 게시한다. `packages: write`는 publish 하나에만 있으며 checkout/Gradle 재빌드가 없다.
- 실패한 후속 job만 재실행하면 성공한 verify 시도의 artifact를 유지한다. 현재 run attempt와 검증 attempt를 분리했으며, 미래·잘못된 검증 시도와 다른 source/run의 manifest를 거부한다.
- deploy는 원본 저장소 dev push, `test` environment, 정확한 runner labels, 권한 없는 token, 고정된 단일 sudo 호출을 사용한다. digest가 유효하지 않으면 sudo를 호출하지 않는다.
- Python 회귀 총 31개 PASS (3.397초). 실제 workflow 명령의 artifact 검증, digest 출력·입력 거부, fake sudo에 전달되는 정확한 인자와 exit 0/1/2/37 전파를 확인했다. 기존 18개 검증도 유지했다.
- actionlint 1.7.12: 변경 workflow 두 개 PASS. custom runner label을 선언하는 `ops/tests/actionlint.yaml`을 추가했다. 이는 이슈의 배포 계약 테스트 범위이며 runner 접근 권한을 변경하지 않는다.
- 공식 action pin: download-artifact v8.0.1 `3e5f45b2cfb9172054b4087a40e8e0b5a5461e7c`, setup-buildx v4.3.0 `37fe631027851001ddb9b187196cc803df7f5f0e`, login v4.6.0 `dbcb813823bdd20940b903addbd779551569679f`, build-push v7.3.0 `53b7df96c91f9c12dcc8a07bcb9ccacbed38856a`. 공식 tag API와 action.yml의 입력·출력을 확인했다.
- Buildx v0.37.1, BuildKit v0.33.0을 고정했다. 공식 registry 조회로 BuildKit index digest `sha256:6c2fa84a6b61ccd72899dde4239f8d5717f05f9a8ca6f3cad185fb1a95a94de3`를 확인했다.
- `ops/README.md`에 branch/environment/runner/registry 통제, 인프라 선행 조건, 재실행·취소·drain 실패·롤백·실제 배포 완료의 구분을 기록했다. GitHub 공식 문서에서 environment 자동 생성의 보호 규칙 부재와 plan별 가용성, runner 접근 통제, concurrency 대기열 한계를 확인했다.
- publish/deploy는 원격 실행하지 않았다. 실제 GHCR artifact 전달·인증·게시, GitHub runner 배정·보호 정책 및 VM readiness/drain 동작을 로컬 fake 명령 결과로 대체해 통과했다고 보고하지 않는다.

## 최종 implementation self-audit

최종 Linear MAT-231 본문을 다시 읽고, 승인한 두 단계와 실제 9개 변경 파일을 대조했다. 범위 원천은 이슈 본문이며 아래는 그 계약의 구현 근거다.

| 영역 | 판정 | 최종 근거 |
| --- | --- | --- |
| Approved contract | PASS | `.github/workflows/ci.yml:4`의 PR/main/dev 검증, `:67`의 검증 JAR 준비, `:129`의 dev 전용 게시, `:241`의 digest test 배포로 승인 흐름을 구현했다. 운영 배포·VM checkout·실제 설정 로딩 단계는 추가하지 않았다. |
| Scope | PASS | CI/수동 성능 workflow 2개, runtime 2개, ops 검증 의존성·회귀·lint 설정 3개, ops README와 계획만 변경했다. Kotlin/DB/harness/cross-repo/원격 상태 변경은 없다. 최초 사용자 diff는 없었고 기존 이슈 계획·승인은 재사용하지 않았다. |
| Responsibilities | PASS | verify는 테스트·산출물 생성, publish는 입력 동일성 검사·이미지 게시, deploy는 고정 root 명령 호출을 소유한다. root 도구의 readiness/HAProxy/drain/lock을 Backend에서 복제하지 않았다. |
| Dependency direction | N/A | HTTP/application/domain/persistence 및 generated code의 소스 의존성 변경이 없다. 이번 변경은 CI/runtime 실행 경계다. |
| Data and invariants | PASS | `ci.yml:156`의 manifest 파일 allowlist·source/run/검증 attempt·checksum 검사와 `:230`, `:253`의 anchored digest 검사. 회귀가 변조·다른 source/run·잘못된 digest·주입 입력을 거부했다. 로컬 실제 이미지 안 JAR checksum도 검증 JAR와 일치했다. |
| Failure and lifecycle | PASS | needs 성공 조건과 오류 전파 유지, workflow/job cancel-in-progress false, root 명령 exit 2 포함 nonzero 전파를 실제 shell+fake sudo로 확인했다. 45분 배포 제한·pending 교체·수동 취소/timeout·미완료 drain·과거 run 재실행 위험은 `ops/README.md:59`에 기록했다. |
| External and framework contract | PASS | 공식 action SHA/입출력, BuildKit digest, infra Dockerfile/compose/deploy.py를 직접 확인했다. 실제 Linux amd64 이미지에서 Java21/helper1.8.5/UID10001/JAR checksum을 검증했다. 원격 GitHub/GHCR/VM 실행은 미검증이며 아래에서 별도 N/A로 기록한다. |
| Function documentation | PASS | 새 production 함수 선언은 0개다. 아래 블록별 점검으로 `10_code_comments.md` 전체와 function-contract/rule-ownership/flow/audit 적용을 확인했다. 새 테스트 함수는 production 함수 대상이 아니다. |
| Maintainability | PASS | Backend ops 아래 runtime/검증/실행 문서를 모으고 실제 실행 코드인 workflow의 shell/Python을 회귀에서 그대로 읽어 검증한다. 단계별 책임이 분리되어 있고 source 재빌드·VM 복제 배포 로직·추가 외부 설정 로더가 없다. |
| Validation integrity | PASS | 회귀 31개, actionlint, workflow/diff check, 실제 bootJar/로컬 이미지 검증을 수행했다. 기존 full QC 명령과 제품 테스트 기대값을 완화하지 않았다. 실제 배포 도구 대신 fake sudo로 검사했다는 한계를 명시했다. |
| Residual risk | PASS | 미수행 원격 검증, 인프라의 초기 migration/SSM/GHCR root 인증/proxy/OCR 준비, runner server-side 통제와 환경 보호의 지원·설정 확인, byte-for-byte 이미지 재현성 한계, Full QC 담당을 `ops/README.md`에 명시했다. |

### Production 함수·실행 블록 주석 대조

| 대상 | 판정 | 근거 |
| --- | --- | --- |
| 명시적 production 함수/public/protected/interface 목록 | N/A | 이번 diff에는 함수·class·interface 선언이 없다. Kotlin/Java 함수는 변경하지 않았다. |
| `ci.yml:67` runtime 준비 inline Python | PASS | 검증된 JAR 선택 이유와 빈 디렉터리의 허용 입력만 전달하는 순서를 한국어로 설명한다. 비밀 입력을 포함하지 않는 정책은 이 소유 블록이 집행한다. |
| `ci.yml:156` 입력 검증 inline Python | PASS | 허용 일반 파일, source/run/검증 시도·checksum 검사 책임과 실패 후 재실행 의미를 소유 블록에서 설명한다. |
| `ci.yml:230` digest 출력 shell | N/A (함수 KDoc) | 선언된 함수가 없는 짧은 regex 검사·출력이다. step 이름과 고정 오류 메시지로 역할·실패가 명확하다. 별도 함수 계약을 만들지 않는다. |
| `ci.yml:253` VM 배포 shell | PASS | 소유한 경계(고정 root 명령에 digest만 전달)와 root readiness/drain nonzero 전파 이유를 가까운 한국어 주석으로 기록했다. |
| `ops/runtime/Dockerfile` | PASS | CI JAR/infra identity 계약, helper version+checksum 결합, Java 직접 ENTRYPOINT의 종료 신호 이유를 설명한다. |
| `ops/tests/test_ci_contract.py` helper와 unittest callbacks | N/A | 모두 검증 코드이며 production KDoc 대상이 아니다. YAML scalar 처리와 fake-only 명령 실행의 이유를 검증 코드에 설명했다. |

### 검증 상태의 구분

| 검증/작업 | 상태 |
| --- | --- |
| 정적 YAML/actionlint·경계 회귀 | PASS — 31개 회귀, 변경 workflow 2개 lint |
| 실제 bootJar·Linux amd64 로컬 이미지 | PASS — 1단계의 실제 산출물·Java/helper/UID/checksum 검증 |
| 전체 테스트·커버리지 Full QC | N/A — 이번 implement focused validation 밖이며 inspect 인계 대상 |
| 새 workflow의 GitHub-hosted 실행·artifact 서비스 전달 | N/A — 원격 실행 미승인, 실행하지 않음 |
| GHCR 게시·private root pull·VM 배포 | N/A — 실행하지 않음. 인프라 준비와 최초 실행 승인 필요 |
| GitHub branch/environment/runner 정책의 실제 적용 | N/A — 설정 변경은 이 구현 작업 범위 밖. 문서화했으며 실제 보호 효과를 확인한 것으로 주장하지 않음 |
| commit/push/PR/원격 dev 생성/Linear 상태 변경 | N/A — 기존 승인 경계에 따라 실행하지 않음 |

미해결 구현 FAIL은 없다. 구현 결과를 독립 test/review와 inspect에 인계할 수 있으나 이 보고는 PR 준비 완료나 실제 배포 완료를 뜻하지 않는다. 장기 문서 영향 후보: Backend dev 검증 이미지와 root 배포 도구의 책임·신뢰 경계를 inspect에서 판정한다. 이 작업에서는 mate-docs를 변경하지 않았다.
