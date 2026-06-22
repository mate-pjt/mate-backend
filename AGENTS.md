# Mate Codex Harness

This repository uses workflow files as top-level orchestration contracts. They are not casual reference docs.

## Mandatory Entry

For any request that mentions or implies a workflow, run the workflow launcher before planning or editing:

```bash
.agents/bin/workflow design
.agents/bin/workflow implement
.agents/bin/workflow test
.agents/bin/workflow review
.agents/bin/workflow inspect
```

Use the closest workflow when the user says things like "기획", "설계", "구현", "개발", "테스트", "리뷰", "점검", or "QC".

After running the launcher:

- Treat the state file printed by the launcher as the current workflow contract.
- Read the workflow file printed by the launcher.
- Use referenced skills as subroutines, not replacements for the workflow.
- Run referenced scripts when instructed.
- Preserve approval gates exactly. Stop and ask when the workflow requires approval.
- Follow the stop conditions printed by the launcher.
- Run `.agents/bin/workflow check` after starting a workflow and before resuming a workflow.
- Run `.agents/bin/workflow guard edit` immediately before file edits during workflow work.
- When the user explicitly approves a gate, record it with the matching command:
  - `.agents/bin/workflow approve plan`
  - `.agents/bin/workflow approve matrix`
  - `.agents/bin/workflow approve slice`
  - `.agents/bin/workflow approve review-fixes`
  - `.agents/bin/workflow approve commit`

## Workflow Map

- `design`: clarify requirements, interview the user, write `implementation_plan.md`, then stop for approval.
- `implement`: read approved `implementation_plan.md`, slice work into `tasks/implement.md`, implement one slice at a time.
- `test`: propose a test matrix, get approval, write tests by logical slice.
- `review`: inspect changed files with architecture, security, QA, and refactoring lenses.
- `inspect`: run final QC gates and propose a conventional commit message.

## Project Rules

- Before architecture-sensitive work, run `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`.
- Preserve user changes. Do not reset, checkout, or revert unrelated work without explicit approval.
- For backend changes, work under `mate-api` and validate with Gradle from that directory.
- Prefer focused validation during a slice, then run `./gradlew test` before declaring completion.
- Implement work must be split by logical domain/function slices, not by an arbitrary file-count target.
- Workflow task documents are split by responsibility:
  - `tasks/implement.md` for implementation slices.
  - `tasks/test.md` for test matrices and test slices.
  - `tasks/review.md` for review findings and follow-up status.
  - `tasks/inspect.md` for final QC/checklist notes.
- Workflow documents are linked, not isolated:
  - implement must record changed files, behavior changes, test handoff, review focus, and validation results in `tasks/implement.md`.
  - test must read `implementation_plan.md`, `tasks/implement.md`, and git diff before proposing tests, then record test slices/results in `tasks/test.md`.
  - review must read `tasks/implement.md`, `tasks/test.md`, and git diff before findings, then record findings/status in `tasks/review.md`.
  - inspect must read all task documents and stop if required tests or P0/P1 findings remain unresolved.
- Before editing during implement workflow, report the detailed implementation strategy: slice goal, files to create/update, why each file is needed, implementation approach, alternatives/trade-offs, risks, and validation commands.
- After the user approves an implementation strategy, ask every slice whether the user wants to type the code directly or wants the agent to apply the edits. If the user chooses direct typing, provide file-by-file code and do not edit files.
- Do not distort package structure or domain design to satisfy a small file count. If a coherent slice touches several files, keep the structure right and make the slice small enough for review.
