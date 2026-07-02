# Backend 리뷰 작업표

status: active
track: MAT-7-industry-master-backend

이 문서는 `mate-backend` review workflow가 관리한다.

## 사용 원칙

- 리뷰 workflow는 변경 파일을 먼저 확인한다.
- 발견사항은 심각도, 파일 위치, 수정 여부를 함께 기록한다.
- 리뷰에서 나온 수정은 사용자 승인 후 별도 구현/수정 slice로 진행한다.

## 현재 리뷰 대기

- 없음

---

## Review. MAT-7 industry master backend

### Context preflight

- Linear issue `MAT-7` is identified from branch `feature/MAT-7-industry-master-backend`.
- Linear issue `MAT-7` is `In Progress` with `phase:review`, `repo:mate-backend`, and `current-focus` labels.
- `implementation_plan.md`, `tasks/implement.md`, and `tasks/test.md` all point to `MAT-7-industry-master-backend`.
- Previous `tasks/review.md` was for `bid-notice-query-api`; it had no pending finding and is rolled over to this track.
- Actual git status includes MAT-7 schema/domain/application/persistence/test changes, workflow lifecycle updates, task document updates, and one unrelated IDE-local file candidate.

### [x] P3. IDE-local `.idea/.name` is included as an untracked review candidate

#### Finding

The working tree contains an untracked `.idea/.name` file whose content is `implementation_plan.md`. This file is an IntelliJ local project setting, not part of the MAT-7 backend schema/service/test work. If it is accidentally staged, the branch will carry machine-local IDE metadata unrelated to the issue.

#### Proposed fix

- Remove `.idea/.name` from the working tree or add it to the appropriate IDE ignore policy if the file keeps being recreated.
- Keep the already tracked `.idea` project files unchanged unless the user explicitly wants to revisit IDE metadata policy.

#### Fix status

- Removed the untracked `.idea/.name` file.
- Left the already tracked `.idea` project files unchanged.

### Review validation

- Static review performed across MAT-7 schema, domain package move, application use case/port/service, jOOQ persistence adapter, focused tests, workflow contract changes, Linear issue state, and task documents.
- Tests were not rerun in this pass because the finding is a workspace hygiene issue and does not change production/test behavior.
- PASS: `git diff --check`; LF-to-CRLF conversion warnings remain.

### [x] P2. Kotlin interface default implementation fails class-level coverage gate

#### Finding

`./gradlew jacocoTestCoverageVerification` failed because `IndustryMasterUseCase.DefaultImpls` was measured as a separate class with 0% line coverage. The failing method was the `upsert(command)` default implementation on the input port interface.

#### Proposed fix

- Keep `IndustryMasterUseCase` as a pure application port contract.
- Move the single-item `upsert(command)` helper implementation into `IndustryMasterService`, where the bulk-save policy and transaction boundary are implemented.
- Re-run the service-focused test and Jacoco coverage gate.

#### Fix status

- Removed the default implementation from `IndustryMasterUseCase.upsert(command)`.
- Added `IndustryMasterService.upsert(command)` that delegates to `upsertAll(listOf(command))`.
- PASS: `./gradlew test --tests '*IndustryMasterServiceTest'`
- PASS: `./gradlew test jacocoTestCoverageVerification`
