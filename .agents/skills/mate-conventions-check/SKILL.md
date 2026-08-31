---
name: mate-conventions-check
description: Use when creating, editing, or reviewing Mate Kotlin/Spring/jOOQ code for project compliance across adapters, ports, application services, domain models, persistence, exceptions, logging, transactions, and time rules.
---

# Mate Conventions Check

Use this skill as the local constitution gate for Mate backend work.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. Identify which layers were touched.
3. Check the relevant rules first, then broaden when the change crosses boundaries.
4. Use the current `.agents/rules` files as the project authority.
5. Report pass/fail by layer with concrete file references.
6. If a violation needs code changes, follow the active workflow's edit approval gate.

## Core Checks

- Dependency: input adapters call input ports/application use cases; output adapters implement output ports; domain stays independent from Spring MVC and jOOQ.
- Boundary models: HTTP DTO, application command/result/read model, domain model, and jOOQ record each remain in their owning layer.
- Persistence: jOOQ queries live in output adapters, bind parameters, limit reads, and preserve DB constraints and idempotency rules.
- Transactions: atomic work is short; external I/O and heavy parsing stay outside DB transactions.
- Exception: use `MateException` with domain `ErrorCode`.
- Logging: logs contain safe identifiers and structured warn/error events through `AppLog`; runtime secrets remain in the secret store.
- Time: injected `Clock` supplies the current time.
- Documentation: apply the whole of `.agents/rules/10_code_comments.md`, including policy IDs `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, and `comment-audit`, as the single rule source. Missing required documentation or placing a rule outside its owning layer is `FAIL`.
