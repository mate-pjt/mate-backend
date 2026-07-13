---
name: code-refactoring-refactor-clean
description: Use when refactoring Kotlin/Spring/jOOQ code for clarity, maintainability, duplication removal, responsibility alignment, and performance without changing approved behavior.
---

# Code Refactoring

Keep refactors small, behavior-preserving, and tied to the user's request or an approved review finding.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Identify the specific smell or risk being addressed: duplication, unclear naming, long method, poor boundaries, unnecessary coupling, performance issue, or Mate convention drift.
3. Read `references/original-guidance.md` only when deeper refactoring patterns, examples, or checklists are needed.
4. Propose the smallest safe change. Do not introduce speculative abstractions.
5. Preserve public behavior and existing tests unless the user explicitly approved a behavior change.
6. Apply edits only after the active workflow permits edits.
7. Validate with the narrowest relevant Gradle test first, then broader tests when the changed surface warrants it.

## Mate Guardrails

- Do not refactor across more files than the active workflow allows.
- Do not change unrelated code, comments, formatting, or package structure.
- Keep adapter, port, application, domain, and persistence boundaries intact.
- Preserve `MateException` + `ErrorCode`, `CommonResponse<T>`, transaction, Clock, executor, and DB concurrency contracts.
- If the refactor is review-driven, wait for explicit approval before editing.

## References

- `references/original-guidance.md`: original downloaded long-form refactoring guidance.
