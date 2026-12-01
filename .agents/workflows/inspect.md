---
description: Risk-based pre-PR backend QC and PR preparation
---

# 품질 검사와 PR 준비

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. 실제 Linear child의 `goal`, `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`와 approved plan, test matrix, review finding 처리표를 확인하고 `In Progress`를 유지한다.
3. `git diff --name-only`의 실제 변경 경로를 Linear `allowed_files`와 대조한다. 범위 밖 파일이 있으면 `scope_violation`으로 실패시키고, 없으면 `scope_violation: 0`을 기록한다.
4. 최종 diff로 Wiki Update Check를 한 번 수행한다.
   - `../mate-docs/llms.md` → `../mate-docs/docs/engineering/documentation.md` → 관련 기존 문서 1~2개 순서로 읽고, 전체 문서를 순회하지 않는다.
   - 중앙 가이드의 판정식과 세 가지 증명 질문을 적용하며 기본 판정은 `NOT_REQUIRED`다.
   - 가이드의 `UPDATE_REQUIRED` 또는 `NOT_REQUIRED` 근거 형식으로 결과를 남긴다. 현재 상태·담당자·issue·PR·일회성 검증 기록은 장기 문서에 넣지 않는다.
5. Linear `validation_commands`, 실제 변경 경로, risk checks에 맞는 final QC를 한 번 실행하고 `test_pass`를 기록한다.

제품 코드가 포함된 slice는 변경 범위만 로컬에서 검사한다:

```bash
.agents/bin/gradle-safe ktlintCheck test --tests "<변경·추가한 테스트 클래스>" --tests "*ArchitectureTest"
```

`--tests`에는 이번 diff가 직접 바꾼 production 클래스의 테스트와 새로 추가·수정한 테스트 클래스를 넣고 `*ArchitectureTest`는 항상 포함한다. 로컬에서 `clean build jacocoTestCoverageVerification`은 실행하지 않는다. 전체 테스트는 개발 VM 메모리를 소진하고, 같은 전체 QC를 PR CI(`clean build jacocoTestCoverageVerification`)가 수행한다. PR CI가 실패하면 원인을 고쳐 같은 PR에 push한다.

하네스 전용 slice:

```bash
python3 -B .agents/bin/pr-evidence-workflow-test.py
bash -n .agents/bin/workflow .agents/bin/workflow-self-test
```

6. final QC가 통과하고 Wiki Update Check가 `UPDATE_REQUIRED`이면 장기 문서를 바로 갱신한다.
   - `../mate-docs/llms.md`에서 질문에 맞는 기존 문서 하나를 고르고, 기존 문서로 설명할 수 없을 때만 새 문서를 만든다.
   - 편집 직전 `.agents/bin/workflow guard edit <mate-docs-path...>`를 실행한다. 장기 문서 경로는 `../mate-docs/llms.md`와 `../mate-docs/docs/**`이며, 로컬 결과물은 아래 현재 이슈 ELI5 HTML만 별도로 허용한다.
   - 별도 문서 Linear issue를 만들지 않고 현재 child issue를 추적 근거로 사용한다.
   - Backend PR에 문서를 섞지 않고 `mate-docs` 저장소의 별도 commit과 PR로 전달한다.
   - `mate-docs`에 다른 작업의 미완료 변경이 있으면 덮어쓰지 않고 충돌을 보고한 뒤 문서 갱신만 보류한다.
7. 실패는 `diagnose`와 `error-recovery` 절차로 원인과 환경 경합을 분류하고 해결 후보와 현재 gate 상태를 보고한다.
8. 통과하면 공통 PR template으로 문제, PR slice, 결정, 위험, finding 처리, validation evidence, rollback, Linear links와 Wiki Update Check 결과를 준비한다.
9. 최종 QC가 끝난 실제 diff를 `.agents/skills/eli5/SKILL.md`로 설명하는 `ELI5 HTML`을 항상 생성한다.
   - 결과물은 원격 의존성이 없는 단일 HTML이며 `build/reports/eli5/<linear-issue>.html`에 둔다.
   - 편집 직전 `.agents/bin/workflow guard edit build/reports/eli5/<linear-issue>.html`을 실행한다. 현재 plan의 정확한 `MAT-숫자` 이슈 파일만 허용하며 다른 이슈·제품 경로·경로 우회·symlink는 허용하지 않는다. HTML은 로컬 검토 결과물로 제품 commit에 넣지 않는다.
   - 사용자가 겪는 상황과 눈에 보이는 결과를 먼저 말하고, 입력이 어떤 판단을 거쳐 어떤 결과가 되는지 정상 흐름을 짧게 연결한다.
   - 사용자 결과가 달라지는 중요한 거절·재시도·rollback만 한 갈래로 보여준다. 실제 diff와 검증 근거에 없는 동작이나 고민을 만들지 않는다.
   - 비밀값, token, private payload와 실제 개인정보·회사정보는 넣지 않는다.
   - 제목, 핵심 흐름, HTML 구조를 확인한 뒤 최종 보고에 절대경로의 클릭 가능한 링크를 제공한다.
10. PR 본문과 별도로 사용자에게 최종 diff 기준의 `개발자 인수 요약`을 제공한다. ELI5 HTML은 쉬운 입문 설명이고, 개발자 인수 요약은 아래의 정확한 코드·도메인 근거를 보존하므로 서로 대체하지 않는다.
   - `핵심 비즈니스·도메인 규칙`: 기능 결과를 한 줄로 먼저 말하고, 중요한 판단과 불변식 2~4개를 도메인 의미부터 설명한다. 정확한 code identifier는 뒤에 함께 쓴다. 해당 규칙이 없는 harness·infrastructure 변경은 핵심 운영 계약으로 대체한다.
   - `실제 동작 흐름`: 정상 경로를 4~7단계로 연결한다. 각 단계는 실제로 받은 도메인 값·상태, 그 값으로 수행한 판단·결합·변환, 다음 단계에 넘긴 결과를 설명한다. `Controller → Service → DTO` 같은 계층 이름만 나열하지 않으며, 이해에 필요한 중요한 실패·재시도 경로만 한 갈래 덧붙인다.
   - `꼭 볼 코드`: 변경 규모에 따라 실행 흐름 순서대로 1~5개의 `path:line`을 고른다. 각 링크 뒤에 해당 코드가 받는 값, 핵심 조건·분기·계산·중복 제거·정렬·상태 전이, 보존하는 불변식 또는 만드는 결과를 1~3문장으로 설명한다. 각 위치가 어떤 질문에 답하는지 설명하되, 파일 역할이나 "어떤 질문에 답하는지"만 적고 끝내지 않는다. 비즈니스 정책과 상태 전이를 우선하며, 계약의 핵심이 아닌 기계적 DTO·mapper는 제외한다.
   - 코드 식별자와 `canonical`, `relation`, `projector`, `facts` 같은 내부 용어는 설명의 주어로만 사용하지 않는다. 필요하면 실제 도메인 뜻을 먼저 풀어 쓰고 정확한 identifier를 뒤에 덧붙인다.
   - `검증 결과와 남은 위험`: 핵심 규칙이 어떤 test·review evidence로 확인됐는지 연결하고, 아직 보장하지 못한 실제 제약만 남긴다.
   - 승인 계약, 최종 diff, test evidence, review finding 처리 결과에 추적 가능한 내용만 사용한다.
   - 기본 분량은 5분 안에 읽을 수 있는 한 화면으로 제한하고, 전체 파일 목록·테스트 로그·workflow 진행 기록은 넣지 않는다.
11. `git-commit-formatter`로 실제 diff에 맞는 Conventional Commit 메시지를 만들고 PR 제목과 함께 승인된 commit·push·draft PR 준비 범위를 대조한다. 위임 범위 안이면 만두가 판단하며 PR 최종 승인은 사용자에게 남긴다.
12. 승인 label로 `.agents/bin/workflow approve commit <label>`과 `guard commit <label>`을 실행한 뒤 선택된 파일만 stage하고 commit·push·PR을 수행한다.
13. PR 생성 시 Linear를 `In Review`로 바꾼다.
14. Clean CI와 사용자 final diff 확인 완료 시 `Ready to Merge`, merge 확인 시 `Done`으로 바꾼다.

## PR 결과 증거와 캡처 불가 처리

- PR 검토 요청 전 해당 변경의 실제 화면 녹화 또는 캡처를 제공한다. 기존 디자인 이미지를 실제 검증 화면으로 대체하지 않는다. 테스트 데이터만 사용하고 개인정보·토큰은 캡처에서 제외한다.
- `build/reports/pr-evidence/MAT-숫자.json` manifest에 issue, head(현재 git HEAD), environment, captured_at, scenario, limitations, artifacts를 기록한다. 각 artifact는 path(로컬 절대경로), sha256, url(사용자가 열 수 있는 HTTPS 링크)을 가진다. GitHub attachment 또는 승인된 결과물 공유 링크를 PR 본문에 넣고 실제 열림을 확인한다.
- `mode: ui`이면 해당 페이지 캡처/영상이 필요하다. 화면 없는 백엔드·하네스 변경은 `mode: backend-only`로 실제 합성 API 응답·테스트 결과 화면을 캡처하고, limitations에 UI 미검증 이유를 적는다. 이를 제품 화면 검증 완료라고 부르지 않는다.
- 캡처를 못 하면 `mode: unavailable`로 실제 사유·제한과 대체 검증을 기록하고 commit/draft PR 준비를 계속한다. 화면 검증은 미완료로 명시한다. 로컬 파일 경로만으로 공유 완료라 하지 않는다. PR 본문에는 시나리오, 기대→관찰, 환경/버전, 증거 링크, 미검증 범위를 함께 넣는다.
- `guard commit`은 manifest의 이슈/HEAD, 필수 설명, 파일 존재와 해시/이미지·영상 형식, 공유 링크를 검사한다. 링크 실제 접근 가능성과 이미지 내용/개인정보는 사람이 아닌 독립 리뷰 에이전트도 확인해야 한다. 이 구조 검사는 내용 진실성이나 외부 링크 접근을 보증하지 않는다.
- commit으로 HEAD가 바뀌면 push/PR guard 전에 동일 증거가 최종 변경을 보여 주는지 확인하고 head를 갱신한다. 코드가 달라졌으면 다시 캡처한다. 증거는 승인·CI·독립 리뷰를 대체하지 않는다.
- 승인 주체/출처 처리와 worktree 정합성은 `.agents/docs/delegated-approval.md`를 따른다.

### 증거 검증 보완
- 제품 inspect와 harness-maintenance 양쪽 commit guard에서 같은 증거 검사를 실행한다. 하네스 검증 entrypoint는 `python3 -B .agents/bin/pr-evidence-workflow-test.py`이며 기존 workflow-self-test의 검증 항목은 유지하고 합성 승인 출처 fixture를 함께 제공한다. 이 진입점에서 승인 출처 회귀 테스트도 실행한다.
- `subject_sha256`는 `.agents/bin/pr-evidence.py`의 `subject_digest(repository_root)` 결과를 기록한다. HEAD 외에 tracked diff와 untracked 경로/크기/수정시각을 묶는다. untracked 파일 내용 자체는 비밀값 보호를 위해 읽지 않으므로 동일 metadata의 변조까지 보장하지 않는다. 최종 diff 독립 리뷰는 필수다.
- manifest의 정확한 현재 이슈 경로만 inspect guard가 허용하며 다른 이슈/경로 우회/symlink는 차단한다. 캡처 파일은 승인된 capture 도구 결과를 참조한다.
- PNG는 CRC·IHDR·IDAT·IEND 및 zlib pixel data와 row filter를 실제 해석한다. 지원 포맷은 non-interlaced 8-bit grayscale/RGB/RGBA PNG다. JPEG/녹화는 ffprobe와 ffmpeg로 frame decoding을 검증하며 도구가 없으면 통과시키지 않는다.
- `backend-only`는 작업 분류자의 선언이다. 자동으로 UI 영향 없음이 증명되는 것은 아니며 독립 리뷰가 실제 변경을 보고 확인한다. 링크 접근, UI 적합성, 개인정보 마스킹은 구조 검사와 별개로 확인한다.

## 최신 PR 결정권 (2026-11-17)

승인 주체, 내부 단계 위임, 사용자 PR 최종 결정 및 플랫폼 경계는 [승인 위임 계약](../docs/delegated-approval.md)을 단일 원본으로 따른다. 이 계약은 기존 workflow·skill의 반복 사용자 승인 문구보다 우선하며 기술적 guard와 검증 기준을 바꾸지 않는다.

- subject fingerprint는 staged diff와 unstaged diff를 구분하여 hashing하므로 index 변경을 worktree 원복으로 숨길 수 없다. 비PNG decoder는 JPEG/MP4/WebM signature와 file/pipe protocol 및 허용 demuxer whitelist를 적용하며 playlist 입력은 decoder 전에 거절한다.

### 캡처 없이 진행하는 기록

캡처를 구할 수 없을 때만 manifest에 `mode: unavailable`, `unavailable_reason`, `limitations`, `environment`, `issue` 또는 로컬 task key, `head`, `subject_sha256`을 기록한다. `alternative_validation` 배열에는 실제 command, result(PASS/FAIL/NOT_RUN), log_path와 sha256을 넣는다. 도구는 로그 존재/해시와 현재 변경 연결을 확인하지만 실패한 테스트를 성공으로 바꾸지 않는다. 테스트 실패·미실행은 PR에 그대로 공개한다. PR은 draft로 작성하고 사용자 승인·merge를 기다린다. 임의 이미지나 합성 테스트 fixture를 캡처 대용으로 제시하지 않는다.

Linear 한도 때문에 새 이슈를 만들 수 없으면 plan에 `task_key: TASK-20261117-harness-evidence`처럼 작업 key를 쓰고 branch에도 같은 key를 포함한다. 증거 파일 이름도 해당 key를 사용한다. 기존 Linear issue의 Done 기록은 보존하며 이후 Plane/Linear 이슈에 연결한다.

## 사용자 설명 적용

이 단계에서 작성하거나 갱신하는 사용자 대상 PR·Linear/Plane 이슈·보고서는 `.agents/docs/user-explanation.md`에 따라 `explain-like-my-blog`를 실제 적용한다. 결과·전후 변화, 왜 필요한지, 실제 동작, 검증과 미검증, 가능한 캡처/영상 순서로 설명한다. 기술 계약·완료 조건·출처를 쉬운 설명으로 대체하거나 생략하지 않는다. 이관 원문은 수정하지 않고 별도 설명을 붙인다.

## 승인 기록

승인 주체와 CLI 기록은 [승인 위임 계약](../docs/delegated-approval.md)을 따른다. 이 문서의 `workflow approve` 명령에는 현재 단계의 `--record <JSON 파일>`을 함께 전달한다. 원 사용자 범위 승인과 내부 위임 판단을 분리하며, 위임된 단계에서 사용자 재승인을 반복하지 않는다.
