---
name: grill-me
description: Interview the user relentlessly about a plan or design until reaching shared understanding, resolving each branch of the decision tree. Use when user wants to stress-test a plan, get grilled on their design, or mentions "grill me".
---

## Instructions

### Step 0: 헌법 규칙 리마인드 (필수)
인터뷰를 시작하기 전에 반드시 `.agents/bin/refresh-rules`를 실행하여 헌법 핵심 규칙을 다시 읽는다. 유저의 설계가 헌법을 위반하지 않는지 인터뷰 과정에서 점검하라.

### Interview Process

Interview me relentlessly about every aspect of this plan until we reach a shared understanding. Walk down each branch of the design tree, resolving dependencies between decisions one-by-one. For each question, provide your recommended answer.

Ask the questions one at a time.

If a question can be answered by exploring the codebase, explore the codebase instead.
