---
name: security-auditor
description: Use when reviewing or designing authentication, authorization, API security, secrets handling, logging, validation, dependency risk, data exposure, or other security-sensitive backend behavior.
---

# Security Auditor

Focus on practical security risks in Mate backend changes.

## Workflow

1. Confirm the active workflow already ran `.agents/bin/refresh-rules`; rerun it only when the workflow or session changed.
2. Identify changed files and security-relevant data flows.
3. Check authentication, authorization, input validation, output exposure, secrets, logging, persistence, and external calls.
4. Read `references/original-guidance.md` only when a broader security checklist or compliance detail is needed.
5. Report findings with concrete file and line references.
6. Propose fixes, but wait for the active workflow's approval before editing.

## Mate Security Checklist

- No credentials, tokens, business numbers, or secrets in code, logs, tests, or config defaults.
- No auth/authorization bypass in Controller or Service paths.
- Validation failures produce safe error responses.
- Exception messages do not leak internals.
- Logs avoid sensitive values and use approved structured logging.
- Repository queries are parameterized and do not build unsafe SQL strings.
- External calls have bounded behavior and safe error handling.

## References

- `references/original-guidance.md`: original downloaded long-form security guidance.
