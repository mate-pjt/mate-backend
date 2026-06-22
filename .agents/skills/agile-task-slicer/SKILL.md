---
name: agile-task-slicer
description: Use when turning an approved implementation plan or test matrix into workflow-specific task slices for incremental implementation or testing.
---

# Agile Task Slicer

Create logical, verifiable slices without writing production or test code.

## Workflow

1. Run `scripts/refresh-rules.sh`.
2. Read the approved plan or test matrix.
3. Group work into slices that are small enough to validate but not one-test-method tiny.
4. Separate layers when the test workflow needs layer-specific execution.
5. Add a validation checkpoint to each major slice.
6. Write or update the correct workflow task document using exact markers: `[ ]`, `[/]`, `[x]`:
   - implementation slices: `tasks/implement.md`
   - test slices: `tasks/test.md`
7. Read `references/original-guidance.md` only if the original slicing rules are needed.

## Stop Condition

Stop after producing or updating the task document. Do not implement code.
