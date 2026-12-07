# 첫 최고 관리자 등록 Runbook

관리자 계정은 관리자 화면에서 최고 관리자(`SUPER_ADMIN`)가 추가하고 임시 비밀번호를 발급한다. 처음에는 최고 관리자가 없으므로, 환경마다 첫 최고 관리자 한 명만 내부 토큰으로 등록한다.

## 원칙

- 환경마다 한 번만, 사람이 직접 실행한다. 자동화·배포 스크립트·migration에 넣지 않는다.
- 토큰은 비밀 저장소에서 꺼낸 내부 관리자 토큰(`mate.internal-api.ingestion-token` 값)을 쓴다. 명령 기록·채팅·문서에 토큰 값을 남기지 않는다.
- 이메일은 그 운영자의 관리자 로그인 아이디다. 서버가 앞뒤 공백을 지우고 소문자로 저장한다.
- 임시 비밀번호는 응답 화면으로만 보고 본인에게만 따로 전한다. 명령 기록·채팅·문서·파일에 남기지 않는다.
- 두 번째 관리자부터는 관리자 화면의 관리자 계정 관리에서 추가하고 임시 비밀번호를 발급한다.

## 1. 계정 등록

```bash
read -rs MATE_INTERNAL_API_TOKEN   # 비밀 저장소의 토큰을 붙여 넣는다

curl -X POST https://<api-host>/api/v1/admin/admin-accounts \
  -H "Authorization: Bearer $MATE_INTERNAL_API_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"email":"<운영자 이메일>","role":"SUPER_ADMIN"}'
```

성공하면 `201`과 `data.status = ACTIVE`인 계정이 돌아온다. `data.id`를 다음 단계에 쓴다.

| 응답 | 뜻 | 할 일 |
|---|---|---|
| `409 ADMIN_ACCOUNT_EMAIL_DUPLICATED` | 이미 등록된 이메일 | 아래 확인으로 id·역할·상태를 본다. 다시 등록하지 않는다. |
| `400 C001` | 이메일 형식 오류 | 이메일을 고쳐 다시 실행한다. |
| `401 C004` | 토큰 누락·불일치, 또는 서버에 토큰 설정이 없음 | 비밀 저장소의 토큰과 서버 설정을 확인한다. |

## 2. 임시 비밀번호 발급

```bash
curl -X POST https://<api-host>/api/v1/admin/admin-accounts/<id>/temporary-password \
  -H "Authorization: Bearer $MATE_INTERNAL_API_TOKEN"
```

- 성공하면 `200`과 `data.temporaryPassword`(16자), `data.expiresAt`(24시간 뒤)이 돌아온다. 이 값은 다시 볼 수 없다.
- 발급하면 그 계정의 열린 로그인은 모두 끝나고, 실패 잠금도 풀린다. 이력 표 `admin_account_events`에 `TEMPORARY_PASSWORD_ISSUED`가 남는다.
- `404 ADMIN_ACCOUNT_NOT_FOUND`이면 id를 확인한다.

## 3. 본인이 첫 로그인

1. 관리자 화면에서 이메일과 임시 비밀번호로 로그인한다.
2. 새 비밀번호 설정 화면에서 새 비밀번호를 정한다. 정하면 바로 로그인된다.
3. 24시간 안에 하지 못했으면 2단계를 다시 실행한다.

## 확인

```bash
curl https://<api-host>/api/v1/admin/admin-accounts \
  -H "Authorization: Bearer $MATE_INTERNAL_API_TOKEN"

unset MATE_INTERNAL_API_TOKEN
```

`data.items`에 등록한 이메일이 `role = SUPER_ADMIN`, `status = ACTIVE`로 있어야 한다.

## 복구

마지막 최고 관리자가 비밀번호를 잊거나 잠기면 위 2단계(임시 비밀번호 발급)와 3단계를 다시 한다.
