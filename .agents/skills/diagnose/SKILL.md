---
name: diagnose
description: Use when debugging failing builds, failing tests, runtime bugs, broken behavior, flaky behavior, performance regressions, or hard-to-explain errors.
---

# Diagnose

Build a fast feedback loop before changing code.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Reproduce the failure with the narrowest deterministic command or test.
3. Minimize the failing case.
4. State the most likely cause and at least one alternate hypothesis.
5. Inspect or instrument the smallest relevant code path.
6. Apply the smallest fix allowed by the active workflow.
7. Re-run the failing check, then a broader relevant check if needed.
8. Stop after the workflow's retry limit and report the exact blocker.
9. Read `references/original-guidance.md` only when the full diagnosis playbook is needed.

## Feedback Loop Options

- Focused Gradle test
- Reproducing unit or slice test
- HTTP/curl reproduction
- CLI or fixture replay
- Log or trace comparison
- Minimal throwaway harness

## Guardrails

- Do not guess-edit without a reproduction path unless the failure is a compile error with an obvious fix.
- Do not hide failing output.
- Do not broaden scope until the narrow check passes.
