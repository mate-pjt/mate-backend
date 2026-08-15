---
name: to-issues
description: Turn an approved capability design into merge-safe Linear child PR slices.
---

# To Issues

## Workflow

1. Read the approved capability plan and repository boundaries.
2. Identify user-visible or operational outcomes that can ship independently.
3. Create one child issue per repository PR slice.
4. Connect dependencies through compatible API, DB, event, or configuration boundaries.
5. Add `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands` to every child.
6. Verify that each child can merge, test, review, and revert independently.
7. Present the child list and dependency order for user approval.

## PR slice quality

- One coherent outcome
- Main remains healthy after standalone merge
- Focused validation and full QC commands are explicit
- Rollback or forward-compatible transition is clear
- File count is a review signal while domain and package boundaries stay natural
