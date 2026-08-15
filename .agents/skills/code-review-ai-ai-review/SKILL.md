---
name: code-review-ai-ai-review
description: Use when reviewing changed code or tests for bugs, regressions, architecture violations, performance risks, security issues, maintainability problems, and missing or weak tests before commit or PR.
---

# Code Review

Review as a bug-finding and risk-reduction pass. Findings lead the output.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. List changed files with `git diff --name-only` or the workflow-provided file list.
3. Review language·framework correctness and behavioral regressions.
4. Review architecture·infrastructure boundaries and role ownership.
5. Review domain invariants, security, data integrity, and operational failure modes.
6. Review validation integrity against the approved risk checks and test evidence.
7. Deduplicate findings and report severity, `path:line`, impact, evidence, and focused validation.
8. Apply an approved finding through the active workflow edit gate and record the author's accept or reject rationale.
9. A clean review states the residual risk and validation evidence.

## Mate Review Checklist

- Input adapters call input ports, output adapters implement output ports, and domain code stays independent from transport and persistence technology.
- Service transaction boundaries contain atomic database work; external calls run outside them.
- Domain and application models are plain Kotlin; jOOQ records and HTTP DTOs remain in their owning boundaries.
- Exceptions use `MateException` + `ErrorCode`.
- Logs contain safe identifiers and use `AppLog` for structured warn/error events; runtime secrets remain in the secret store.
- Time uses injected `Clock`.
- Tests assert meaningful behavior and include edge/error cases.
