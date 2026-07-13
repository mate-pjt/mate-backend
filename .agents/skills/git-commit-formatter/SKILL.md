---
name: git-commit-formatter
description: Use when generating a Conventional Commit message from the current git diff for Mate backend work; propose the message but do not run git commit unless explicitly approved.
---

# Git Commit Formatter

Generate a commit message only. Do not commit by default.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Inspect `git diff --name-only`, `git diff`, and staged diff if relevant.
3. Classify the change as `feat`, `fix`, `refactor`, `test`, `docs`, or `chore`.
4. Write a Korean Conventional Commit subject.
5. Include a concise Korean body explaining why and what changed.
6. Ask for explicit approval before any commit action.
7. If approved, ensure the active workflow recorded `.agents/bin/workflow approve commit`.
8. Read `references/original-guidance.md` only if the original commit-format rules are needed.

## Format

```text
<type>: <Korean subject>

- <why/what bullet>
- <why/what bullet>
```
