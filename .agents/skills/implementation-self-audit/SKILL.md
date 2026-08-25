---
name: implementation-self-audit
description: Use after an approved Backend implementation slice is complete and before handoff to test workflow. Verify the final production diff against the approved contract and report auditable PASS, FAIL, or N/A evidence without prescribing test scenarios.
---

# Implementation Self-Audit

Use this skill after the production implementation and focused validation are complete. This is an implementation quality gate, not a substitute for the independent test or review workflow.

## Inputs

- Linear child `done_when`, `non_goals`, `allowed_files`, `risk_checks`, and `validation_commands`
- Approved issue-specific plan and slice strategy
- Final `git diff --stat`, `git diff --name-only`, and path-scoped production diff
- Focused validation output and any unresolved failure evidence

## Required Audit

Report every row as `PASS`, `FAIL`, or `N/A` with concrete evidence. `N/A` requires a reason.

| Area | Required decision |
| --- | --- |
| Approved contract | Every approved behavior, state, response, persistence, and failure contract is implemented and traceable to the final diff. |
| Scope | No unapproved behavior, file, dependency, migration, or compatibility change was introduced. |
| Responsibilities | Controller, application service, policy/component, port, adapter, and domain responsibilities remain separated; no class became an accidental coordinator for unrelated work. |
| Dependency direction | HTTP, application, domain, persistence, generated code, and external client dependencies point in the allowed direction. |
| Data and invariants | Null/state semantics, identity, idempotency, freshness, count equations, DB constraints, and application validation express the same contract. |
| Failure and lifecycle | Error translation, transaction boundary, locking, retry, concurrency, timeout, and resource ownership cover every path introduced by the diff. |
| External and framework contract | Actual external fields and framework binding, numeric, enum, duration, redirect, serialization, and generated-code behavior were verified instead of inferred. |
| Function documentation | Every new or meaningfully changed production function was reviewed; boundary and non-obvious functions have current Korean KDoc or reason comments, and orchestration functions expose the core call flow in plain Korean without narrating every obvious call. Omissions are limited to self-explanatory accessors or one-line delegation. |
| Maintainability | Names, file placement, class size, duplicate branching, comments, and abstractions match existing patterns and keep the next change local. |
| Validation integrity | Focused validation exercised the changed production boundary; production behavior or existing expectations were not weakened merely to obtain a pass. |
| Residual risk | Unverified behavior, environment dependency, migration risk, or deferred work is explicitly reported. |

## Gate

1. Build the audit from the approved plan and actual diff, not from memory or the implementation summary.
2. A `FAIL` returns the slice to the coding loop. Fix the production issue, rerun the affected focused validation, and repeat the full audit.
3. Do not report the implementation complete or hand it to the test workflow while any `FAIL` remains.
4. Do not turn this audit into a list of tests for the test workflow. Record behavior and evidence only; independent test design remains independent.
5. If the approved contract itself is contradictory, stop and request a contract decision instead of choosing a convenient interpretation.
6. Include the changed production function list and documentation decision in the audit; a missing required comment is a `FAIL`.

## Completion Report

Include the completed audit table, changed production boundaries, focused validation evidence, and residual risks in the implementation handoff.
