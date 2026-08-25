---
name: eli5
description: Explain a completed change to someone with no prior knowledge using a self-contained HTML artifact with large visuals and few words. Use for the final Mate inspect handoff.
---

# ELI5

Explain the final, validated change as if the reader knows nothing about the code or its technical terms.

Create a self-contained HTML artifact with big pictures, short sentences, and no remote dependencies. Ground every statement in the final diff and validation evidence.

- Start with the user situation and the visible result.
- Show the normal flow in a small number of connected steps: what arrives, what is checked or decided, and what result is handed forward.
- Show only the important rejection, retry, or rollback branch that changes the user outcome.
- Explain an unavoidable technical term with a familiar analogy before showing its exact name.
- Do not narrate file lists, framework layers, workflow history, or obvious choices as if they were difficult design decisions.
- Do not include secrets, tokens, private payloads, or real personal and company data.

For Mate inspect, write the artifact after final QC to `build/reports/eli5/<linear-issue>.html`, verify that its title and core flow render coherently, and provide its absolute clickable path in the final handoff.
