---
name: spring-test-implementer
description: Use when implementing one approved Spring Boot test slice from tasks/test.md with the proper JUnit, Mockito, MockMvc, DataJpaTest, RestClientTest, or SpringBootTest scope.
---

# Spring Test Implementer

Implement exactly one approved test slice at a time.

## Workflow

1. Run `scripts/refresh-rules.sh`.
2. Read `tasks/test.md` and find the current `[/]` slice.
3. Choose the narrowest Spring test scope that proves the behavior.
4. Write tests only for that slice.
5. Run `./gradlew test --tests *ClassName*` from `mate-api`.
6. If it fails, use `diagnose` before broad edits.
7. Mark the slice `[x]` only after the focused test passes.
8. Stop and report. Do not commit.
9. Read `references/original-guidance.md` only when the original annotation or naming guidance is needed.

## Naming

Use `{methodName}_{state}_{expectedBehavior}` and clear `@DisplayName` text.
