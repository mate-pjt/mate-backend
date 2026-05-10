---
name: api-design-principles
description: Use when designing or reviewing REST or GraphQL APIs, endpoint naming, request/response DTOs, pagination, versioning, error contracts, and developer-facing API consistency.
---

# API Design Principles

Use this skill as a compact API design gate for Mate backend work.

## Workflow

1. Start from the user's use case and the domain vocabulary already present in the codebase.
2. Prefer REST for Mate backend endpoints unless the user explicitly requests GraphQL.
3. Check Mate API rules: `/api/v1`, plural resources, no verbs in paths, `CommonResponse<T>`, domain-specific path variables such as `{memberId}`.
4. Define request DTOs, response DTOs, service signatures, error codes, status codes, and pagination shape before implementation.
5. Read focused references only as needed:
   - `references/rest-best-practices.md` for REST resource design details.
   - `references/graphql-schema-design.md` only for GraphQL work.
   - `references/original-guidance.md` for the original downloaded long-form API guidance.
6. For new or changed endpoints, include validation rules, failure cases, and test scenarios in the design.

## Mate Guardrails

- Controllers call Services only and return DTOs, never Entities.
- All responses are wrapped in `CommonResponse<T>`.
- Errors use `MateException` and a domain `ErrorCode`.
- URI naming follows Mate rules and avoids ad hoc helper or mapper packages.

## Output Shape

When designing an API, provide:

- HTTP method and URI
- Request DTO sketch
- Response DTO sketch
- Success status
- Error codes
- Service method signature
- Required tests
