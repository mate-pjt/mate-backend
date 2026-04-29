# 🌿 제16장. Git 컨벤션

## 16.1 커밋 메시지
```
{type}: {요약} (한글 OK)

feat: 회원가입 API 구현
fix: 이메일 중복 검증 로직 수정
refactor: MemberService 트랜잭션 범위 조정
docs: README API 명세 추가
test: MemberService 단위 테스트 추가
chore: Flyway 마이그레이션 V2 추가
```

## 16.2 브랜치
```
main           ← 운영
develop        ← 개발 통합
feat/{기능명}   ← 기능 개발 (예: feat/member-signup)
fix/{버그명}    ← 버그 수정
```

---

> **이 헌법은 프로젝트가 끝날 때까지 유효하다. 수정은 유저의 명시적 요청이 있을 때만 가능하다.**
