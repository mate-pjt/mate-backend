# 네이버 로그인 켜기

네이버 계정으로 신규 가입과 로그인을 할 수 있다. 기본은 꺼져 있다. 운영자는 아래 4개 값만 넣고 서버를 다시 시작하면 된다.

## 동작 요약

- 처음 오는 네이버 사용자: 네이버가 준 이메일로 가입 화면(`/auth/signup`)에 간다. 이후 가입은 Google과 같은 `POST /api/v1/auth/social-signups`로 끝난다.
- 이미 네이버로 가입한 사용자: 로그인한다. 프론트는 `provider=naver`가 붙은 `/auth/callback`에서 `POST /api/v1/auth/oauth/naver/session-completions`를 호출한다.
- 이메일 제공에 동의하지 않은 사용자: 가입하지 않는다. 프론트 콜백에 `error=SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED`가 붙는다.
- 같은 이메일의 Google 계정이 이미 있는 사용자: 자동으로 연결하지 않는다. 네이버 계정은 별도 계정으로 가입한다. 이메일만으로 같은 사람인지 확정할 수 없어서다(2026-12-04 사용자 결정).
- 꺼져 있거나 값이 없으면 서버는 정상으로 뜬다. 네이버 버튼을 누르면 프론트 `/auth/callback?error=OAUTH_PROVIDER_NOT_CONFIGURED&provider=naver`로 돌아온다. 콜백 API와, 시도 쿠키가 있는 로그인 완료 API는 `503 OAUTH_PROVIDER_NOT_CONFIGURED`를 준다.

## 운영자가 넣을 값

Google 값과 같은 방식으로 Parameter Store에 Spring 속성 이름 그대로 넣는다. 테스트 서버는 `/mate/test/backend/`, 운영 서버는 `/mate/prod/backend/` 아래다. 값은 소스·채팅·스크린샷에 남기지 않는다.

| Parameter Store 이름 | 값 |
| --- | --- |
| `/mate/<test\|prod>/backend/mate.auth.naver.enabled` | `true` |
| `/mate/<test\|prod>/backend/mate.auth.naver.client-id` | 네이버 앱의 Client ID |
| `/mate/<test\|prod>/backend/mate.auth.naver.client-secret` | 네이버 앱의 Client Secret. `mate.auth.google.client-secret`과 같은 유형으로 저장 |
| `/mate/<test\|prod>/backend/mate.auth.naver.redirect-uri` | `https://<백엔드 주소>/api/v1/auth/oauth/naver/callback` |

- `<백엔드 주소>`는 같은 환경의 `mate.auth.google.redirect-uri` 호스트와 같다. 테스트 서버는 `https://api-test.mate-bid.com/api/v1/auth/oauth/naver/callback`이다.
- `enabled=true`인데 나머지 값이 비었거나, redirect-uri 경로가 `/api/v1/auth/oauth/naver/callback`이 아니거나 HTTPS가 아니면 서버가 시작하지 않는다. 잘못된 설정을 조용히 넘기지 않기 위해서다.
- 끄려면 `enabled`를 `false`로 바꾸거나 지우고 다시 시작한다.

## 네이버 개발자센터 설정

1. [네이버 개발자센터](https://developers.naver.com/apps/#/register)에서 애플리케이션을 등록한다. 테스트와 운영은 앱을 따로 만든다.
2. 사용 API는 "네이버 로그인"을 고른다.
3. 제공 정보 선택에서 "연락처 이메일 주소"를 필수로 둔다. "이름", "프로필 사진"은 추가(선택)로 두면 가입 화면에 미리 채워진다.
   - 네이버 OIDC는 `email` scope가 없다. 서버는 `scope=openid`로 요청하고, 이메일은 이 설정으로 받은 동의에 따라 프로필 API(`https://openapi.naver.com/v1/nid/me`)에서 읽는다.
4. 서비스 환경은 PC 웹으로 둔다. 서비스 URL은 그 환경의 프론트 주소다(예: `https://dev.mate-bid.com`).
5. Callback URL에 위 redirect-uri 값을 정확히 넣는다. 환경마다 하나씩이다.
6. 발급된 Client ID와 Client Secret을 위 Parameter Store에 넣는다.
7. 검수 전에는 앱 등록 계정과 "멤버 관리"에 넣은 테스터만 로그인할 수 있다. 일반 공개는 [네이버 검수](https://developers.naver.com/docs/login/verify/verify.md)를 받은 뒤다.

참고: [네이버 로그인 개발가이드(OIDC §3.5, 프로필 API §3.4.5)](https://developers.naver.com/docs/login/devguide/devguide.md)

## 켠 뒤 확인

1. 브라우저에서 `https://<백엔드 주소>/api/v1/auth/oauth/naver/authorizations?returnOrigin=<프론트 주소>`를 연다. 네이버 로그인 화면이 나오면 설정과 경로가 맞다. 프론트 `/auth/callback?error=OAUTH_PROVIDER_NOT_CONFIGURED`로 돌아오면 `enabled`가 켜지지 않았다.
2. 테스터 계정으로 로그인하고 이메일 제공에 동의한다. 처음이면 `<프론트 주소>/auth/signup?returnTo=…&provider=naver&flowId=…`로 돌아온다.
3. 가입을 마친 뒤 같은 계정으로 다시 로그인하면 `<프론트 주소>/auth/callback?…&provider=naver&flowId=…`로 돌아오고 세션이 발급된다.
4. 이메일 동의를 빼고 시도하면 `error=SOCIAL_SIGNUP_VERIFIED_EMAIL_REQUIRED`로 돌아온다.
5. DB에서 `account_social_identities`에 `provider='NAVER'` 행이 생겼는지 본다.

## 주의

- 연결 키는 네이버 OIDC의 `sub`다. 앱마다 다른 값이다. Client ID(앱)를 바꾸면 기존 네이버 회원은 새 사용자로 보인다. 앱을 바꾸지 않는다.
- 회사 소속 신청·초대 확인은 지금 Google 계정의 확인 이메일만 본다. 네이버로 가입한 회원은 이 기능에서 "Google 확인 이메일 필요" 상태가 된다.
- 임시 프론트(`mate-web-reference`)에는 "네이버로 시작하기" 버튼이 있다. 제품 프론트(`mate-frontend`)는 `provider=naver`이면 `/api/v1/auth/oauth/naver/session-completions`를 호출하도록 따로 바꿔야 한다.
