### Opening a PR

Invoked at the end of every other playbook.

Work from a git worktree off trunk (`origin/dev` in Mate), and keep unrelated work out of it. Rebase into small, landable commits. Reread the diff before commit and delete dead code, needless layers, and narration. In Mate, run `.agents/bin/workflow guard commit` (PR size and evidence) before the commit.

Title: `type(scope): subject`, naming a real symbol when one carries the change. Body: a one-minute briefing under 40 lines with these `##` headings in order, dropping empty ones: `## Why`, `## What changed`, `## Scope`, `## Tradeoffs` (only rejected alternatives a reviewer would otherwise ask about), `## Blast Radius`, `## Verification`, `## Evidence` (Drive links to the captures and the Plane comment that explains them).

Stack follow-ups by base branch. Open PRs ready with `gh pr create` without `--draft`. Base is `dev` in Mate. Opening a PR does not start a babysit.
