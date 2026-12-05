# investigation: Mate backend 체크리스트

1. 읽기만 한다. 파일을 고치거나 commit하지 않는다. 기본 폴더가 아니라 worktree에서 읽는다.
2. Gradle을 돌려야 하면 `.agents/bin/gradle-safe`로만 돌린다.
3. 다른 Mate 저장소는 필요한 파일만 읽는다. `mate-frontend`는 읽기만 한다.
4. 결과는 보고에 쓴다. 관련 Plane 이슈가 있으면 그 이슈에 댓글로 남긴다.
5. 코드 변경이 필요하다는 결론이면 멈추고 `.agents/bin/workflow feature` 또는 `bug-fix`로 다시 시작한다.
