---
name: design-first-gate
description: Use when a new backend capability, domain model, API, database schema, or cross-boundary flow needs design before implementation.
---

# Design First Gate

The active design workflow owns the interview, plan, approval, and stop condition. This skill helps identify what the plan must settle.

## Check

- User goal and non-goals
- Domain terms and invariants
- Input/output adapter and application port boundaries
- Plain Kotlin domain, command/result/read model responsibilities
- Flyway schema, jOOQ access, constraints, indexes, and migration risk
- HTTP or event contract
- Transaction, concurrency, retry, idempotency, and failure recovery
- Test and operational validation

Ask one decision at a time and include a recommendation with its tradeoff. Produce plan material only. Implementation begins in the implement workflow after exact plan metadata says `status: approved` and `readiness: ready`.
