# Installed Poteto pstack adapter

Source is `cursor/plugins/pstack`, commit `3fa33bb0f927bea2ccacd48a3cfda95145fb6bae`, MIT. On mate-dev the unmodified original entrypoint is `/home/sanghoon/.codex/skills/poteto-mode/SKILL.md`. Reading this adapter or printing a launcher message is not execution of pstack.

At each relevant workflow, read that original SKILL.md fully and the selected original playbook/leaf skills. Then perform its applicable steps using available official tools. Record original skill path, source revision, selected playbook, actions actually performed, test/artifact evidence and unsupported steps in the issue's working record. Do not say pstack executed unless those steps were performed.

- design / uncertain requirements: `poteto-mode/playbooks/investigation.md` or `feature.md`.
- implement / bug fix / refactor: choose the matching `poteto-mode/playbooks/feature.md`, `bug-fix.md`, or `refactoring.md` from the actual task.
- test / review: read and execute the relevant verification principle leaf skill and `no-comments/SKILL.md` where installed. Independent review and existing Mate quality gates remain mandatory.
- inspect / PR: execute `poteto-mode/playbooks/opening-a-pr.md`. For authorized merge/deployment use `shipping.md` while retaining all required platform confirmations and repository protection.
- harness-maintenance: select `investigation.md` for diagnosis and the relevant implementation playbook for the fix; preserve pre-existing changes and protected files.

All relative references above are beneath `/home/sanghoon/.codex/skills/`. Read every triggered leaf referenced by the original skill before applying or citing its principle. New workers must read the original `poteto-mode/worker.md` and receive complete user scope plus the entrypoint's absolute path.

## Codex compatibility and authorization

Original Cursor Task/Project/bugbot, cursor-team-kit slash commands, and named Claude/Gemini model slugs may not exist here. Do not fabricate execution or install unrelated tools to imitate them. Use official Codex subagent/thread tooling with the current inherited model where supported and label the adaptation. A same-model independent reviewer is not a diverse-model panel. Missing required plugin/runner steps remain explicitly unsupported until a supported replacement is verified.

Original autonomy prose is not new permission. Mate user approvals, scoped delegated decisions, platform confirmation/handoff, production data privacy, branch protections, independent reviews and the machine-wide `.agents/bin/gradle-safe` gate take precedence. Never override a denial by interpreting pstack's “Just do it” as authorization. No original pstack source files are changed by this adapter.

## 최신 PR 결정권 (2026-11-17)

승인 주체, 내부 단계 위임, 사용자 PR 최종 결정 및 플랫폼 경계는 [승인 위임 계약](delegated-approval.md)을 단일 원본으로 따른다. 이 계약은 기존 workflow·skill의 반복 사용자 승인 문구보다 우선하며 기술적 guard와 검증 기준을 바꾸지 않는다.
