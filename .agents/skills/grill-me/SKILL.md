---
name: grill-me
description: Use when interviewing the user to clarify a plan, design, requirement, or decision tree before implementation; ask one question at a time and include a recommended answer.
---

# Grill Me

Use this skill during design workflow to reach shared understanding before writing an implementation plan.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. If the answer can be discovered from the codebase, inspect the code instead of asking.
3. Ask one question at a time.
4. For each question, include the recommended answer and why it fits Mate conventions.
5. Continue until requirements, data shape, APIs, edge cases, and approval criteria are settled.
6. Read `references/original-guidance.md` only if the original interview wording is needed.

## Stop Condition

Stop asking when the remaining choices are implementation details already governed by Mate rules or the user explicitly approves the design direction.
