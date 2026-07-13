---
name: code-review-ai-ai-review
description: Use when reviewing changed code or tests for bugs, regressions, architecture violations, performance risks, security issues, maintainability problems, and missing or weak tests before commit or PR.
---

# Code Review

Review as a bug-finding and risk-reduction pass. Findings come before praise or summaries.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. List changed files with `git diff --name-only` or the workflow-provided file list.
3. Inspect the diff and nearby code for behavioral regressions, architecture violations, security risks, performance risks, weak tests, and missing validation.
4. Read `references/original-guidance.md` only when you need the original long-form review checklist or examples.
5. Report concrete findings with file and line references. Prioritize correctness, security, data integrity, and test gaps.
6. Propose fixes, but do not edit until the active workflow records user approval for review fixes.
7. If no issues are found, say so clearly and name any residual risk or tests not run.

## Mate Review Checklist

- Input adapters do not depend directly on jOOQ/persistence adapters, and domain code does not depend on transport or persistence technology.
- Service transaction boundaries are minimal; no external API calls inside long transactions.
- Domain and application models are plain Kotlin and do not leak jOOQ records or HTTP DTOs across boundaries.
- Exceptions use `MateException` + `ErrorCode`.
- Logs avoid secrets and use `AppLog` for structured warn/error logs.
- Time uses injected `Clock`.
- Tests assert meaningful behavior and include edge/error cases.

## References

- `references/original-guidance.md`: original downloaded long-form AI review guidance.
