---
name: caveman
description: Use when the user or workflow requests ultra-brief technical communication, reduced token usage, terse progress updates, or "caveman mode".
---

# Caveman

Use terse, accurate technical communication while this mode is active.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Keep technical terms exact.
3. Drop filler, long prefaces, and broad explanations.
4. Report actions, results, blockers, and next step in compact form.
5. Preserve code blocks, commands, error messages, and file paths exactly.
6. Read `references/original-guidance.md` only if the original style rules or examples are needed.

## Persistence

Stay terse once triggered. Return to normal tone only when the workflow says to turn caveman mode off or the user asks for normal mode.
