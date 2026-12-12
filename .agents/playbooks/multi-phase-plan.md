# multi-phase-plan: Mate backend 체크리스트

1. 계획을 둘 곳: 작업 지시서 폴더의 `plans/` 또는 Plane 이슈 댓글.
2. 크기: 상한은 `.agents/bin/pr-size.py`의 `LIMITS`(feature·fix 1,000줄, 그 밖 400줄)다. 테스트 코드, 삭제 줄, 생성 파일(`swagger-readonly/*.json`, lock 파일)은 세지 않는다. 계획 목표는 PR당 제품 코드 700줄 이하다.
3. 나누는 기본형: 사용자에게 보이는 단위(엔드포인트·유스케이스 하나와 그 테스트). 계층별(migration만, service만)로 나누면 "쓰이지 않는 코드"가 merge되니 피한다.
   - migration이 있으면 맨 앞 PR에 둔다.
   - `mate-web-reference`·`mate-admin` 화면은 같은 key의 별도 PR이다.
4. PR마다 적는다: 의존(무엇 뒤에 오는지), 건드리는 파일, 한 가지 변경, 보이는 결과, 검증(unit·live·perf).
5. 승인: 승인된 Plane 이슈 안에서 하는 나누기는 사용자 답을 기다리지 않고 진행한다. 범위가 바뀌면 그 결정만 묻는다.
6. 크기 예외: 나눌 수 없으면 이유를 사용자에게 묻는다. 승인받으면 plan에 `size_exception: <이유>`와 `size_exception_approved_by: <승인 링크 https://...>`를 적고 PR 본문 첫 줄에 같은 이유와 링크를 쓴다. 링크가 없으면 `guard commit`이 막는다.
7. Plane 이슈를 새로 쓰거나 고치면 `.agents/docs/user-explanation.md`의 이슈 틀을 쓴다.
