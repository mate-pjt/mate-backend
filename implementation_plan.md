---
status: approved
readiness: ready
active_track: MAT-239-backend-prod-cicd
linear_issue: MAT-239
repository: mate-backend
parent_issue: MAT-237
---

# MAT-239 — main 검증 이미지 기반 운영 CI/CD

## 범위 원천과 승인 상태

- 필수 범위 계약은 [Linear MAT-239](https://linear.app/mate-pjt/issue/MAT-239)에 있다. goal/done_when/non_goals/allowed_files/risk_checks/validation_commands를 그 이슈에서 확인한다.
- 상위 결과: [MAT-237](https://linear.app/mate-pjt/issue/MAT-237). VM 설치·권한은 별도 Infra [MAT-238](https://linear.app/mate-pjt/issue/MAT-238) 소유다.
- 2026-09-26 사용자 승인: 별도 브랜치, main 병합 → 검사 → 이미지 게시 → 운영 자동 배포, dev 보존, main 보호·prod 환경 제한·VM 권한 정리. 첫 실제 prod 배포와 PR 병합은 별도 승인.
- 최종 결정: 사용자는 브랜치 보호가 CI/CD 필수 조건이 아님을 확인하고 이를 범위에서 제외한 구현 진행을 지시했다. 비공개 저장소/요금제는 유지하며 main 직접 push도 배포 대상임을 명시한다.
- 승인된 구현은 아래 backend-prod-pipeline 한 step이다. 기존 검사·이미지 검증·동시 배포 방지와 별도 첫 실배포 승인을 유지한다.
- 실제 운영 배포 스위치는 이번에 켜지 않는다. VM 권한/환경 준비와 첫 실배포 승인은 별도로 확인한다.
- 2026-09-27 추가 승인: VM의 sudo-rs 인자 패턴 제약을 해결하기 위해 `prod-dedicated-entrypoint` 한 단계로 운영 전용 `mate-deploy-prod` 계약과 CI 호출을 맞춘다. 사용자가 전용 명령 방식에 동의했으며 현재 총괄이 적용한다. 기존 test 호출과 공유 배포 엔진은 유지한다.

## 작업 격리

- 기반: origin/dev 6ae42b53e1aad3c8c2cd66a2ac0d8b0f2c713894.
- 브랜치: codex/MAT-239-backend-prod-cicd.
- 작업 폴더: /Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd.
- 기본 Backend 폴더의 MAT-234 OAuth dirty 작업은 사용자가 별도로 소유한다. checkout/stash/reset/파일 편집을 하지 않는다.
- 기존 Infra 폴더의 origin YAML 두 줄도 이 slice에 포함하지 않는다.

## 구조와 책임

1. 기존 CI/verify/publish/deploy 식별자를 유지한다. PR 검증, 전체 QC, dev 테스트 배포 계약을 보존한다.
2. 검증된 runtime context 준비·업로드와 게시를 원본 저장소의 dev 또는 main push에 한정한다.
3. main은 해당 main 실행에서 검증한 JAR를 게시한다. dev 이미지 태그를 조회하거나 게시 job에서 재빌드하지 않는다.
4. 기존 deploy는 dev/test 고정, 새 deploy-prod는 main/prod 고정으로 둔다. 서로를 needs로 묶지 않고 각각 publish 성공을 요구한다.
5. 두 배포 job은 공통 VM concurrency 그룹과 cancel-in-progress:false를 사용한다. 실행 중 취소 방지는 보장하되 모든 pending push의 FIFO 배포를 약속하지 않는다.
6. VM에는 검증한 ghcr.io/mate-pjt/mate-backend@sha256 digest만 전달한다. 환경 문자열은 각 job의 고정 명령이 소유한다.
7. readiness, 슬롯 전환, drain/SIGTERM, 공용 flock은 root 소유 Infra 도구가 담당한다. CI에서 복제하지 않는다.
8. 운영 활성화는 저장소 변수 MATE_PROD_DEPLOY_ENABLED == 'true'일 때만 허용한다. 비어 있거나 다른 값이면 prod job은 실행하지 않는다. 지금은 변수를 변경하지 않는다.
9. prod runner label은 mate-deploy-prod로 분리하고 실제 계정/권한은 MAT-238의 계약을 따른다. labels를 보안 경계로 취급하지 않으며 test Unix 계정의 prod 권한 확대를 무단 도입하지 않는다.

## 보안·실패·동시성·복구

- HTTP/DTO/DB/domain 계약 변경은 없음: api-design-principles 적용 N/A. 앱 Kotlin·프로필 YAML·Flyway는 건드리지 않는다.
- source SHA, artifact ID, run/검증 attempt, 허용 파일 목록과 checksum, immutable image digest 검증을 유지한다.
- PR/fork/tag/feature/dispatch/workflow_run은 이미지 게시·VM 접근을 허용하지 않는다. 임의 shell 입력·환경 입력은 받지 않는다.
- verify 실패 시 publish가 실행되지 않고 publish 실패 시 배포가 실행되지 않는다. 실패·미완료 drain은 성공으로 바꾸지 않는다.
- main push 조건만으로 merge를 입증할 수 없다. 브랜치 보호는 사용자 결정으로 이번 범위에서 제외하며 직접 push도 허용되는 동작을 숨기지 않는다.
- 첫 실배포 승인 또는 prod 활성화 전제조건 미충족 시 스위치를 켜지 않는다. 저장소 공개/요금제 변경은 하지 않는다. 스위치/label/환경 이름은 악의적 workflow 변경을 차단하는 보안 경계가 아니다.
- 앱 rollback은 기존 Infra 명령의 승인된 digest 재배포이며 DB migration 자동 rollback이 아니다.
- 취소 중간 상태, 살아 있는 반대 슬롯, 메모리 부족, runtime 필수 설정 미완료 시 자동 강제 종료·데이터 초기화로 우회하지 않는다.

## Coding steps — backend-prod-pipeline 구현 진행 승인

### backend-prod-pipeline

- 결과: dev 계약을 보존한 main 이미지 게시와 분리된 prod 배포 경로.
- 예상 경로: .github/workflows/ci.yml, ops/tests/test_ci_contract.py, ops/tests/actionlint.yaml, ops/README.md.
- 방식: 기존 provenance 흐름 재사용, branch 조건만 좁게 확장, prod 고정 job 추가, 공용 concurrency, 기본 닫힌 운영 활성화 조건.
- 대안: 별도 prod workflow 전체 복제는 검증·게시 로직 중복 때문에 선택하지 않음. dev digest promotion은 Git flow merge SHA와 검증 provenance 계약 변경이 필요하므로 본 slice에서 선택하지 않음.
- focused validation: 격리 Python unittest 계약, actionlint CI/performance workflow, git diff --check. 기존 실제 AWS·VM·registry 접근 없는 fixture 검증을 유지한다.
- 작업 주체: 사용자가 총괄에게 구현을 요청했다. OAuth 기능 코드는 별도 사용자 작업이다.

### operational-readiness-handoff

- 결과: MAT-238과 GitHub 설정의 실제 준비 상태를 확인한 활성화 체크리스트.
- Backend 코드의 추가 임의 변경 단계가 아니다. 외부 설정 적용 전 변경 범위·롤백을 확인하고 첫 실제 prod 배포 승인과 구분한다.
- GitHub 브랜치 보호는 활성화 전제조건에서 제외한다. SMTP→SES 구현·VM prod 권한 및 첫 배포 승인은 여전히 별도 확인한다.
- 운영 SMTP 필수 검증을 느슨하게 하거나 가짜 값을 넣어서 배포 성공을 만들지 않는다. MAT-233의 기능 완료를 기다린다.

### prod-dedicated-entrypoint — 2026-09-27 승인

- 결과: 운영 job은 `sudo -n /usr/local/sbin/mate-deploy-prod "$BACKEND_IMAGE"`를 호출한다. test job은 기존 명령을 그대로 유지한다.
- 파일: .github/workflows/ci.yml, ops/tests/test_ci_contract.py, ops/README.md, implementation_plan.md.
- 방식: CI의 digest 검증 후 운영 전용 root 명령에 이미지 하나만 전달한다. Infra 명령이 입력을 다시 검증하고 환경을 prod로 고정하며, 기존 엔진의 readiness·전환·drain·종료 코드를 유지한다.
- 대안: sudoers 인자 glob만으로 검증하는 기존 방식은 실제 VM의 sudo-rs 0.2.13과 호환되지 않아 채택하지 않는다. runner에 공용 명령의 임의 인자 권한이나 Docker 권한을 주지 않는다.
- 검증: 기존 33개 계약 unittest의 명령·인자 검사를 새 계약에 맞추고, 기존 invalid digest 및 nonzero 종료 코드 검사를 재실행한다. actionlint와 git diff --check도 실행한다.
- 경계: VM root 설치와 runner 등록, 운영 활성화, 첫 배포, commit/push/PR은 수행하지 않는다. OAuth·앱 설정·Gradle 제품 코드를 바꾸지 않는다.

## 검증·리뷰·Inspect 인계

- 구현 중에는 승인된 step의 focused 검증만 수행한다. Backend Gradle이 필요하면 .agents/bin/gradle-safe만 사용한다.
- 공용 Gradle lock을 점유한 기존 프로세스/컨테이너를 종료하지 않는다.
- 독립 test/review에서 이벤트 경계, artifact provenance, 고정 명령, 권한, concurrency, false-success 가능성을 실제 diff로 판단한다.
- Inspect full QC: .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g.
- 코드·로컬 검증 완료, GitHub PR CI 완료, VM 설치 완료, 첫 prod 배포 완료를 구분해 보고한다.
- Inspect 문서 영향 후보: 기존 dev-only 배포 설명이 달라지므로 Backend ops/README.md와 Infra 배포 문서 정합성을 확인한다.
- commit/push/PR 단계는 Inspect 승인 gate를 따른다. PR 병합과 첫 운영 배포는 사용자 별도 승인 전 수행하지 않는다.

## 구현 자체 점검 — 2026-09-26

아래 판정은 MAT-239의 코드 구현과 focused 검증에 한정한다. 정식 test/review/inspect, 원격 CI, VM 설치, 첫 운영 배포 완료 판정이 아니다.

| 영역 | 판정 | 실제 근거 |
| --- | --- | --- |
| 승인 계약 | PASS | ci.yml의 dev/main 게시 조건, 고정 deploy-prod, 저장소 변수 활성화 조건, 공통 배포 concurrency가 승인 범위와 일치한다. 기존 verify/publish/deploy 식별자와 dev 고정 명령을 보존했다. |
| 범위 | PASS | 변경은 ci.yml, ops/tests/test_ci_contract.py, ops/tests/actionlint.yaml, ops/README.md, 이 계획의 5개 파일뿐이다. OAuth worktree, 앱 설정, Infra 파일은 편집하지 않았다. |
| 책임 | PASS | CI는 검증·게시·고정 명령 전달만 담당하고 VM root 도구가 readiness·전환·drain·lock을 계속 소유한다. 앱 계층 변경은 없다. |
| 의존 방향 | N/A | HTTP/application/domain/persistence/external client production 코드를 변경하지 않았다. |
| 데이터·불변식 | PASS | 해당 run의 artifact ID, source SHA, 검증 attempt, 허용 파일·checksum, 게시 digest 전달이 유지된다. test/prod의 고정 환경·명령과 job 집합을 계약 검사한다. |
| 실패·수명 | PASS | 두 배포는 각각 publish 성공에 의존한다. 단일 공용 concurrency, cancel-in-progress:false, 45분 제한을 둔다. fake sudo 실행에서 0/1/2/37/124/143/255 종료 코드가 보존된다. 실제 timeout 후 VM 상태는 자동 복구됐다고 가정하지 않는다. |
| 외부·프레임워크 | PASS | actionlint 1.7.12 통과. GitHub 공식 expressions/contexts/concurrency 문서로 기본 success 조건, job if의 vars, 문자열 대소문자 비교, pending FIFO 미보장을 확인했다. 원격 job 실행 결과를 대신하지는 않는다. |
| 함수 문서 | N/A | 신규·의미 변경 production 함수 목록은 비어 있다. 변경 production 경계는 YAML 조건·job과 inline shell이다. comment-function-contract의 KDoc 대상은 없으며 comment-rule-ownership/comment-flow/comment-audit에 따라 활성화·공용 concurrency·root 명령·실패 보존 이유 주석을 해당 경계에 확인했다. |
| 유지보수성 | PASS | 기존 검증·게시 흐름을 재사용하고 운영 고정 job만 추가했다. 운영 전용 runner label은 정적 검사 목록에 추가했으며 접근 권한으로 오인하지 않도록 문서화했다. |
| 검증 무결성 | PASS | 실제 YAML을 읽고 inline shell/Python 경계를 synthetic fixture로 실행하는 33개 unittest와 CI/performance actionlint가 통과했다. 기존 artifact 검증·전체 QC 명령을 약화하지 않았다. 추가 읽기 전용 diff 점검에서도 수정 필요 발견이 없었다. |
| 잔여 위험 명시 | PASS | 원격 CI·전체 Gradle QC·이미지 게시·VM 운영 배포는 미실행이다. prod runner/권한, 메일 기능, 첫 배포 승인과 활성화는 별도 선행 조건이다. |

### 실제 환경 읽기 전용 확인

- GitHub: MATE_PROD_DEPLOY_ENABLED 저장소 변수 미등록. 현재 runner는 online/idle인 mate-service-test-deploy 한 개이며 mate-deploy label을 사용한다. prod runner는 아직 없다.
- VM: VPN 목적지 경로는 utun4에 있고 10.60.0.2:8025 연결은 성공했다. 같은 주소의 SSH 22번 포트는 시간초과였다. 인증 단계까지 도달하지 않았으므로 비밀번호나 SSH key 문제로 단정하지 않는다.
- GitHub/VM 설정, 배포 스위치, 실제 서비스는 변경하지 않았다. 위 사실을 MAT-238의 live 설치·권한 확인에 인계한다.

### 검증 기록

- 격리 Python 3.14 + 저장소 hash-pinned PyYAML: `python -B -m unittest discover -s ops/tests -p 'test_*.py' -v` — 33개 통과.
- 공식 release checksum을 검증한 actionlint 1.7.12: CI/performance workflow 정적 검사 통과.
- `git diff --check` 및 workflow check 통과.
- 전체 Gradle QC, 실제 GitHub run, Docker 이미지 게시, VM 배포: 미실행. Inspect 및 운영 인계에서 별도로 확인한다.

## 운영 전용 호출 자체 점검 — 2026-09-27

이번 점검은 `prod-dedicated-entrypoint`의 변경과 기존 파이프라인 불변식에 한정한다. 전날 전체 Gradle QC는 5,390개 통과·기존 skip 4로 끝났고, 이번에는 앱/Gradle 입력 변경이 없어 재실행하지 않았다. 원격 CI와 운영 설치 성공을 의미하지 않는다.

| 영역 | 판정 | 근거 |
| --- | --- | --- |
| 승인 계약 | PASS | 사용자 승인대로 prod job만 `/usr/local/sbin/mate-deploy-prod`에 검증된 이미지 하나를 전달한다. test 명령은 유지한다. |
| 범위 | PASS | 이번 편집은 ci.yml, test_ci_contract.py, ops/README.md, 이 계획에 한정한다. 기존 actionlint label 편집은 보존했으며 앱·OAuth·harness를 변경하지 않았다. |
| 책임 | PASS | CI는 검증·게시·고정 명령 호출, Infra 전용 명령은 입력 검증·prod 고정, 기존 배포 엔진은 lock·readiness·전환·drain을 소유한다. |
| 의존 방향 | N/A | Kotlin HTTP/application/domain/persistence 계층 변경이 없다. |
| 데이터·불변식 | PASS | 원본 저장소·main·운영 변수 조건, 해당 run의 provenance·digest, dev/test 경로와 공통 배포 concurrency를 유지했다. |
| 실패·수명 | PASS | invalid digest는 sudo 호출 전에 거절한다. 운영 전용 명령의 0/1/2/37/124/143/255 종료 코드를 그대로 보존하는 실제 shell fixture가 통과했다. |
| 외부 계약 | PASS | 실제 VM `sudo-rs 0.2.13-0ubuntu1.2`와 인자 glob 제약을 확인했다. 새 CI는 glob에 의존하지 않는 고정 명령을 호출하며 actionlint 1.7.12도 통과했다. 실제 권한 설치 검증은 미완료로 구분한다. |
| 함수 문서 | N/A | 신규·변경 production 함수는 없다. YAML inline shell 호출과 이유 주석만 변경했으며 comment-rule-ownership/comment-flow/comment-audit에 따라 prod 고정 책임을 root 명령 경계에 명시했다. Kotlin KDoc 대상이 없다. |
| 유지보수성 | PASS | 공유 엔진을 복제하지 않고 전용 입력 경계만 추가했다. Backend README와 CI의 명령을 같은 계약으로 맞췄다. |
| 검증 무결성 | PASS | 33개 계약 unittest 및 actionlint(CI/performance) 통과. synthetic fixture와 fake sudo만 사용했으며 실제 배포를 실행하지 않았다. 기존 provenance 검사를 약화하지 않았다. |
| 잔여 위험 | PASS | VM 설치·권한 조회·runner 등록, 기존 VM deploy.py 정합성 확인, SES 기능, 첫 prod 승인·운영 활성화·PR은 남아 있다. 이전 두 회귀 보강 제안은 별도 승인 범위로 남긴다. |

VM SSH는 VPN 두 자원 교체 후 정상화됐다. 운영 설치에는 사용자 터미널의 관리자 인증이 필요하며 비밀번호나 Docker 권한 우회로 대체하지 않는다. 정식 test/review/inspect 및 실제 운영 기동 완료로 보고하지 않는다.
