# MAT-165 현재 회사 세부 권한 조회

status: approved
readiness: ready
active_track: MAT-165-current-company-effective-permissions
linear_issue: MAT-165
repository: mate-backend
parent_issue: MAT-161
baseline: origin/main@b82d27b

## 목적

현재 로그인 사용자가 선택한 회사에서 실제로 행사할 수 있는 leaf permission 목록을 조회해, 테스트 프론트가 role 이름을 추측하지 않고 메뉴와 버튼을 정확히 표시하게 한다.

## 제외 범위

- 권한 변경, 초대, 승인, 역할 preset 재계산
- 다른 구성원의 권한 조회
- DB schema, migration, 저장 권한 변경
- 알림·설정·구독 기능
- `mate-frontend` 및 다른 repository 변경

## API 계약

- `GET /api/v1/companies/{companyId}/memberships/me`
- 인증된 본인 계정과 path의 companyId를 사용하며 request body는 없다.
- 응답은 `membershipId`, `companyId`, `permissionCodes`만 반환한다.
- permissionCodes는 `CompanyPermission`의 안정된 enum 순서로 반환한다.
- 성공 응답은 기존 `CommonResponse<T>`와 `Cache-Control: no-store` 계약을 따른다.

## 권한 계약

- 활성 계정과 그 계정의 단일 활성 membership을 조회하고, membership의 회사가 path 회사와 같은지 확인한다.
- 응답의 원천은 membership에 저장된 leaf permission이다.
- 회사 합치기 상태가 `READ_ONLY_MEMBER`이면 `CompanyMergeAccessPolicy`가 허용하는 권한만 응답한다.
- 이 endpoint는 본인의 유효 권한을 확인하는 bootstrap 계약이므로 별도 leaf permission을 요구하지 않는다.
- 다른 회사 ID, 비활성 계정, 활성 membership 부재는 기존 authorization 오류 계약으로 거절한다.

## 책임과 의존 방향

- web adapter는 principal과 companyId를 받아 application result를 response DTO로 변환한다.
- application input port는 본인 권한 조회 query/result 계약만 소유한다.
- `CompanyAuthorizationService`는 기존 활성 계정·소속 검증과 합치기 접근 정책을 재사용해 effective permission을 계산한다.
- controller나 테스트 프론트는 role/preset으로 권한을 추론하지 않는다.
- persistence adapter와 domain enum은 변경하지 않는다.

## 실패·보안·동시성

- 본인 회사가 아닌 path로 권한 존재 여부를 탐색할 수 없도록 기존 forbidden 계약을 사용한다.
- 다른 구성원의 식별자나 권한은 반환하지 않는다.
- 읽기 전용 조회이므로 transaction, retry, idempotency 처리를 추가하지 않는다.
- 합치기 상태와 permission snapshot을 같은 application 호출에서 읽으며, 다음 mutation은 각 command에서 권한을 다시 검증하므로 이 응답을 authorization 증명으로 사용하지 않는다.
- secret, token, 개인정보는 응답과 로그에 추가하지 않는다.

## Coding step

### Step 1 — `mat165-my-effective-permissions`

- 본인의 현재 회사 effective permission query/result를 application port에 추가한다.
- 기존 authorization service에서 활성 계정·소속·합치기 정책을 재사용해 결과를 만든다.
- 회사 membership의 `me` endpoint와 최소 response DTO를 연결한다.
- 정상 상태, 합치기 read-only 필터, 다른 회사, 비활성 계정·소속, HTTP·OpenAPI 계약을 focused test로 고정한다.

이 PR slice는 하나의 작은 bootstrap 조회 계약이므로 계층별 불완전 step으로 나누지 않는다.

## Focused validation

```bash
.agents/bin/gradle-safe test --tests '*CompanyAuthorizationServiceTest' --tests '*CompanyMembershipControllerTest'
.agents/bin/gradle-safe test --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

전체 clean build, 전체 test, ktlint와 JaCoCo는 inspect workflow에서 한 번 수행한다.

## Rollback

- 신규 input port/result, endpoint/response와 authorization 조회 메서드를 제거하면 기존 권한 검사와 저장 데이터는 그대로 유지된다.
- migration과 데이터 변경이 없어 DB rollback이 없다.

## 승인

- MAT-161 진행 승인과 함께, 테스트 프론트가 role을 추측하지 않도록 현재 회사의 실제 leaf permission을 제공하는 최소 Backend child slice는 2026-08-28 사용자 승인을 받았다.
