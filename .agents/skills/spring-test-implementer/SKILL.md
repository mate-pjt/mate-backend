---
name: spring-test-implementer
description: Use when implementing one approved Spring Boot test slice with JUnit, Mockito, MockMvc, focused jOOQ/Testcontainers persistence tests, RestClient tests, or SpringBootTest.
---

# Spring Test Implementer

Implement exactly one approved test slice at a time.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Use the user-approved test slice from the current conversation or test matrix.
3. Choose the narrowest Spring test scope that proves the behavior.
   - Domain/application logic: plain JUnit with focused fakes or mocks.
   - jOOQ persistence and PostgreSQL constraints: Testcontainers PostgreSQL with the focused adapter.
   - HTTP boundary: MockMvc or the existing controller test pattern.
   - Wiring/configuration: SpringBootTest only when the Spring context is part of the behavior.
4. Write tests only for that slice.
5. Run `./gradlew test --tests *ClassName*` from `mate-api`.
6. If it fails, use `diagnose` before broad edits.
7. Stop and report changed files, validation result, and remaining gaps. Do not commit.

## Naming

Use `{methodName}_{state}_{expectedBehavior}` and clear `@DisplayName` text.
