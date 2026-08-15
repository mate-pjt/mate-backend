---
name: diagnose
description: Use when debugging failing builds, failing tests, runtime bugs, broken behavior, flaky behavior, performance regressions, or hard-to-explain errors.
---

# Diagnose

Start with a fast feedback loop and use its evidence for the code change.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. Reproduce the failure with the narrowest deterministic command or test.
3. Minimize the failing case.
4. State the most likely cause and at least one alternate hypothesis.
5. Inspect or instrument the smallest relevant code path.
6. Apply the smallest fix allowed by the active workflow.
7. Re-run the failing check, then a broader relevant check if needed.
8. At the workflow retry limit, report the exact blocker and evidence.

## Feedback Loop Options

- Focused Gradle test
- Reproducing unit or slice test
- HTTP/curl reproduction
- CLI or fixture replay
- Log or trace comparison
- Minimal throwaway harness

## Success conditions

- A reproduction path or an exact compiler diagnostic leads each edit.
- The report includes complete failing output and the final passing signal.
- Scope expands after the narrow check passes and the remaining risk justifies it.
