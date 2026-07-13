---
name: to-issues
description: Use when converting an approved plan, spec, PRD, or test matrix into independently implementable vertical slices for user approval.
---

# To Issues

Break approved work into small, verifiable slices that the implement or test workflow can execute safely.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Read the approved `implementation_plan.md`, spec, or test matrix.
3. Inspect the relevant codebase area when needed to avoid speculative tasks.
4. Create slices that are independently verifiable and ordered by dependency.
5. Prefer thin vertical slices over horizontal layer-only chunks, except when test workflow explicitly groups by layer.
6. Present the slices to the user for approval.
7. If a persistent status update is needed, use a short Linear comment or final response summary.
8. Do not create a task archive; use Git, PRs, Linear, and LLM Wiki for durable history.

## Slice Rules

- Each slice has a clear outcome and validation command.
- Each slice respects the active workflow's approval gates and remains small enough for user review.
- File count is a review-size signal, not the goal. Do not split or merge files in ways that distort the domain/package structure.
- HITL slices are used only for decisions that genuinely require user input.
- AFK slices are preferred when the work can be verified mechanically.
