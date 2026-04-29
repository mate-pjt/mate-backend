# ⚠️ 제8장. 예외 처리 & 제9장. 로깅

## 8. 예외 처리 (Exception)

### 8.1 구조
```
ErrorCode (Interface)
├── GlobalErrorCode (Enum) — 공통 에러 (C001~)
├── MemberErrorCode (Enum) — 회원 에러 (M001~)
├── BidErrorCode (Enum)    — 공고 에러 (B001~)
└── ...도메인별로 분리
```

### 8.2 도메인 에러코드 작성 예시
```java
@Getter
@RequiredArgsConstructor
public enum MemberErrorCode implements ErrorCode {
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "M001", "회원을 찾을 수 없습니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "M002", "이미 사용 중인 이메일입니다."),
    DUPLICATE_BUSINESS_NUMBER(HttpStatus.CONFLICT, "M003", "이미 등록된 사업자번호입니다."),
    INVALID_PASSWORD(HttpStatus.UNAUTHORIZED, "M004", "비밀번호가 일치하지 않습니다."),
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "M005", "이메일 인증이 완료되지 않았습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
```

### 8.3 예외 던지기 (유일한 허용 방법)
```java
// ✅ 유일하게 허용되는 방식
throw new MateException(MemberErrorCode.MEMBER_NOT_FOUND);
throw new MateException(MemberErrorCode.DUPLICATE_EMAIL, "중복 이메일: " + email);

// ❌ 절대 금지
throw new RuntimeException("회원을 찾을 수 없습니다.");
throw new IllegalArgumentException("잘못된 입력");
throw new ResponseStatusException(HttpStatus.NOT_FOUND, "...");
throw new Exception("...");
```

---

## 9. 로깅 (Logging)

### 9.1 절대 규칙
- **모든 구조화된 로깅은 `AppLog` 유틸리티를 통해서만 한다.**
- 단순 디버깅용 `log.debug()`는 허용하되, warn/error 레벨은 반드시 AppLog 경유.
- **로그에 민감 정보(비밀번호, 토큰, 사업자번호 전체) 절대 출력 금지.**
- 로그 메시지에 한글 사용 금지. **영문 + 구조화된 key=value 포맷.**

### 9.2 AppLog 사용 예시
```java
// ✅ 올바른 사용
AppLog.businessException(log, errorCode.getCode(), errorCode.getMessage(), status, ex);

// ❌ 금지: 직접 로거 호출로 비정형 로그 생성
log.error("회원가입 실패했어요: " + email);
```
