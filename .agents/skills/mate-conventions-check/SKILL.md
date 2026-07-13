---
name: mate-conventions-check
description: Use when creating, editing, or reviewing Mate Kotlin/Spring/jOOQ code for project compliance across adapters, ports, application services, domain models, persistence, exceptions, logging, transactions, and time rules.
---

# Mate Conventions Check

Use this skill as the local constitution gate for Mate backend work.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Identify which layers were touched.
3. Check only the relevant rules first, then broaden if the change crosses boundaries.
4. Use the current `.agents/rules` files as the project authority. The downloaded reference is historical background, not a current checklist.
5. Report pass/fail by layer with concrete file references.
6. If a violation needs code changes, follow the active workflow's edit approval gate.

## Core Checks

- Dependency: input adapters call input ports/application use cases; output adapters implement output ports; domain does not depend on Spring MVC or jOOQ.
- Boundary models: HTTP DTO, application command/result/read model, domain model, and jOOQ record responsibilities do not leak across layers.
- Persistence: jOOQ queries live in output adapters, bind parameters, limit reads, and preserve DB constraints and idempotency rules.
- Transactions: atomic work is short; external I/O and heavy parsing stay outside DB transactions.
- Exception: use `MateException` with domain `ErrorCode`.
- Logging: no secrets; structured warn/error logging through `AppLog`.
- Time: use injected `Clock`, not direct `now()`.
- Tests: approved contracts determine expectations; assertions cover meaningful behavior and relevant edge cases.
