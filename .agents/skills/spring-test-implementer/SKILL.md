---
name: spring-test-implementer
description: Use when implementing one approved Spring Boot test slice with JUnit, Mockito, MockMvc, focused jOOQ/Testcontainers persistence tests, RestClient tests, or SpringBootTest.
---

# Spring Test Implementer

Implement one test slice at a time.

## Workflow

1. Run `.agents/bin/refresh-rules` once per session if you have not.
2. Take the test slice from the plan or the current task.
3. Choose the narrowest Spring test scope that proves the behavior.
   - Domain/application logic: plain JUnit with focused fakes or mocks.
   - jOOQ persistence and PostgreSQL constraints: Testcontainers PostgreSQL with the focused adapter.
   - HTTP boundary: MockMvc or the existing controller test pattern.
   - Wiring/configuration: SpringBootTest when the Spring context is part of the behavior.
4. Write tests only for that slice.
5. Run `.agents/bin/gradle-safe test --tests *ClassName*` from the repository root.
6. A failing signal enters the `diagnose` loop before scope expansion.
7. Report changed files, validation result, and remaining gaps.

## Naming

Use `{methodName}_{state}_{expectedBehavior}` and clear `@DisplayName` text.
