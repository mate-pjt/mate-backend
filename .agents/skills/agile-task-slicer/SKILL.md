---
name: agile-task-slicer
description: Use when turning an approved implementation plan or test matrix into workflow-specific logical slices for incremental implementation or testing.
---

# Agile Task Slicer

Create logical, verifiable slices without writing production or test code.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Read the approved plan or test matrix.
3. Group work into slices that are small enough to validate but not one-test-method tiny.
4. Separate layers when the test workflow needs layer-specific execution.
5. Add a validation checkpoint to each major slice.
6. Present the slice list to the user for approval.
7. If persistent status is needed, keep it short in Linear or the final response.

## Stop Condition

Stop after producing the approved slice proposal. Do not implement code.
