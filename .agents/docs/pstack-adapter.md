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

사용자의 최신 지시에 따라 이전 자율 PR 승인·merge·운영 배포 위임보다 이 절을 우선한다. 승인된 범위의 구현·테스트·독립 리뷰와 검증된 결과 정리는 자율 진행한다. PR은 기본 draft로 준비하고 실제 결과 캡처/녹화, 테스트 결과, 미검증 범위를 제공하여 상훈님의 리뷰를 기다린다. PR 승인과 merge는 기본적으로 상훈님의 명시적 검토·승인 후 진행하며, 만두가 자신을 사용자 대신 PR 승인자로 취급하거나 자동 merge하지 않는다. 이 최신 지시로 기다리는 PR을 운영 배포로 우회하지 않는다. 별도 구체 지시가 없으면 해당 변경의 배포도 승인·merge 이후에만 검토한다. 로컬 `workflow approve commit` 기록은 commit/push/PR 준비 범위의 승인이지 GitHub PR 승인·merge 허가가 아니다.
