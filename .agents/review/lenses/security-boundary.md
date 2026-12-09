---
# 렌즈 형식 v1. 앞머리 형식과 본문 절은 transaction-concurrency.md 머리 주석과 같다.
name: 인증·권한 경계
version: 1
category: security
triggers:
  paths: ["mate-api/src/main/**/global/security/**", "mate-api/src/main/**/global/config/*Cors*",
          "mate-api/src/main/**/global/config/*Security*", "mate-api/src/main/**/adapter/input/web/auth/**",
          "mate-api/src/main/**/adapter/input/web/admin*/**", "mate-api/src/main/**/adapter/input/web/**/Admin*Controller.kt",
          "mate-api/src/main/**/adapter/out/http/auth/**", "mate-api/src/main/**/application/service/auth/**",
          "mate-api/src/main/**/application/service/admin*/**", "mate-api/src/main/**/adapter/out/security/**",
          "mate-api/src/main/**/adapter/out/storage/**"]
  added_lines: ["hasRole\(", "hasAuthority\(", "permitAll", "requestMatchers\(", "ROLE_", "AdminPermission",
                "requireConfigured", "token-required", "allowedOrigins", "allowCredentials", "requestURI",
                "[Pp]ermission", "[Aa]uthoriz", "presign", "signatureDuration", "contentLength", "Set-Cookie", "SameSite", "password", "Password"]
---
## 고르는 기준

누가 무엇을 할 수 있는지(인증 주체, 역할, 회사 편집 권한), 또는 브라우저·외부가 무엇을 받을 수 있는지(CORS, 쿠키, 서명 URL, 응답 본문의 비밀값)를 바꾸면 고른다.
- 규칙이 못 잡는 예:
  - 일반 도메인 서비스 안의 권한 확인 순서 변경(예: `companyprofile`의 편집 권한 확인을 잠금 뒤로 옮김).
  - 컨트롤러 `@ModelAttribute`·인터셉터로 인증을 막는 변경(필터가 아님).
  - 설정 기본값(`application-*.yml`의 `token-required`, 허용 origin 목록) 변경.
  - 새 관리자 API가 기존 필터 경로 패턴에 그냥 얹히는 변경(경로 문자열만 추가).
- 고르지 않는다: 사용자에게 보이는 문구만 바뀐 변경, 권한과 무관한 화면 데이터 필드 추가.
- 로그 변경은 기록하는 값이 그대로이고 문장만 바뀔 때만 제외한다. 로그·예외 메시지에 새 값(토큰, 비밀번호, 개인정보, 원문 payload)을 남기면 고른다.

## 2차 점검

- 막는 쪽으로 실패하는가: 토큰·세션 설정이 비어 있거나 잘못되면 401/403으로 끝나는가. 로컬 모드 예외가 관리자 계정 경로까지 열지 않는가.
- 필터와 컨트롤러가 같은 경로를 보는가: 인코딩된 경로(`%2F`, 대소문자, 끝 `/`)가 필터를 비켜 가고 컨트롤러에는 닿지 않는가.
- 권한 확인 위치: 존재 여부·잠금보다 먼저 하는가. 남의 회사 ID로 404/409를 구분해 존재를 알 수 없는가.
- 관리자 API(`/api/v1/admin/**`)의 CORS 허용 목록·`allowCredentials`에 관리자 화면 외 origin이 섞이지 않는가. 사용자 API는 등록된 사용자 프론트 주소만 허용하는가. GET도 origin을 보는가.
- 서명 URL은 유효 시간 범위, 크기·checksum을 서명에 포함하는가. 확정 전 임시 경로가 무제한으로 남지 않는가.
- 비밀번호·임시 비밀번호·토큰·OAuth code를 응답·로그·예외 메시지·이력에 남기는가. 남기면 계획에 있어도 `security`로 사람에게 넘긴다.
- 외부 인증 제공자(OAuth, OIDC) 주소·파라미터를 실제 문서와 대조했는가. 대역 서버로만 검증했으면 사람에게 넘긴다.
- 새 방어 분기를 실제로 지나는 HTTP 통합 테스트가 있는가(다른 층에서 먼저 걸러지는 설정이면 검증이 아니다).

## 근거

- 지난 지적 security 7건·auth 5건(고침 8, 반박 받아들임 1, 사용자에게 물음 1, 닫힐 때 열림 1, 위 묶음 외 1):
  #163 G1·C2(토큰 빈 설정·디코딩 안 된 경로), #167 G1·C1(관리자 API CORS에 사용자 origin), #171 G1(토큰 빈 설정이면 관리자 권한 통과),
  #166 G1·#180 G1(권한과 잠금 순서), #182 G1·C1(서명 URL 크기), #175 G2(네이버 OIDC 대조 안 됨, 사용자에게 물음), #189 C1(임시 비밀번호 원문 응답).
- 테스트 부족 지적 #163·#189(방어 분기를 지나지 않는 통합 테스트).
- 규칙: .agents/rules/04_exception_logging.md(비밀값 로그 금지), 06_api_naming.md(internal API 인증 구분).
