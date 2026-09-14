# Backend 검증 이미지와 테스트 배포

이 저장소는 검증한 실행 JAR를 이미지로 게시하고, 그 이미지의 digest를 VM의 root 배포 명령에 전달한다. VM 설치·sudoers·HAProxy·실제 자격증명·DB migration은 `mate-infra`가 소유한다. 아래 설정 확인을 끝내고 첫 실행을 승인받기 전에는 dev push로 배포를 시작하지 않는다.

## 실행 흐름

| 이벤트 | 검증 | 이미지 게시 | VM 배포 |
| --- | --- | --- | --- |
| 모든 `pull_request` 변경 | GitHub-hosted | 없음 | 없음 |
| `main` push | GitHub-hosted | 없음 | 없음 |
| 원본 저장소 `mate-pjt/mate-backend`의 `dev` push | GitHub-hosted | 검증 성공 후 GHCR | 게시 성공 후 `test` |
| 다른 저장소의 `dev` push | GitHub-hosted | 없음 | 없음 |
| 수동 performance workflow | GitHub-hosted 성능 검증 | 없음 | 없음 |

[CI workflow](../.github/workflows/ci.yml)는 경로 필터 없이 실행되어 workflow·runtime 변경도 검증한다. 각 job은 기본 성공 조건을 유지하며 실패를 무시하는 옵션을 사용하지 않는다. `pull_request_target`, `workflow_run`, 수동 digest 입력, main 운영 자동 배포는 없다. 기존 Harness CI는 별도로 유지한다.

`verify`는 Java 21과 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`를 사용한다. Gradle은 root launcher가 `mate-api`로 이동해 실행한다. Linux hosted VM의 잠금은 `/tmp/mate-backend-gradle-testcontainers.lock`이다. Linux에서 `/tmp`는 실제 디렉터리이며 macOS의 `/tmp` alias와 다르다. 로컬 Mac에서는 기존 기본 잠금 경로를 유지한다. 수동 performance workflow도 같은 Linux 잠금을 사용한다.

CI에 실제 SSM/RDS 자격증명을 전달하지 않는다. 검증 job은 AWS metadata 조회를 끄고 shared config/credentials 경로를 `/dev/null`로 지정한다. 기존 test profile·가짜 SSM fixture·Testcontainers PostgreSQL이 자동화 검증의 의존성이다. VM의 테스트 서버는 인프라 도구가 `dev` Spring profile로 시작하며, 자동화용 `test` profile과 용도가 다르다.

## 검증 산출물과 이미지 동일성

1. 성공한 검증 job은 checkout HEAD가 이벤트 SHA와 같은지 확인하고 executable bootJar 한 개만 선택한다. plain JAR, 누락·중복 산출물, symlink는 거부한다.
2. 빈 디렉터리에 `app.jar`, `Dockerfile`, `.dockerignore`, `manifest.json`만 넣는다. manifest에는 source SHA, run ID, 검증 시도 번호와 세 입력 파일의 SHA256을 기록한다. 비밀 설정·인증서·저장소 전체는 복사하지 않는다.
3. immutable artifact ID를 다음 job 출력으로 전달한다. 게시 job은 해당 ID만 같은 run에서 다운로드하며 archive digest 불일치를 오류로 처리한다. 다른 run/repository 조회용 token 입력은 제공하지 않는다. [공식 artifact 계약](https://github.com/actions/download-artifact).
4. 게시 job은 파일 목록·일반 파일 여부·source/run/검증 시도·각 checksum을 다시 확인한다. source checkout과 Gradle 재빌드는 없다.
5. 고정 Buildx/BuildKit으로 `linux/amd64` 이미지를 만들고 `ghcr.io/mate-pjt/mate-backend:sha-<commit>`에 게시한다. OCI source/revision label과 최소 build provenance를 남긴다. tag는 조회 편의용이며 재빌드 시 바뀔 수 있다.
6. 배포에는 게시 action이 반환한 `ghcr.io/mate-pjt/mate-backend@sha256:<소문자 16진수 64자리>`만 전달한다. 게시 출력과 VM 입력 두 경계에서 형식을 검사한다.

artifact ID와 manifest는 성공한 workflow의 검증 산출물을 이어 주는 계약이다. source label만으로 신뢰를 판정하거나 tag를 배포 대상으로 해석하지 않는다. 이 신뢰는 아래 저장소·workflow 접근 통제가 설정되어 있다는 전제에 의존한다.

runtime은 digest로 고정한 Temurin Java 21, 버전·아키텍처별 checksum을 고정한 `aws_signing_helper` 1.8.5, UID/GID `10001:10001`을 사용한다. Java를 직접 ENTRYPOINT로 실행한다. `.dockerignore`는 JAR와 Dockerfile 외 빌드 입력을 차단한다. 인프라 `ops/runtime/Dockerfile`과 `ops/compose/backend.yaml`의 사용자·identity mount·종료 신호 계약을 유지한다.

actions는 full commit SHA, Buildx는 버전, BuildKit과 runtime base는 digest로 고정한다. 버전 변경은 공식 저장소의 tag/commit·이미지 digest·helper checksum을 함께 검토한다. Dockerfile의 apt 저장소는 snapshot으로 고정하지 않으므로 전체 이미지를 매번 byte-for-byte 동일하게 재생성한다는 보장은 없다. 실제 배포 대상은 항상 이번 게시에서 반환한 digest다.

## 권한과 첫 실행 전 설정

| Job | GITHUB_TOKEN 권한 | 실행 장소 |
| --- | --- | --- |
| verify | `contents: read` | `ubuntu-24.04` |
| publish | `packages: write`만 | `ubuntu-24.04` |
| deploy | `permissions: {}` | `[self-hosted, Linux, X64, mate-deploy]` |

checkout은 credential을 저장하지 않는다. GHCR 로그인은 publish job의 `GITHUB_TOKEN`만 사용하고 action 종료 시 로그아웃한다. VM에는 registry 로그인 action, artifact 다운로드, checkout, 임의 repo script, Gradle, AWS 자격증명을 전달하는 단계가 없다. GitHub의 [최소권한·immutable action·입력 처리 지침](https://docs.github.com/en/actions/reference/security/secure-use)을 적용한다.

저장소 관리자가 첫 dev 실행 전에 다음 설정을 확인한다. 이 코드 변경이 설정을 자동으로 구성하지 않는다.

- dev를 리뷰된 commit만 받을 수 있는 보호 branch로 만들고 `CI / verify`를 필수 check로 지정한다. 실제 첫 PR에서 표시되는 check 이름을 확인한다. 우회 push·force push와 workflow 변경 권한을 통제하고 `.github/workflows/**`, `ops/runtime/**` 변경을 검토한다. fork PR에 write token이나 secrets를 전달하는 설정은 사용하지 않는다.
- `test` environment를 미리 만들고 **Branch 타입의 `dev`만** 허용한다. 필요한 reviewer 승인과 보호 우회 제한은 지원되는 설정에서 적용한다. private repository의 환경·reviewer 기능은 요금제에 따라 다르므로 적용 결과를 확인한다. 존재하지 않는 environment 이름은 보호 규칙 없이 자동 생성될 수 있다. [공식 environment 설정·가용성](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments).
- runner `mate-service-test-deploy`의 접근을 신뢰한 저장소·workflow/ref로 제한한다. 조직 runner group의 저장소 제한과 지원되는 workflow 제한을 사용하고, 실제 조직 정책에서 제한 효과를 확인한다. [공식 runner group 접근 관리](https://docs.github.com/en/actions/how-tos/manage-runners/self-hosted-runners/manage-access).
- **runner label, 이 workflow의 `if`, environment 이름은 악의적으로 변경된 다른 workflow를 막는 독립 보안 경계가 아니다.** 비신뢰 PR이 별도 job으로 VM runner를 직접 선택할 수 있거나 필요한 server-side 제한을 적용할 수 없다면 runner 사용을 활성화하지 말고 인프라 담당과 신뢰한 배포 workflow의 분리를 먼저 확정한다. 이 저장소의 회귀검증은 현재 YAML의 경계를 검사하며 GitHub 설정 자체를 증명하지 않는다.
- GHCR package는 private 정책을 유지하고 `mate-pjt/mate-backend` Actions에 게시 권한을 부여한다. 기존 동명 package가 있으면 repository 연결과 Actions 접근 권한을 별도로 확인한다. VM의 private pull 인증은 root가 읽을 수 있는 최소 read-only 자격증명으로 인프라가 준비한다. Actions secret이나 runner 사용자 홈에 root pull 자격증명을 복사하지 않는다. [공식 GHCR 접근 계약](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry).
- Node 24 actions를 실행할 최신 GitHub-hosted runner와 필요한 action 허용 정책을 확인한다. VM은 Bash와 고정 root 명령만 실행하지만 self-hosted runner 자체는 인프라의 지원 버전을 유지한다.

인프라 담당자는 root 소유의 `/usr/local/sbin/mate-deploy`와 그 의존 파일, `sudo -n`의 **test 배포만 허용하는 규칙**, root registry pull, RolesAnywhere identity 접근, 필수 SSM 설정, RDS 연결, DB migration, HAProxy 및 OCR readiness를 확인한다. runner 사용자에게 임의 root 실행이나 Docker socket 접근을 부여하지 않는다.

실제 DB migration은 별도 인프라 작업이다. 런타임 Flyway는 false이며 이 workflow는 migration이나 SSM 준비를 대신하지 않는다. MAT-231 코드가 완료·merge되어도 이 선행 조건과 첫 배포가 완료된 것으로 간주하지 않는다.

## 배포 결과, 취소와 재실행

VM의 유일한 외부 명령은 다음과 같다. `BACKEND_IMAGE`는 앞서 형식 검증을 통과한 job 출력이다.

```bash
exec sudo -n /usr/local/sbin/mate-deploy test "$BACKEND_IMAGE"
```

root 도구는 새 slot 시작 → readiness 확인 → HAProxy 전환 → 기존 연결 drain/종료를 수행한다. workflow는 그 결과를 덮어쓰지 않는다. `DEPLOYED` 종료 코드 0만 성공이며 `DRAIN_PENDING`의 2와 그 밖의 nonzero는 CI 실패다. drain 미완료는 새 이미지로 트래픽이 이미 전환된 상태일 수 있어 단순한 배포 전 실패와 다르다.

workflow 전체와 `mate-backend-test-deploy` job group은 `cancel-in-progress: false`다. dev 검증·게시·배포의 진행 중 실행을 새 push로 취소하지 않으며, 배포 job도 동시에 실행하지 않는다. 기본 concurrency 대기열은 모든 push의 순서를 보장하는 FIFO가 아니고 새 실행이 기존 pending 실행을 대체할 수 있다. 각 commit을 반드시 배포한다는 보장은 없다. [공식 concurrency 동작](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/control-workflow-concurrency).

45분 job 제한은 정상 readiness 180초·drain 300초·shutdown 900초 합보다 길지만 이미지 pull 지연, 수동 취소, runner 장애까지 막지는 못한다. 취소·timeout·drain 실패 시에는 인프라 담당자가 실제 route, 두 slot과 lock 상태를 확인한다. workflow에서 강제 kill·slot 삭제·자동 재시도·`--finish-drain`을 실행하지 않는다. 살아 있는 프로세스의 잠금은 제거하지 않는다.

실패한 publish/deploy job만 재실행하면 성공한 verify의 artifact ID와 검증 시도 번호를 재사용한다. artifact 보존 기간은 3일이다. artifact가 없으면 실패하며 tag나 다른 run으로 우회하지 않는다. 필요 시 승인된 최신 dev run 전체를 다시 검증한다. 예전 성공 run의 재실행은 이전 commit을 다시 배포할 수 있으므로 현재 dev와 배포 상태를 확인한다. 롤백은 별도로 승인한 이전 digest를 기존 root 배포 절차로 적용하며 DB rollback은 별도 판단한다.

## 로컬 검증과 인계

정적/계약 검증은 AWS·GHCR·VM에 연결하지 않는다. Python 3.12 또는 3.14에서 임시 환경으로 실행한다.

```bash
MATE_CI_TOOLS="$(mktemp -d)"
python3 -m venv "$MATE_CI_TOOLS"
"$MATE_CI_TOOLS/bin/python" -m pip install --require-hashes -r ops/requirements-ci.txt
"$MATE_CI_TOOLS/bin/python" -B -m unittest discover -s ops/tests -p 'test_*.py' -v
actionlint -config-file ops/tests/actionlint.yaml .github/workflows/ci.yml .github/workflows/performance-tests.yml
git diff --check
```

actionlint 1.7.12 다운로드와 공식 checksum은 CI에 고정되어 있다. `ops/tests/actionlint.yaml`은 알려진 runner label의 정적 검사 설정일 뿐 접근 권한을 부여하지 않는다. 회귀는 실제 workflow의 준비·검증 shell/Python 명령을 synthetic 파일로 실행하고 VM 호출은 fake sudo로만 검사한다. 코드에 정의된 command·권한·이벤트 경계를 검증하며 원격 배포 성공을 모의 결과로 주장하지 않는다.

필요한 로컬 JAR 검증은 `.agents/bin/gradle-safe bootJar -Pkotlin.daemon.jvmargs=-Xmx4g`를 사용한다. 실제 JAR로 만든 이미지의 Java/helper/UID/JAR checksum 검증은 네트워크 차단 컨테이너에서 수행할 수 있다. 애플리케이션을 시작해 실제 SSM/RDS readiness를 확인하는 작업은 별도 실행 승인과 인프라 준비가 필요하다.

검증 보고는 `정적/계약 회귀`, `bootJar/로컬 이미지`, `전체 QC`, `GitHub-hosted 실행`, `GHCR 게시`, `실제 VM 배포`를 각각 구분한다. Full QC와 최종 장기 문서 영향 판단은 inspect workflow가 담당한다.
