---
name: to-issues
description: Use when converting an approved plan, spec, PRD, or test matrix into independently implementable vertical slices in the workflow-specific task document.
---

# To Issues

Break approved work into small, verifiable slices that the implement or test workflow can execute safely.

## Workflow

1. Run `scripts/refresh-rules.sh`.
2. Read the approved `implementation_plan.md`, spec, or test matrix.
3. Inspect the relevant codebase area when needed to avoid speculative tasks.
4. Create slices that are independently verifiable and ordered by dependency.
5. Prefer thin vertical slices over horizontal layer-only chunks, except when test workflow explicitly groups by layer.
6. Write or update the correct workflow task document using `[ ]`, `[/]`, and `[x]` task markers:
   - implementation slices: `tasks/implement.md`
   - test slices: `tasks/test.md`
   - review follow-ups: `tasks/review.md`
   - inspect preflight criteria or current QC queue: `tasks/inspect.md`
7. Compare `implementation_plan.md` `active_track` with the target task document `track` before writing:
   - preserve completed slices when the track is unchanged.
   - when a different previous track is fully closed, replace only the current workflow's task document and set its `track` to the new value.
   - never create a task archive; use Git history.
8. Read `references/original-guidance.md` only when deeper tracer-bullet or issue-writing guidance is needed.

## Slice Rules

- Each slice has a clear outcome and validation command.
- Each slice respects the active workflow's approval gates and remains small enough for user review.
- File count is a review-size signal, not the goal. Do not split or merge files in ways that distort the domain/package structure.
- HITL slices are used only for decisions that genuinely require user input.
- AFK slices are preferred when the work can be verified mechanically.
