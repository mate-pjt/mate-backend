---
name: backend-architect
description: Use when designing backend services, APIs, domain boundaries, persistence models, integration patterns, transaction boundaries, resilience, observability, or scalable Spring architecture.
---

# Backend Architect

Use this skill during design workflow and architecture-sensitive backend changes.

## Workflow

1. Ground the design in the existing Mate package structure and domain glossary.
2. Identify the domain model, API contract, service boundary, repository needs, transaction boundaries, and failure modes.
3. Prefer the simplest design that satisfies the current requirement while leaving clear extension points.
4. Read `references/original-guidance.md` only when deeper architecture patterns, distributed-system tradeoffs, or API design examples are needed.
5. Produce implementation-plan material, not production code, unless the active workflow is implementation and edits are approved.
6. Cross-check the design against Mate conventions before presenting it.

## Mate Architecture Guardrails

- Keep dependency direction Controller -> Service -> Repository.
- Keep domain packages limited to approved subpackages.
- Use DTOs at API boundaries and Entities inside domain/persistence boundaries.
- Avoid long transactions and external API calls inside transactional work.
- Use domain-specific `ErrorCode` values and `MateException`.
- Use injected `Clock` for time-dependent design.
- Include tests for each layer touched by the design.

## Design Output Shape

For new features, include:

- Class and package layout
- Entity/VO/DTO sketches
- Service and repository method signatures
- Flyway/schema changes
- API endpoints
- Error and edge cases
- Test plan

## References

- `references/original-guidance.md`: original downloaded long-form backend architecture guidance.
