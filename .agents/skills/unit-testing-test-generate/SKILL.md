---
name: unit-testing-test-generate
description: Use when generating or expanding Kotlin/Spring/jOOQ tests, drafting test matrices, finding missing edge cases, improving assertions, or creating unit, boundary, persistence, and integration tests.
---

# Test Generation

Use this skill to plan behavior-focused tests, with coverage as a supporting signal.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. Identify the production behavior, changed files, and risk areas.
3. Draft a test matrix before writing tests when the active workflow requires approval.
4. Cover happy paths, sad paths, boundary values, empty/null data, authorization/validation failures, persistence behavior, and external dependency failures.
5. Choose the lightest Spring test type that proves the behavior:
   - Domain/value object/application service: plain JUnit; use mocks or fakes only at real boundaries.
   - jOOQ persistence adapter and DB constraints: focused Testcontainers PostgreSQL test.
   - HTTP adapter: MockMvc and the existing controller test pattern.
   - Full flow/configuration: `@SpringBootTest` when the Spring context is part of the behavior.
6. After writing tests, run the narrowest relevant Gradle test command first.

## Mate Test Guardrails

- One test method verifies one scenario.
- Assertions check meaningful domain fields, state transitions, and error codes.
- The system under test stays real; mocks and fakes represent actual boundaries.
- Use fixed `Clock` for time-dependent behavior.
- Fixtures represent reachable states and make invalid states explicit.

## Output Shape

When drafting a test matrix, group scenarios by layer and logical slice, then ask for approval before editing if the workflow requires it.
