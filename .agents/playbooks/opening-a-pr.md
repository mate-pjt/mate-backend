# opening-a-pr: Mate backend PR 체크리스트

guard를 통과했다. PR을 열기 전에 아래를 채운다.

1. 제목: `type(scope): subject (MATEP-n 또는 task key)`.
2. 본문: `.github/pull_request_template.md` 틀을 짧은 한국어 문장으로 채운다. Plane 이슈 링크는 템플릿대로 `## 왜 바꿨나요` 절에 둔다. 본문 첫 줄은 크기 예외일 때만 쓰고, 이유와 승인 링크를 적는다.
3. `## 화면 증거`: Drive 링크, Plane 근거 댓글 링크, API를 바꿨으면 바뀐 API마다 Swagger 화면 링크(`.agents/docs/evidence.md` "API 문서 화면"), 짝 `mate-web-reference` PR 링크. 화면이 없으면 미검증이라고 밝힌다.
4. 설명 방식은 `.agents/docs/user-explanation.md`(결과와 전후 변화 먼저).
5. `mate-docs`는 이 변경 때문에 기존 설명이 실제와 달라졌을 때만, `../mate-docs/llms.md`에서 문서를 찾아 그 저장소의 별도 PR로 고친다.
6. base는 `dev`. 본문 끝 줄, 리뷰 대응, merge는 워크스페이스 `AGENTS.md` "승인"·"PR 리뷰"를 따른다.
7. `hold` 라벨은 사용자 전용이다(PR 댓글 `/hold`로 달고 `/unhold`로 푼다). 작성 세션은 달지 않는다. hold가 붙으면 AI 리뷰가 멈추고, 작성 세션은 그 라벨을 뗄 수 없다. 사람이 정해야 할 것이 있으면 판단 자료 notes의 `human_check`나 리뷰 스레드의 `**확인이 필요해요**` 답글에 쓴다. 리뷰 봇이 PR 맨 위 '정해 주실 것'에 모으고 `🧑 확인 필요`로 두어 자동 merge하지 않는다. `.agents/review/risk.yml`의 위험도 높음 경로를 바꾼 PR도 봇이 `🧑`로 둔다.
