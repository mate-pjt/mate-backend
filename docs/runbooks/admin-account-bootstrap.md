# 첫 최고 관리자 등록 Runbook

관리자 계정은 관리자 화면에서 최고 관리자(`SUPER_ADMIN`)가 추가한다. 처음에는 최고 관리자가 없으므로, 환경마다 첫 최고 관리자 한 명만 내부 토큰으로 등록한다.

## 원칙

- 환경마다 한 번만, 사람이 직접 실행한다. 자동화·배포 스크립트·migration에 넣지 않는다.
- 토큰은 비밀 저장소에서 꺼낸 내부 관리자 토큰(`mate.internal-api.ingestion-token` 값)을 쓴다. 명령 기록·채팅·문서에 토큰 값을 남기지 않는다.
- 이메일은 그 운영자가 관리자 화면에 로그인할 Google 이메일이다. 서버가 앞뒤 공백을 지우고 소문자로 저장한다.
- 두 번째 관리자부터는 관리자 화면의 관리자 계정 관리에서 추가한다.

## 등록

```bash
read -rs MATE_INTERNAL_API_TOKEN   # 비밀 저장소의 토큰을 붙여 넣는다

curl -X POST https://<api-host>/api/v1/admin/admin-accounts \
  -H "Authorization: Bearer $MATE_INTERNAL_API_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"email":"<운영자 Google 이메일>","role":"SUPER_ADMIN"}'
```

성공하면 `201`과 `data.status = ACTIVE`인 계정이 돌아온다.

| 응답 | 뜻 | 할 일 |
|---|---|---|
| `409 ADMIN_ACCOUNT_EMAIL_DUPLICATED` | 이미 등록된 이메일 | 아래 확인으로 역할과 상태를 본다. 다시 등록하지 않는다. |
| `400 C001` | 이메일 형식 오류 | 이메일을 고쳐 다시 실행한다. |
| `401 C004` | 토큰 누락·불일치, 또는 서버에 토큰 설정이 없음 | 비밀 저장소의 토큰과 서버 설정을 확인한다. |

## 확인

```bash
curl https://<api-host>/api/v1/admin/admin-accounts \
  -H "Authorization: Bearer $MATE_INTERNAL_API_TOKEN"

unset MATE_INTERNAL_API_TOKEN
```

`data.items`에 등록한 이메일이 `role = SUPER_ADMIN`, `status = ACTIVE`로 있어야 한다. 등록 이력은 `admin_account_events` 표에 `CREATED`로 남는다.
