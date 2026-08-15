---
name: qa-test-reviewer
description: Use when reviewing test code for weak assertions, missing edge cases, boundary gaps, over-mocking, false confidence, flaky behavior, or poor test structure.
---

# QA Test Reviewer

Review tests for defect-detection value, with coverage as a supporting signal.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. Identify changed or relevant test files.
3. Check each test for intent, setup clarity, assertion strength, realistic data, and isolation.
4. Look for missing boundary values, equivalence partitions, sad paths, authorization/validation cases, and persistence edge cases.
5. Report concrete findings with file and line references.
6. Apply an approved test improvement through the active workflow edit gate.

## Quality signals

- Each test contains domain-relevant assertions.
- The system under test stays real and mocks represent real boundaries.
- Framework behavior uses focused integration support when it affects the contract.
- One test communicates one scenario.
- Null, empty, duplicate, missing resource, permission, timeout, and boundary cases follow the approved risk matrix.
