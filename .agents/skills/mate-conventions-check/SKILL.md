---
name: mate-conventions-check
description: Use when creating, editing, or reviewing Mate Java/Spring code for project constitution compliance across Entity, Service, Controller, DTO, Repository, exception, logging, transaction, and time rules.
---

# Mate Conventions Check

Use this skill as the local constitution gate for Mate backend work.

## Workflow

1. Run `.agents/bin/refresh-rules`.
2. Identify which layers were touched.
3. Check only the relevant rules first, then broaden if the change crosses boundaries.
4. Read `references/original-guidance.md` only when a full checklist or original wording is needed.
5. Report pass/fail by layer with concrete file references.
6. If a violation needs code changes, follow the active workflow's edit approval gate.

## Core Checks

- Entity: no setters, `@Data`, `@AllArgsConstructor`, `@OneToMany`, eager relationship, or bidirectional mapping.
- Controller: calls Service only, returns DTOs wrapped in `CommonResponse<T>`, no business logic.
- Service: class-level read-only transaction, write methods override transaction, no long external calls inside transactions.
- Repository: no dependency on higher layers.
- Exception: use `MateException` with domain `ErrorCode`.
- Logging: no secrets; structured warn/error logging through `AppLog`.
- Time: use injected `Clock`, not direct `now()`.
- Tests: meaningful assertions and relevant edge cases.
