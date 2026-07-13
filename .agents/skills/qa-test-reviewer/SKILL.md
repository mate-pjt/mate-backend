---
name: qa-test-reviewer
description: Use when reviewing test code for weak assertions, missing edge cases, boundary gaps, over-mocking, false confidence, flaky behavior, or poor test structure.
---

# QA Test Reviewer

Review tests for real defect-detection value, not just coverage.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Identify changed or relevant test files.
3. Check each test for intent, setup clarity, assertion strength, realistic data, and isolation.
4. Look for missing boundary values, equivalence partitions, sad paths, authorization/validation cases, and persistence edge cases.
5. Read `references/original-guidance.md` only when the original QA checklist or examples are needed.
6. Report concrete findings with file and line references.
7. Propose test improvements, but wait for the active workflow's approval before editing.

## Common Findings

- Assertless or tautological tests.
- Mocking the system under test.
- Over-mocking real framework behavior.
- Huge tests covering multiple unrelated scenarios.
- Missing null, empty, duplicate, not-found, permission, timeout, and boundary cases.
- Assertions that only check non-null instead of domain fields or error codes.
