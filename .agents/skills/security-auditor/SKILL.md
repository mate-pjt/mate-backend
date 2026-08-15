---
name: security-auditor
description: Use when reviewing or designing authentication, authorization, API security, secrets handling, logging, validation, dependency risk, data exposure, or other security-sensitive backend behavior.
---

# Security Auditor

Focus on practical security risks in Mate backend changes.

## Workflow

1. Confirm the active workflow ran `.agents/bin/refresh-rules`; run it again at a workflow or session transition.
2. Identify changed files and security-relevant data flows.
3. Check authentication, authorization, input validation, output exposure, secrets, logging, persistence, and external calls.
4. Report findings with concrete file and line references.
5. Apply an approved security finding through the active workflow edit gate.

## Mate Security Checklist

- Credentials and tokens come from approved runtime secret stores; code, logs, tests, and defaults use safe placeholders.
- Every protected Controller and Service path authenticates and authorizes the required actor.
- Validation failures produce safe error responses.
- Exception messages expose the approved public error contract.
- Logs contain safe identifiers and approved structured outcomes.
- Repository queries bind parameters through the established jOOQ patterns.
- External calls have bounded behavior and safe error handling.
