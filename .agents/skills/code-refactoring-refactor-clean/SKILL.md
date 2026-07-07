---
name: code-refactoring-refactor-clean
description: Use when refactoring Java/Spring code for clean code, SOLID, maintainability, duplication removal, method/class extraction, performance cleanup, and Mate convention compliance.
---

# Code Refactoring

Keep refactors small, behavior-preserving, and tied to the user's request or an approved review finding.

## Workflow

1. Run `.agents/bin/refresh-rules` before proposing or applying refactors.
2. Identify the specific smell or risk being addressed: duplication, unclear naming, long method, poor boundaries, unnecessary coupling, performance issue, or Mate convention drift.
3. Read `references/original-guidance.md` only when deeper refactoring patterns, examples, or checklists are needed.
4. Propose the smallest safe change. Do not introduce speculative abstractions.
5. Preserve public behavior and existing tests unless the user explicitly approved a behavior change.
6. Apply edits only after the active workflow permits edits.
7. Validate with the narrowest relevant Gradle test first, then broader tests when the changed surface warrants it.

## Mate Guardrails

- Do not refactor across more files than the active workflow allows.
- Do not change unrelated code, comments, formatting, or package structure.
- Keep Controller, Service, Repository, DTO, Entity boundaries intact.
- Preserve `MateException` + `ErrorCode`, `CommonResponse<T>`, transaction, Clock, and virtual-thread rules.
- If the refactor is review-driven, wait for explicit approval before editing.

## References

- `references/original-guidance.md`: original downloaded long-form refactoring guidance.
