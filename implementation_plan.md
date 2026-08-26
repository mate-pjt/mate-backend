# MAT-150 회사 검색·소속 신청·초대·승인

status: approved
readiness: ready
active_track: MAT-150-company-membership
linear_issue: MAT-150
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@2b5b48c

## 목적

회사가 없는 가입 사용자는 기존 회사를 검색해 소속을 신청할 수 있고, 회사의 권한 보유자는 신청을 검토하거나 구성원을 초대할 수 있다. 승인 또는 초대 수락이 끝나면 기존 회사 종속 직급과 15개 leaf permission을 가진 활성 소속이 만들어진다.

이 작업은 MAT-144의 직급·권한 모델과 MAT-147의 회사 등록을 연결한다. 회사 합치기·이의제기·삭제는 MAT-145, 운영자 분쟁 처리는 MAT-146으로 남긴다.

## 사용자 흐름

### 기존 회사 검색과 소속 신청

1. 사용자가 회사명 2자 이상 또는 사업자등록번호 10자리로 회사를 찾는다.
2. 인증·미인증 회사를 모두 보여주되 inactive 회사와 내부 구성원 정보는 노출하지 않는다.
3. 사용자는 대표자 여부를 선택한다.
   - 대표자: 직급과 권한을 직접 고르지 않는다.
   - 일반 구성원: 기존 직급을 선택하거나 새 직급명을 제안한다.
4. 선택적으로 500자 이내 메시지를 작성하고 신청한다.
5. 승인 전에는 개인 계정으로 계속 사용하며, 신청을 취소할 수 있다.
6. 회사가 없으면 MAT-147 신규 회사 등록으로 이동한다.

### 소속 신청 검토

1. `COMPANY_MEMBERSHIP_REQUEST_REVIEW` 권한 보유자가 신청을 조회하고 승인 또는 거절한다.
2. 승인자는 신청 내용을 그대로 확정하는 것이 아니라 최종 직급, preset과 추가 권한을 정한다.
3. 기본 선택은 VIEWER 최소 권한이다.
4. 권한을 VIEWER보다 넓게 바꾸려면 `COMPANY_MEMBER_PERMISSION_MANAGE`, 신청 직급을 바꾸려면 `COMPANY_MEMBER_PROFILE_EDIT`가 추가로 필요하다.
5. 대표자 신청은 실제 ADMIN permission 전체를 가진 승인자만 승인할 수 있다. 그렇지 않으면 `대표자 승인 권한이 없습니다.`로 실패한다.
6. 대표자로 승인하면 대표자 system position과 ADMIN 전체 권한을 자동 적용한다. 회사에는 활성 대표자가 한 명만 존재할 수 있으며, 기존 대표자가 있으면 새 대표자 승인을 거절한다.
7. 거절 사유는 필수이며 300자 이내로 신청자에게 보여준다.

### 팀원 초대

1. `COMPANY_MEMBER_INVITE` 권한 보유자가 이메일, 대상 이름, 직급, preset, 추가 권한과 선택 메시지를 정한다.
2. 이미 가입한 이메일이면 계정 이름을 표시하고 수정하지 않는다. 미가입 이메일의 이름은 초대 표시용이며 가입 후 Google 이름이 계정 이름이 된다.
3. 일반 초대는 초대자의 권한 범위 안에서만 만들 수 있다. ADMIN 또는 대표자 초대는 ADMIN만 만들 수 있다.
4. 초대는 7일간 유효하다. 수정은 만료를 연장하지 않고, 재발송은 기존 링크를 폐기하고 새 링크와 새 7일을 만든다.
5. 수락 화면은 최신 초대 내용을 보여준다. 사용자가 본 뒤 초대가 바뀌었으면 stale 수락을 막고 새로고침을 요구한다.
6. 수락한 Google 계정의 마지막 확인 이메일이 초대 이메일과 일치할 때만 활성 소속을 만든다.
7. 초대 수락에는 두 번째 회사 승인이 없다.

## 제품 규칙

### 검색

- 회사명 검색은 trim 후 2자 이상 부분 일치다.
- 사업자등록번호 검색은 숫자 10자리 정확 일치다.
- 정렬 우선순위는 사업자번호 정확 일치, 회사명 정확 일치, 회사명 prefix, 회사명 contains다.
- 같은 점수에서는 인증 회사를 먼저 보여주고 안정적인 company ID 순서를 적용한다.
- 응답은 회사명, 사업자등록번호, 지역, 인증 상태만 포함한다.

### 신청과 초대 충돌

- 한 계정은 전체 회사 중 하나의 활성 소속만 가질 수 있다. 기존 DB unique invariant를 유지한다.
- 계정은 전체 회사 중 활성 소속 신청 하나만 가질 수 있다.
- 같은 회사·이메일에는 활성 초대 하나만 존재할 수 있다. 여러 회사가 같은 이메일을 초대하는 것은 허용한다.
- 같은 회사에 대기 신청이 있으면 초대를 만들지 않고 신청 검토로 안내한다.
- 같은 회사에 활성 초대가 있으면 신청을 만들지 않고 초대 확인으로 안내한다.
- 신청 승인 또는 초대 수락으로 소속이 활성화되면 같은 계정의 나머지 대기 신청과 초대를 같은 transaction에서 종료한다.
- 이미 활성 소속이 있으면 새 신청과 초대 수락을 거절한다.
- 취소·거절·만료된 신청 또는 초대는 새 요청을 막지 않는다.

### 권한과 직급

- 권한의 단일 원천은 기존 15개 leaf permission이다. 새 permission이나 별도 role 저장값을 추가하지 않는다.
- preset은 권한 선택 편의이며 저장·판단은 최종 leaf permission 집합으로 한다.
- 최종 권한은 승인자·초대자의 권한 부분집합이어야 한다.
- ADMIN preset은 실제 ADMIN 전체 권한과 동치이며 ADMIN만 부여할 수 있다.
- 일반 승인에서 새 직급명이 확정되면 그때 회사 종속 custom position을 생성하거나 같은 이름의 활성 직급을 재사용한다.
- 대표자는 직급 입력을 받지 않고 기존 representative system position을 사용한다.
- 회사에는 항상 ADMIN이 한 명 이상 존재해야 한다는 기존 불변식을 유지한다.

### 메시지와 알림

- 신청 메시지와 초대 메시지는 선택이며 500자 이내 plain text로 저장한다.
- 신청 거절 사유는 300자 이내 plain text로 저장한다.
- 신청 생성은 신청 검토 권한 보유자에게, 승인·거절은 신청자에게 in-app 알림 사실을 남긴다.
- 가입된 계정에 대한 초대는 in-app 알림도 남긴다.
- 초대 이메일은 알림 설정과 무관한 필수 transaction 메일이다.
- 이번 범위에서는 알림 사실을 저장하고 조회할 수 있는 최소 inbox 계약까지만 제공한다. 알림 설정과 완성된 알림 페이지는 별도 작업이다.

## HTTP 계약

기존 `CommonResponse<T>`, 인증 principal, no-store와 도메인 오류 규칙을 유지한다. 정확한 DTO·메서드 이름은 구현 단계에서 기존 package 관례에 맞추되 다음 resource 의미를 바꾸지 않는다.

### 가입 사용자

- 회사 검색: 이름 또는 사업자번호 query와 page/size를 받아 위 검색 순서로 반환한다.
- 내 대기 신청 조회: 신청 상태, 회사, 요청한 대표자·직급·메시지, 거절 사유를 반환한다.
- 소속 신청 생성·취소: optimistic state와 충돌 규칙을 적용한다.
- 초대 확인·수락·거절: raw token은 URL/요청에서만 받고 DB에는 digest만 저장한다. 수락은 expected version을 요구한다.

### 회사 권한 보유자

- 회사별 신청 목록과 상세를 조회한다.
- 신청 승인 request는 최종 대표자 여부, 직급 선택 또는 새 직급명, preset과 추가 권한, expected version을 받는다.
- 신청 거절 request는 사유와 expected version을 받는다.
- 회사별 초대 목록, 생성, 수정, 취소, 재발송을 제공한다.
- 초대 수정은 이메일을 바꿀 수 없으며 expected version을 요구한다.
- 팀원 목록은 활성 소속과 대기 초대를 한 화면에서 구분해 표시할 정보를 반환한다.
- permission definition과 position API는 MAT-144의 기존 endpoint를 그대로 재사용한다.

### 오류 의미

- 검색어 형식 오류
- 이미 활성 소속 또는 다른 활성 신청이 있음
- 같은 회사 신청·초대 충돌
- 신청·초대 없음, 종료됨, 만료됨 또는 stale version
- actor 권한 부족 또는 부여하려는 권한이 actor 범위를 초과함
- 대표자 승인 권한 부족
- 초대 이메일과 현재 Google 확인 이메일 불일치
- 유효하지 않거나 재발송으로 폐기된 초대 token
- 직급이 다른 회사 소속이거나 삭제됨
- 마지막 ADMIN 불변식 위반

## 데이터 계약

### 소속 신청

신청 row는 신청자, 대상 회사, 요청한 대표자 여부, 요청 직급 ID 또는 제안 직급명, 메시지, 상태, version과 생성·종료 시각을 보존한다. 승인·거절 시에는 결정자, 결정 시각, 거절 사유와 실제 적용한 대표자·직급·권한을 함께 보존해 요청값과 적용값을 구분한다.

부분 unique index로 계정별 PENDING 신청 하나를 보장한다.

### 초대

초대 row는 대상 회사, 정규화 이메일, 표시 이름, 대표자 여부, 최종 직급·권한, 메시지, token digest, 상태, version, 만료·발송·종료 시각을 보존한다. raw token은 저장하거나 로그에 남기지 않는다.

초대별 권한은 기존 membership permission과 같은 permission code 집합을 child row로 저장한다. 부분 unique index로 회사·이메일별 ACTIVE 초대 하나를 보장한다.

### Google 확인 이메일

`account_social_identities`에 Google이 마지막 인증에서 확인한 이메일과 확인 시각을 보존한다. 로그인 identity는 계속 provider subject로 식별하고 이메일을 로그인 key로 사용하지 않는다. `accounts.email`은 Mate 연락용 snapshot이므로 초대 수락 보안 판단에 사용하지 않는다.

### 알림과 메일 전달

in-app 알림은 대상 account, 사건 종류, 관련 resource ID, 생성·읽음 시각만 저장한다. 상세 개인정보와 자유 입력 메시지를 payload에 복제하지 않는다.

메일은 application outbound port로 요청하고 SMTP adapter가 전송한다. 회사 소속 활성화 transaction과 원격 SMTP 호출을 한 transaction에 묶지 않는다. 초대 row가 먼저 확정된 뒤 전달 상태를 기록하며, 실패 시 같은 초대·같은 delivery version을 중복 발송하지 않는 재시도 경계를 둔다.

## 책임 분리

- 검색 query는 공개 가능한 회사 필드와 검색·정렬·pagination만 담당한다.
- 신청 application은 입력과 상태 전이를 검증하고, 기존 authorization/preset/position 정책을 조합한다.
- 초대 application은 lifecycle, 이메일 binding, expiry와 resend/edit version을 담당한다.
- membership activation transaction은 account·company·request/invitation을 잠그고 소속·직급·권한 생성과 다른 대기 건 종료를 원자적으로 처리한다.
- 기존 `CompanyMembershipChangePolicy`와 preset registry는 권한 부분집합, ADMIN, 대표자 규칙의 단일 원천으로 재사용한다.
- persistence adapter는 SQL lock·unique 충돌·상태 비교만 담당하고 권한 정책을 재구현하지 않는다.
- notification/mail adapter는 전달만 담당하며 소속 승인 여부를 결정하지 않는다.
- web controller는 authenticated account를 command에 연결하고 HTTP mapping만 담당한다.

## 동시성·멱등성·보안

- 신청 승인과 취소, 초대 수정·재발송·수락은 row lock과 expected version으로 경쟁을 직렬화한다.
- membership activation은 account를 잠근 뒤 활성 소속을 다시 확인하고 DB unique index를 최종 방어선으로 둔다.
- 동일 요청 재전송은 이미 끝난 결과를 안전하게 반환하거나 명확한 종료 상태로 거절하며 중복 membership을 만들지 않는다.
- invitation token은 충분한 난수로 만들고 digest 비교, 7일 만료, cancel/resend invalidation을 적용한다.
- Google 확인 이메일은 lowercase canonical 비교를 사용한다. 연락용 이메일은 보안 근거가 아니다.
- 회사 검색으로 구성원 수, 직급, 연락처, 권한이나 미가입 초대 대상 정보를 유추할 수 없게 한다.
- 자유 입력은 로그에 남기지 않고 출력 시 HTML로 해석하지 않는다.
- SMTP 호출은 DB lock을 가진 채 수행하지 않는다.

## 호환성·rollback

- 기존 company, membership, position, permission API와 15개 permission catalog를 변경하지 않는다.
- migration은 신규 table·column·index만 추가하는 expand 방식이다.
- 신규 flow를 중지해도 기존 활성 membership과 MAT-147 회사 등록은 계속 동작한다.
- rollback은 신규 endpoint와 worker를 중지하고 신규 대기 row를 보존한 채 forward fix한다. 이미 생성된 정상 membership을 삭제하지 않는다.

## 제외 범위

- 회사 간 합치기, 7일 삭제 유예, 이의제기: MAT-145
- 운영자 분쟁 처리: MAT-146
- 대표자 해제·기존 구성원 승격 승인 workflow
- 알림 수신 설정, 알림 채널 추천, 완성된 알림 페이지
- 네이버 로그인
- mate-frontend 수정

## Coding steps

### `mat150-step1-search-and-application`

회사 검색과 신청 생성·내 신청 조회·취소를 하나의 사용 가능한 흐름으로 완성한다. 계정별 단일 PENDING 신청, 같은 회사 초대 충돌, 기존 직급 선택과 새 직급 제안, 대표자 입력 불변식을 focused application/persistence/controller test로 검증한다.

### `mat150-step2-review-and-activation`

회사 신청 목록·상세·승인·거절과 membership activation transaction을 완성한다. VIEWER 기본 선택, 추가 permission 권한 검사, 대표자 ADMIN 제한, 최종 직급 생성/재사용, 다른 pending 종료와 요청값/적용값 audit을 검증한다.

### `mat150-step3-invitation-lifecycle`

초대 생성·조회·수정·취소·재발송·수락·거절을 완성한다. Google 확인 이메일 보존과 binding, token digest, 7일 expiry, stale version, permission subset, 대표자/ADMIN 제한, 이메일 전달 경계를 focused test로 검증한다.

### `mat150-step4-team-query-and-notifications`

활성 팀원·대기 초대 query와 최소 in-app inbox를 연결하고 전체 MAT-150 HTTP 계약을 닫는다. 중복/경쟁 시나리오, 개인정보 비노출, 기존 MAT-144·147 회귀를 focused integration test로 검증한다.

각 step은 시작 전에 정확한 변경 경계와 focused validation을 제시하고 승인을 받은 뒤 구현한다. step에서는 관련 focused test만 수행하고, 전체 Backend `clean build jacocoTestCoverageVerification`, ktlint와 전체 회귀는 마지막 inspect workflow에서 한 번 수행한다.

## PR slice

- Backend: MAT-150 하나의 PR에서 위 네 coding step을 순서대로 완성한다. 각 step은 독립 검증 가능하지만 중간 schema를 별도로 배포하지 않으므로 PR은 하나다.
- mate-web-reference: Backend 계약을 소비하는 별도 Linear child와 별도 PR로 진행한다. 기존 회사 찾기와 팀원 preview를 실제 API 흐름으로 바꾸되 mate-frontend는 수정하지 않는다.

## 완료 기준

- 검색, 신청, 검토, 초대와 수락을 실제 HTTP로 수행할 수 있다.
- 대표자·ADMIN·권한 부분집합·활성 소속 1개·마지막 ADMIN 불변식이 경쟁 요청에서도 깨지지 않는다.
- Mailpit에서 초대 메일 링크를 확인하고 실제 Google 확인 이메일 계정만 수락할 수 있다.
- mate-web-reference에서 회사 찾기 → 신청 → 회사 검토, 초대 → 수락, 팀원 목록 갱신을 E2E로 검증한다.
- Backend inspect workflow와 핵심 로직/처리 흐름/ELI5 설명을 제공한다.
- mate-frontend diff는 없다.
