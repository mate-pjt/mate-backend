# MAT-144 회사 권한·직급 기반 모델

status: approved
readiness: ready
active_track: MAT-144-company-permission-model
linear_issue: MAT-144
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@88df19b

## 목적

회사의 `ADMIN/AGENT/VIEWER` 역할 임계값을 실제 권한 원천으로 사용하던 구조를, 구성원별 leaf permission 집합이 권한의 유일한 원천인 구조로 전환한다. `CompanyRole`은 저장하지 않고 현재 permission 집합에서 계산하는 표시 등급으로만 유지한다.

동시에 자유 문자열 `job_title`을 회사별 position ID로 구조화하고, 삭제할 수 없는 회사별 `대표자` system position과 구성원별 permission을 원자적으로 결합할 기반을 만든다. 기존 회사 profile·인증 서류의 ADMIN 검사를 leaf authorization으로 교체해 DB 권한 변경이 다음 서버 요청부터 즉시 반영되게 한다.

이 PR은 MAT-145, MAT-147, MAT-150이 사용할 독립 Backend foundation이다. 고정 permission 정의 조회와 position 관리 HTTP 계약까지 완성하지만, 팀원 초대·목록·편집 및 대표자/동급 관리자 승인 요청·알림 workflow 자체는 만들지 않는다.

## 제외 범위

- 직원 초대, 소속 신청, 구성원 목록·상세, 팀원 permission·position 변경 HTTP API
- 대표자 지정·해제, 다른 구성원의 ADMIN 승격, self-demotion HTTP API
- 동급 관리자/대표자 변경 요청, 대상자 승인, 알림, 만료·재시도 workflow
- 회사 합치기, 합치기 승인·거절, 이의제기 실제 workflow
- 범용 membership 감사 이력, 실패한 권한 시도나 HTTP payload 저장
- 추천 전용 permission, 희망 공고 설정 authorization 재설계, 부서 permission 및 `department` 대체 모델
- Account 이름, Google 이메일, 생년월일, 휴대폰 등 개인 계정 정보 편집
- mate-frontend, mate-web-reference 변경

## 도메인 개념과 불변식

### Permission category와 leaf

- `CompanyPermissionCategory`는 화면 표시를 위한 1단계 그룹이다. category 안에 leaf permission만 존재하며 하위 그룹은 만들지 않는다.
- `CompanyPermission` leaf code가 authorization과 DB 저장의 유일한 단위다. category code, 한글 표시명, 설명, 표시 순서는 Backend registry가 소유하고 DB에는 저장하지 않는다.
- leaf code는 외부·DB 계약이므로 의미를 바꾸거나 rename하지 않는다. 폐기할 때도 기존 row를 읽을 forward policy 없이 즉시 삭제하지 않는다.
- 저장 permission 집합에는 알려지지 않은 code, 중복 code, VIEWER 최소 permission이 빠진 집합을 허용하지 않는다.
- category나 preset은 권한이 아니며 authorization 입력으로 사용할 수 없다.

### 1차 registry

| category code | 표시 category | leaf code | 표시 permission |
| --- | --- | --- | --- |
| `COMPANY_INFORMATION` | 회사 정보 | `COMPANY_INFORMATION_VIEW` | 회사 정보 조회 |
| `COMPANY_INFORMATION` | 회사 정보 | `COMPANY_INFORMATION_EDIT` | 회사 정보 수정 |
| `COMPANY_INFORMATION` | 회사 정보 | `COMPANY_INFORMATION_REFRESH_REQUEST` | 회사 정보 최신화 요청 |
| `COMPANY_INFORMATION` | 회사 정보 | `COMPANY_INFORMATION_CHANGE_REVIEW` | 수집된 변경사항 반영·거절 |
| `COMPANY_INFORMATION` | 회사 정보 | `COMPANY_VERIFICATION_DOCUMENT_MANAGE` | 회사 인증 서류 제출·교체 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBER_LIST_VIEW` | 구성원 목록 조회 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBER_INVITE` | 직원 초대 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBERSHIP_REQUEST_REVIEW` | 소속 신청 승인·거절 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBER_PROFILE_EDIT` | 팀원 정보 편집 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBER_PERMISSION_MANAGE` | 팀원 권한 변경 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_MEMBER_REMOVE` | 팀원 내보내기 |
| `MEMBER_MANAGEMENT` | 직원 관리 | `COMPANY_POSITION_MANAGE` | 직급 생성·이름 변경·삭제 |
| `COMPANY_VERIFICATION_AND_MERGE` | 회사 인증·합치기 | `COMPANY_MERGE_REQUEST` | 회사 합치기 신청 |
| `COMPANY_VERIFICATION_AND_MERGE` | 회사 인증·합치기 | `COMPANY_MERGE_REVIEW` | 회사 합치기 승인·거절 |
| `COMPANY_VERIFICATION_AND_MERGE` | 회사 인증·합치기 | `COMPANY_APPEAL_SUBMIT` | 이의제기 제출 |

추천·희망 공고 설정은 이 registry와 기존 leaf의 의미에 포함하지 않는다. 기존 희망 공고 금액대 기능은 full permission 집합을 확인하는 격리된 compatibility gate로 현재 ADMIN-only 동작을 유지하고, 추천 authorization 자체는 별도 후속 slice에서 결정한다.

### 고정 preset과 계산 등급

Preset은 사용자가 permission 선택을 시작할 때 사용하는 Backend 고정 템플릿이며 DB row로 저장하지 않는다.

| preset | permission 집합 |
| --- | --- |
| `VIEWER` | `COMPANY_INFORMATION_VIEW`, `COMPANY_MEMBER_LIST_VIEW` |
| `AGENT` | VIEWER 전부 + `COMPANY_INFORMATION_EDIT`, `COMPANY_INFORMATION_REFRESH_REQUEST`, `COMPANY_INFORMATION_CHANGE_REVIEW` |
| `ADMIN` | 현재 registry의 모든 leaf |

- 모든 유효 membership permission 집합은 VIEWER 최소 집합을 포함한다.
- 표시 등급은 `모든 현재 leaf 포함 -> ADMIN`, 그 외 `AGENT 최소 집합 포함 -> AGENT`, 나머지 `VIEWER` 순서로 계산한다.
- 최소 집합 외 permission을 추가해도 위 threshold에 도달하지 않으면 기존 표시 등급을 유지한다.
- `CompanyRole.includes`와 role 기반 authorization은 제거한다. `CompanyRole`은 계산 결과와 기존 HTTP 호환 응답에서만 사용한다.
- ADMIN preset은 하드코딩한 별도 목록이 아니라 registry의 전체 leaf에서 계산해 새 leaf 누락을 막는다. VIEWER·AGENT 최소 집합은 의도적인 명시 목록으로 유지한다.

### 새 leaf 도입 시 기존 ADMIN 보존 정책

새 leaf를 추가하는 모든 후속 migration은 다음 순서를 한 계약으로 지킨다.

1. migration 안에서 추가 전 registry의 모든 leaf를 보유한 membership ID를 기존 ADMIN snapshot으로 판별한다.
2. DB permission code constraint를 새 code까지 확장한다.
3. snapshot membership과 모든 대표자 membership에 새 leaf row를 멱등 insert한다.
4. 그 후 새 registry code를 사용하는 application을 기동한다.

이 순서를 migration test로 고정한다. 단순히 enum에 leaf를 추가해 기존 ADMIN이 AGENT로 계산되거나 대표자가 full permission을 잃는 변경은 허용하지 않는다.

### Position

- `CompanyPosition`은 반드시 하나의 company에 속하며 membership은 문자열 대신 `positionId`를 참조한다.
- custom position 이름은 trim 후 1~30자, 제어 문자 없음, 같은 회사의 active position 이름과 정확히 일치하면 중복으로 거부한다.
- custom position rename은 같은 position ID를 참조하는 active/ended membership 모두에 즉시 같은 표시명으로 반영된다. 과거 이름 version 이력은 이번 범위에서 저장하지 않는다.
- custom position은 active membership 참조가 0명일 때만 soft delete할 수 있다. 삭제 후 선택 목록에서는 빠지지만 ended membership 등 기존 FK와 이름은 보존한다.
- partial unique 규칙으로 soft delete된 이름과 같은 custom position을 새 ID로 다시 생성할 수 있다.
- 각 company에는 이름이 `대표자`인 `REPRESENTATIVE` system position이 정확히 하나 존재한다. 생성·rename·delete API 대상이 아니며 공동대표가 같은 position ID를 참조할 수 있다.
- `대표자`는 예약 이름이다. 새 custom position에는 사용할 수 없다.

### Membership, 대표자와 structural action

- `CompanyMembership`은 account/company/status/lifecycle, company-scoped `positionId`, permission set을 소유하고 `role`은 계산한다.
- 대표자 position을 참조하는 active membership은 항상 현재 모든 leaf를 보유해 계산 ADMIN이어야 한다. 대표자 permission 일부만 변경하는 mutation은 거부한다.
- 대표자 지정은 position을 대표자로 바꾸고 permission을 전체 leaf로 교체하는 한 transaction이다.
- 대표자 해제는 새 active custom `positionId`와 새 permission 전체 집합을 같은 command에 요구한다. 대표자 지정 전 permission을 자동 복원하지 않는다.
- 대표자 지정·해제, 타인을 ADMIN으로 승격, ADMIN/대표자 간 변경 요청은 leaf로 위임할 수 없는 structural action이다. 현재 계산 ADMIN만 시작할 수 있고 대표자에게 숨은 super-admin 권한은 없다.
- 인증된 신규 회사 등록은 별도 bootstrap 경계다. 등록 확인에서 사용자가 대표자 여부를 명시하고, 대표자면 system position, 아니면 요청한 custom position을 사용하지만 두 경우 모두 최초 membership은 full permission ADMIN으로 생성해 active ADMIN 최소 1명을 보장한다.
- normal permission change는 자기 자신을 대상으로 할 수 없다. 별도 self-demotion 정책은 허용하되, 결과가 ADMIN이 아니면 같은 company에 다른 active ADMIN이 최소 한 명 있어야 한다.
- 다른 구성원에게 부여할 최종 permission은 actor가 현재 가진 permission의 부분집합이어야 한다. ADMIN 생성은 계산 ADMIN만 수행할 수 있다.
- permission 변경 직전과 적용 후 모두 active ADMIN이 최소 한 명인지 같은 company lock 안에서 재검증한다.

### 변경 가능 등급 정책

MAT-144는 실제 approval row나 알림을 만들지 않고, 순수 domain policy가 변경을 `DIRECT`, `TARGET_APPROVAL_REQUIRED`, `FORBIDDEN`으로 분류하게 한다. MAT-150은 이 결과를 사용해 요청을 만들고 target 본인의 승인 완료 후 같은 원자적 적용 경계를 호출한다.

- permission 변경: 현재 target 등급이 actor보다 낮으면 direct 후보, 같으면 target approval 필요, 높으면 금지한다. grant-subset, ADMIN 생성, 대표자, last-admin 규칙은 등급 판정과 별도로 모두 통과해야 한다.
- team info 편집은 permission과 분리하고 position 등 company-scoped 정보만 대상으로 한다. Agent는 Agent/Viewer, Viewer는 Viewer, Admin은 Agent/Viewer를 direct 편집할 수 있다.
- Admin 또는 대표자 target의 company-scoped 정보 변경은 target approval이 필요하다. 다른 Admin이나 대표자가 대신 승인할 수 없다.
- Account 개인 정보는 이 policy와 command에 필드 자체를 제공하지 않는다.
- 대표자 지정·해제를 다른 사람이 요청하는 경우 대상자가 승인해야 하며, 실제 request/notification/acceptance lifecycle은 MAT-150 범위다.

| mutation | 시작 자격 | 추가 정책 |
| --- | --- | --- |
| 다른 구성원 permission 변경 | `COMPANY_MEMBER_PERMISSION_MANAGE` | 최종 grant subset, 등급, ADMIN 생성, 대표자, last-admin 검사 |
| 다른 구성원 position 변경 | `COMPANY_MEMBER_PROFILE_EDIT` | company-scoped position만 허용하고 등급별 direct/approval 분류 |
| 다른 구성원 내보내기 | `COMPANY_MEMBER_REMOVE` | permission 변경과 같은 target 등급/approval 및 last-admin 검사 |
| 자기 소속 탈퇴·self-demotion | 별도 self flow | 일반 관리 leaf를 자기 자신에게 쓰지 않고 last-admin 검사 |
| 대표자 지정·해제, ADMIN 승격 | 계산 ADMIN structural action | 위 leaf로 위임하지 않고 target approval 필요 여부를 별도 분류 |

## DB 계약과 migration

### Expand migration

첫 migration은 기존 binary가 읽는 column을 잠시 유지한 채 새 구조를 만들고 데이터를 backfill한다.

`company_positions`

- `id BIGSERIAL` PK
- `company_id BIGINT NOT NULL`, company FK `ON DELETE RESTRICT`
- `type VARCHAR` = `CUSTOM | REPRESENTATIVE`
- `name VARCHAR(30) NOT NULL`
- `version BIGINT NOT NULL DEFAULT 1`, `created_at`, `updated_at`, nullable `deleted_at`
- `(id, company_id)` unique key를 두고 membership의 복합 FK가 다른 회사 position 참조를 DB에서도 차단한다.
- 회사별 active exact name partial unique index, 회사별 REPRESENTATIVE system position partial unique index, active selection index를 둔다.
- CHECK로 trim/nonblank/control-character/name 길이와 `REPRESENTATIVE -> name='대표자' and deleted_at IS NULL` lifecycle을 고정한다.

`company_membership_permissions`

- `membership_id BIGINT NOT NULL`, `permission_code VARCHAR NOT NULL`, `created_at TIMESTAMPTZ NOT NULL`
- PK `(membership_id, permission_code)`, membership FK `ON DELETE RESTRICT`
- 현재 leaf allowlist CHECK와 permission별 authorization lookup index를 둔다.
- active/ended membership 모두 당시 최종 permission 집합을 보존하되 authorization query는 active membership만 인정한다.

`company_memberships`

- nullable `position_id`를 먼저 추가하고 `(position_id, company_id) -> company_positions(id, company_id)` 복합 FK를 연결한다.
- backfill 완료 후 `position_id NOT NULL`로 전환한다.
- `version BIGINT NOT NULL DEFAULT 1`을 추가한다. permission·position·lifecycle mutation은 잠긴 current version이 command의 `expectedVersion`과 같을 때만 적용하고 성공 시 1 증가시킨다.

### 기존 데이터 backfill

1. 삭제된 company를 포함해 모든 company에 `대표자` system position을 한 개씩 만든다.
2. 기존 `job_title`은 trim한 exact 이름을 company별로 deduplicate해 custom position으로 만든다. null/blank는 legacy backfill 전용 회사별 `직급 미지정` custom position으로 매핑한다.
3. 기존 `job_title='대표자'`이면서 `role=ADMIN`인 membership만 system 대표자 position에 매핑한다. 같은 title의 non-ADMIN이 있으면 permission을 암묵 승격하지 않고 migration을 중단해 데이터를 먼저 정리한다. ADMIN이라는 이유만으로 대표자로 추론하지 않는다.
4. 기존 role을 permission으로 backfill한다: VIEWER는 VIEWER preset, AGENT는 AGENT preset, ADMIN은 현재 모든 leaf다. active/ended row 모두 같은 규칙으로 변환한다.
5. 기존 constraint를 우회한 알 수 없는 role, 제어 문자가 든 position 이름, 유효한 position으로 정규화할 수 없는 row, permission 최소 집합이 불완전한 결과는 migration에서 fail-fast한다.
6. `department` 값은 승인된 제품 범위에 대응 개념이 없으므로 이동·보존용 table을 만들지 않는다.

새 회사 등록 확인 request는 `representative: Boolean`과 조건부 `positionName`을 받는다. `representative=true`면 `positionName` 없이 회사의 대표자 system position과 full ADMIN permission을 최초 membership에 부여한다. `representative=false`면 1~30자의 non-reserved `positionName`이 필수이며 그 이름의 custom position을 생성·배정하고 full ADMIN permission을 부여한다. `직급 미지정`은 legacy backfill에만 사용하고 신규 등록 fallback으로 사용하지 않는다. company, system position, 조건부 custom position, 최초 membership과 모든 permission row는 기존 registration transaction 안에서 함께 commit하며 어느 선택이든 active ADMIN 최소 1명을 만족한다.

### Contract migration

모든 production read/write와 raw authorization predicate를 새 구조로 전환한 후 같은 PR의 후속 migration에서 다음 legacy schema를 제거한다.

- `company_memberships.role`과 role CHECK/index
- `company_memberships.job_title`
- `company_memberships.department`

최종 jOOQ schema에는 position FK와 permission table만 남긴다. migration test는 V78 snapshot의 VIEWER/AGENT/ADMIN, null/중복 job title, explicit 대표자, ended membership을 V79/V80 최종 schema까지 올려 권한·position·role 계산과 legacy column 부재를 검증한다.

## Transaction·동시성·실패 경계

- membership permission/position/representative/lifecycle mutation과 position create/rename/delete는 항상 `companies` row `FOR UPDATE`를 첫 aggregate lock으로 사용한다.
- target hint를 먼저 읽어 company ID를 찾은 경우 company lock 후 target membership/position을 다시 읽고 company·active·expectedVersion 조건을 재검증한다.
- 여러 membership을 잠글 때는 ID 오름차순을 사용한다. company lock 뒤 membership/position lock 순서를 고정해 self-demotion, 동시 강등, 동시 position 삭제·배정의 deadlock을 피한다.
- permission 교체는 기존 row 삭제와 검증된 최종 set batch insert, membership version 증가, last-admin 재검증을 한 transaction에서 수행한다. 외부 호출은 없다.
- 두 ADMIN을 동시에 강등·탈퇴·제거해도 company lock으로 직렬화하여 둘 중 하나만 마지막 ADMIN을 제거할 수 있게 한다.
- representative 지정/해제는 position과 full/new permission을 원자적으로 갱신한다. 일부만 반영된 대표자나 permission 없는 대표자는 commit될 수 없다.
- position 삭제는 company lock 아래 active membership 참조 수를 확인하고 soft delete한다. position 배정도 같은 lock 아래 active/non-system 정책을 재확인하므로 count-check 뒤 배정되는 TOCTOU를 막는다.
- active duplicate position 이름은 사전 검사와 partial unique constraint를 함께 사용하고 constraint race를 안정적인 domain conflict로 변환한다.
- authorization read는 lock 없이 active membership+permission을 한 DB snapshot에서 읽는다. JWT에 role/permission이 없으므로 commit된 변경은 다음 요청의 DB authorization에서 즉시 반영된다.
- 멱등인 동일 position rename이나 동일 permission set 적용은 현재 결과를 반환할 수 있지만, stale target/version, ended membership, approval 없는 동일 등급 변경은 성공으로 축약하지 않는다.

## 책임과 의존 방향

### Domain

- company membership 영역이 permission registry, category, preset, permission set validation, role resolver, position name/type, membership hierarchy와 change classification policy를 소유한다.
- domain은 Spring, HTTP DTO, jOOQ record를 알지 않는다.
- 구조 action과 일반 leaf authorization을 분리해 `ADMIN` 표시 등급을 임의 leaf처럼 전달하지 못하게 한다.

### Application

- 기존 `CompanyMembershipQueryUseCase.requireRole`을 `CompanyAuthorizationUseCase.requirePermission(accountId, companyId, leaf)` 경계로 교체한다. 이 경계가 active Account, active membership, path company 일치, leaf 보유를 한 번에 검증하고 최소 membership context를 반환한다.
- 추천 설정의 현행 ADMIN-only 동작만 `requireFullPermissionSet(accountId, companyId)` 같은 좁은 compatibility 경계로 유지한다. 이는 stored/display role을 authorization 원천으로 사용하지 않고 현재 전체 leaf 보유 여부만 확인하며 다른 capability가 재사용하지 않는다.
- membership mutation service는 domain policy 분류, actor/target permission snapshot, grant subset, representative, last-admin을 조율하고 persistence transaction port에 검증된 최종 state만 전달한다.
- position query/command use case는 목록·생성·rename·soft delete만 담당한다. 팀원에게 position을 배정하는 web use case는 MAT-150까지 노출하지 않는다.
- permission definition query use case는 code registry에서 category와 preset을 읽기 전용 result로 변환한다.
- 기존 auth/session application result는 DB permission set에서 계산한 `CompanyRole`만 전달한다.

### Output port와 persistence adapter

- membership persistence는 active membership과 permission set을 N+1 없이 함께 읽고, company lock·target lock·permission replace·admin count를 제공한다.
- position persistence는 company-scoped active list, exact-name conflict, active reference count, soft delete를 담당한다.
- jOOQ records와 generated table은 adapter 밖으로 노출하지 않는다.
- company registration persistence는 company, 대표자 system position, 대표자가 아닐 때의 custom position, 최초 membership, full permission rows와 기존 registration 결과를 하나의 transaction으로 저장한다.
- DB mutation query 안에 기존 role predicate가 있어 race를 막는 회사 인증 서류·사업자 검증 adapter는 role 비교를 permission `EXISTS` predicate로 직접 교체한다. application 사전 검사만 추가하고 atomic predicate를 제거하지 않는다.

### Input web adapter

- controller는 access principal, path/query/body validation, command 변환과 `CommonResponse<T>`만 담당한다.
- permission code나 position policy를 controller에서 재구현하지 않는다.
- OpenAPI는 계산 role과 실제 permission의 의미를 구분하고, position system/custom 및 soft-delete 실패를 문서화한다.

## 기존 authorization 전환·보존표

현재 role threshold 중 합의된 company capability는 leaf로 전환하고 `membership.role`, raw `role='ADMIN'` authorization 잔존을 검색으로 차단한다. 추천 설정은 leaf에 연결하지 않고 full permission 집합 기반의 격리된 호환 검사로 현재 동작만 보존한다.

| 기존 경계 | 새 leaf/정책 |
| --- | --- |
| 건설역량·공공인증·조달실적 profile 조회 3개 service | `COMPANY_INFORMATION_VIEW` |
| company 수기 인증·역량 수정 2개 service | `COMPANY_INFORMATION_EDIT` |
| profile enrichment 생성·상태 조회 service | `COMPANY_INFORMATION_REFRESH_REQUEST` |
| 수집 변경 proposal 조회·결정 2개 service | `COMPANY_INFORMATION_CHANGE_REVIEW` |
| 희망 공고 금액대 조회/수정 service | 신규 leaf 연결 없음; full permission compatibility gate로 현행 ADMIN-only 조회·수정 유지 |
| 회사 귀속 인증 문서 제출·교체·삭제·처리·원본 접근 | `COMPANY_VERIFICATION_DOCUMENT_MANAGE`; 회사 귀속 뒤 current uploader도 leaf를 우회하지 못함 |
| 사업자 검증 document transition의 ADMIN 우회 | `COMPANY_VERIFICATION_DOCUMENT_MANAGE`; 미귀속 owner 규칙 유지 |
| membership remove/permission/leave와 last-admin | 계산 등급+해당 leaf+구조 정책, company lock 아래 계산 ADMIN count |

회사 인증 전 `company_id IS NULL`인 문서의 owner 접근은 company permission 대상이 아니므로 기존 owner 규칙을 유지한다. 회사 귀속 후에는 기존 uploader 여부와 무관하게 동일 회사 active membership과 필요한 leaf를 검증하되, unauthorized/cross-company 식별자는 기존처럼 not-found/forbidden 공개 계약을 유지한다.

## HTTP API 계약

### 인증된 회사 등록 확인: 변경

```http
POST /api/v1/company-registrations
```

- 기존 회사 profile·proposal·희망 공고 입력에 `representative: Boolean`, `positionName: String?`을 추가한다.
- `representative=true`면 `positionName`은 null이어야 하며 대표자 system position을 사용한다.
- `representative=false`면 normalized 1~30자 `positionName`이 필수이고 예약 이름 `대표자`를 거부하며 해당 회사의 최초 custom position으로 만든다. UI의 직접 입력과 선택은 모두 이 한 normalized 이름 계약으로 전달한다.
- 두 경우 모두 permission은 request에서 받지 않고 Backend의 현재 ADMIN preset 전체를 저장한다.
- 대표자 여부와 normalized position 이름을 registration idempotency digest에 포함해 같은 key로 다른 선택을 재시도하면 기존 idempotency conflict로 거부한다.
- 201 `CompanyRegistrationResponse`의 기존 `companyId`, `membershipId`, `role=ADMIN`, `documentStatus`를 유지하고 `positionId`, `positionName`, `representative`를 additive하게 반환한다.
- Account 이름과 공식 문서의 대표자명을 문자열 비교해 대표자 여부를 추론하지 않는다. 사용자가 확인 단계에서 고른 값만 bootstrap membership의 근거로 사용한다.

### Permission definition 조회: 포함

```http
GET /api/v1/company-permission-definitions
```

- access token이 있는 Account가 회사 소속 유무와 무관하게 조회할 수 있는 bounded static definition이다.
- `CommonResponse<CompanyPermissionDefinitionResponse>`로 `catalogVersion`, 순서가 고정된 `categories[{code,name,permissions[{code,name,description}]}]`, `presets[{role,permissionCodes}]`를 반환한다.
- ADMIN preset의 `permissionCodes`는 항상 응답 시점 전체 registry이며, category는 1단계만 제공한다.
- pagination, company ID, DB 조회, mutation endpoint는 없다.
- 성공 200, 인증 실패는 기존 authentication 오류 계약을 사용한다.

### Position 목록·관리: 포함

```http
GET    /api/v1/companies/{companyId}/positions
POST   /api/v1/companies/{companyId}/positions
PATCH  /api/v1/companies/{companyId}/positions/{positionId}
DELETE /api/v1/companies/{companyId}/positions/{positionId}?expectedVersion={version}
```

- GET은 `COMPANY_MEMBER_LIST_VIEW`를 요구하고 active custom position과 대표자 system position을 안정적인 system/name/id 순서로 반환한다. bounded company 목록이므로 pagination하지 않는다.
- POST/PATCH/DELETE는 `COMPANY_POSITION_MANAGE`를 요구한다.
- POST request는 `{name}`만 받고 custom position을 생성해 201과 `CommonResponse<CompanyPositionResponse>`를 반환한다.
- PATCH request는 `{name, expectedVersion}`을 받고 200과 갱신 position을 반환한다. current version과 이름이 모두 같을 때만 idempotent current result를 반환한다.
- DELETE는 required `expectedVersion`과 active 참조 0명을 company lock 안에서 확인한 뒤 soft delete하고 200과 `{positionId, version, deletedAt}` 결과를 `CommonResponse`로 반환한다.
- position response는 `id`, `name`, `type`, `system`, `version`, `createdAt`, `updatedAt`만 제공하며 account 개인 정보나 permission을 포함하지 않는다.
- 대표자 system position은 GET에 보이지만 POST로 만들 수 없고 PATCH/DELETE하면 stable conflict다.
- cross-company/soft-deleted position ID는 같은 not-found로 축약한다. company 자체 soft delete는 기존 `COMPANY_NOT_FOUND`를 사용한다.

### Membership 변경 API: 제외

MAT-144에서는 permission/position 변경 transaction과 policy를 application/domain 경계로 검증하지만 이를 HTTP로 공개하지 않는다. MAT-150이 팀원 resource, approval request 식별자, notification과 target acceptance를 설계할 때 이 경계를 호출한다. approval 증거 없이 호출할 수 있는 bypass controller나 임시 internal endpoint를 만들지 않는다.

## 기존 인증 응답 호환

- `AuthenticationResponse.companyContext.role`의 field와 `ADMIN|AGENT|VIEWER` 문자열은 유지한다.
- login, OAuth session completion, refresh가 active membership permission set을 읽고 role resolver로 계산한 값을 넣는다.
- access JWT claim에는 현재처럼 account/session 식별자만 두고 company role/permission을 추가하지 않는다.
- permission code 목록은 기존 auth response에 추가하지 않는다. 권한 정의는 새 definition endpoint, 구성원 실제 permission 조회는 MAT-150의 membership 계약이 소유한다.
- 권한 변경 후 이미 발급된 access token을 재발급하거나 강제 revoke하지 않아도 다음 protected service 호출은 DB의 최신 leaf로 판단한다.
- 회사 등록 `RegisteredCompanyResult.role`은 저장 column이 아니라 생성한 full permission에서 계산한 ADMIN을 반환하고, 선택된 position·representative 결과를 함께 전달한다.

## 오류 계약

- 기존 `CM005 COMPANY_ROLE_FORBIDDEN` 공개 code는 이름을 즉시 바꾸지 않고 permission 없음, actor/path company 불일치, 허용되지 않은 상위 target 변경에 계속 403으로 사용한다. 내부 메시지와 OpenAPI 설명은 role threshold가 아니라 회사 권한 부족 의미로 수정한다.
- 기존 `CM006 LAST_ADMIN_REQUIRED`는 계산 ADMIN 기준으로 유지한다.
- unknown/duplicate code, VIEWER 최소 누락, 빈 permission set, invalid/reserved position name은 400 domain input 오류다.
- 자기 자신 normal permission 변경, 대표자 partial permission 변경, system position mutation, active position 참조 중 삭제는 각각 구분 가능한 409 CompanyMembership/CompanyPosition error code를 추가한다.
- 동일 등급 또는 Admin/대표자 target이라 target approval이 필요한 요청은 403으로 숨기지 않고 MAT-150이 request flow로 분기할 stable 409 `TARGET_APPROVAL_REQUIRED` 결과를 제공한다.
- actor가 갖지 않은 permission grant, non-ADMIN의 ADMIN 생성·structural action은 403이다.
- duplicate active position 이름, stale optimistic token, concurrent membership lifecycle 변화는 stable 409다.
- 존재하지 않음과 다른 회사 resource는 enumeration을 막기 위해 scoped query 이후 같은 404로 반환한다.
- constraint violation 원문, SQL, stored permission 목록, account 개인정보는 error detail이나 로그에 노출하지 않는다.

## 보안 검산

- 모든 protected service가 `accountId + path companyId + leaf`를 함께 검증하고 controller-only authorization에 의존하지 않는다.
- permission definition은 인증 사용자에게만 노출하지만 민감 데이터·회사별 상태를 포함하지 않는다.
- permission request는 Backend enum allowlist로 닫고 DB CHECK/PK로 unknown·duplicate 저장을 이중 차단한다.
- actor grant subset은 최종 set 전체를 비교한다. add 항목만 비교해 기존 과다 permission을 유지시키는 우회를 허용하지 않는다.
- 대표자/ADMIN 판단은 요청 role 문자열이 아니라 잠근 target의 stored permission+position에서 계산한다.
- raw SQL authorization은 bind parameter와 registry code 상수를 사용하고 사용자 입력을 SQL fragment로 조합하지 않는다.
- company row lock과 atomic permission predicate로 authorization check와 write 사이 권한 회수 race를 막는다.
- logs에는 안전한 account/company/membership/position ID, leaf code, 결과만 남기며 이름·이메일·문서 원문·permission request payload 전체를 남기지 않는다.
- secret/config/external network 변경은 없다.
- 범용 감사 table을 추가하지 않는다. 기존 membership lifecycle 시각과 updated_at만 보존한다.

## Coding steps

### `mat144-step1-registry-expand-migration`

- permission category/leaf registry, fixed presets, validated permission set, role resolver와 position name/type domain을 추가한다.
- expand migration으로 company positions, membership permissions, position FK를 만들고 기존 role/job_title을 결정된 규칙으로 backfill한다.
- migration fixture에서 VIEWER/AGENT/ADMIN, ended membership, null/중복 title, explicit 대표자, reserved-name conflict와 fail-fast 데이터를 검증한다.
- 이 단계에서는 legacy role/job_title/department column을 유지해 기존 production code가 compile 가능한 additive schema로 끝낸다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*CompanyPermission*Test' --tests '*CompanyRole*Test' --tests '*CompanyPosition*Test'
.agents/bin/gradle-safe migrationTest --tests '*CompanyPermissionFoundationMigrationTest'
git diff --check
git diff --name-only
```

### `mat144-step2-membership-persistence-and-invariants`

- membership record/port/adapter를 position+permission set 기준으로 전환하고 role을 resolver로 계산한다.
- company lock, permission atomic replace, grant subset, direct/approval/forbidden 분류, representative, self-demotion, remove/leave, last-admin concurrency를 application/domain test로 고정한다.
- company registration request/digest에 대표자 선택과 조건부 position 이름을 추가하고, system/조건부 custom position·최초 membership·full permissions를 기존 회사 등록 transaction 안에서 생성하도록 전환한다.
- 대표자 선택 조합 validation, 두 선택 모두의 최초 ADMIN, idempotency key 재사용 시 선택 충돌과 transaction rollback을 focused test로 고정한다.
- auth login/session completion/refresh와 company registration response가 계산 role로 기존 shape를 유지하게 한다.
- contract migration 전 focused test를 위해 필요한 최소 legacy dual-write가 있다면 adapter 내부에만 격리하고 마지막 step에서 제거한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*CompanyMembership*Test' --tests '*CompanyPositionPersistenceAdapterTest' --tests '*RegisterVerifiedCompany*Test' --tests '*BrowserSession*Test' --tests '*InitialBrowserSessionCompletion*Test' --tests '*AuthenticationBoundaryValueTest'
git diff --check
git diff --name-only
```

### `mat144-step3-leaf-authorization-port`

- 중앙 `requirePermission(accountId, companyId, leaf)` application boundary를 만들고 기존 8개 company profile service의 role threshold를 전환표대로 교체한다.
- 희망 공고 설정 service는 어떤 leaf에도 연결하지 않고 full permission compatibility gate로 현행 ADMIN-only 성공/거부 matrix를 유지한다.
- 회사 인증 문서와 사업자 검증 persistence의 모든 raw ADMIN·company-attached uploader predicate를 `COMPANY_VERIFICATION_DOCUMENT_MANAGE` EXISTS로 바꾸고 pre-company owner 예외만 유지한다.
- source/test 전체에서 authorization 목적으로 `CompanyRole.includes`, `requireRole`, `role='ADMIN'`, generated `ROLE` column을 사용하는 지점이 남지 않게 한다.
- denied/cross-company/permission-revoked/concurrent mutation 회귀를 service와 persistence test로 검증한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*CompanyAuthorization*Test' --tests '*CompanyProfile*ServiceTest' --tests '*CompanyBidNoticePreferenceServiceTest' --tests '*CompanyDocument*PersistenceAdapterTest' --tests '*BusinessVerification*Test'
git diff --check
git diff --name-only
```

### `mat144-step4-permission-and-position-http`

- authenticated permission definition GET과 company-scoped position GET/POST/PATCH/DELETE controller, DTO, input use case를 구현한다.
- system position 불변성, reserved/duplicate name, active-reference deletion, soft-delete/recreate, cross-company 404, permission별 403을 service/controller/persistence test로 고정한다.
- `CommonResponse`, `/api/v1`, plural resource, 201/200 status와 OpenAPI security 계약을 검증한다.
- membership 변경·approval endpoint가 노출되지 않았음을 security/OpenAPI test로 확인한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*CompanyPermissionDefinition*Test' --tests '*CompanyPosition*Test' --tests '*SecurityTest' --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

### `mat144-step5-contract-migration-and-regression`

- 모든 code path가 새 model을 사용하는지 검색·test로 확인한 뒤 contract migration에서 role/job_title/department와 legacy constraint/index를 제거한다.
- jOOQ 최종 schema에 legacy field가 없도록 mapper, fixture, company registration, auth test를 정리하고 임시 dual-write를 제거한다.
- 최신 migration fixture와 기존 회사 profile/document/registration migration suite가 V80 최종 schema에서도 통과하게 한다.
- 새 leaf ADMIN 보존 절차와 대표자 full-permission invariant를 migration/registry contract test로 문서화한다.

Focused validation:

```bash
.agents/bin/gradle-safe migrationTest --tests '*AccountCompanyMembershipMigrationTest' --tests '*CompanyPermissionFoundationMigrationTest' --tests '*CompanyDocument*MigrationTest' --tests '*CompanyProfile*MigrationTest'
.agents/bin/gradle-safe test --tests '*CompanyMembership*Test' --tests '*Authentication*Test' --tests '*RegisterVerifiedCompany*Test'
git diff --check
git diff --name-only
```

## done_when

- DB에 membership role/job_title/department가 없고 position ID와 실제 leaf permission만 저장된다.
- permission registry가 합의한 3 category/15 leaf와 VIEWER/AGENT/ADMIN preset을 단일 Backend 원천으로 제공한다.
- role resolver가 VIEWER/AGENT 최소와 전체 leaf로 표시 등급을 계산하고 auth response의 기존 role 문자열이 유지된다.
- V78 legacy VIEWER/AGENT/ADMIN과 job title이 position/permission으로 손실 없이 backfill되고 department는 최종 schema에서 제거된다.
- 새 leaf 도입 시 기존 full ADMIN과 대표자의 permission을 먼저 backfill하는 migration 정책과 test가 있다.
- 대표자 system position은 회사별 하나, 공동 참조 가능, immutable이며 대표자는 항상 full ADMIN이다.
- position rename이 모든 참조자에게 반영되고, active 참조가 있으면 삭제되지 않으며, soft delete 뒤 같은 이름을 재생성할 수 있다.
- grant subset, ADMIN-only promotion, self-change 분리, 동일 등급 approval 분류, 상위 변경 금지, last active ADMIN 규칙이 domain/application test로 고정된다.
- 동시 ADMIN 강등/탈퇴/제거와 position 삭제/배정이 company lock으로 직렬화되어 불변식을 깨지 않는다.
- 기존 company profile과 company document/business verification의 role authorization이 leaf authorization으로 전환되고, 희망 공고 설정은 신규 leaf 없이 full permission 기반의 현행 ADMIN-only 동작을 유지한다.
- 인증된 회사 등록자는 선택한 대표자 system position 또는 필수 custom position으로 시작하며 어느 경우든 full ADMIN이고 registration response가 선택 결과를 반환한다.
- permission definition과 position HTTP API가 승인된 상태·오류·보안 계약으로 동작하고 membership/approval API는 노출되지 않는다.
- JWT에 role/permission을 넣지 않으며 DB permission 변경이 다음 server authorization에 즉시 반영된다.
- 범용 membership audit, department, 추천 전용 permission, MAT-150 approval workflow가 PR에 섞이지 않는다.

## allowed_files

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V79__*.sql`, `V80__*.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/companymembership/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/{port,service}/**/companymembership/**`
- 신규 company position/permission definition application·web·persistence package
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companymembership/**`
- 계산 role 호환에 직접 필요한 auth input result와 auth/session service
- 최초 membership 생성에 직접 필요한 company registration application/persistence/response
- role predicate를 leaf로 바꾸는 company profile, company document, business verification service·adapter와 full-permission 호환 검사로만 전환하는 company preference service
- 새 error contract와 endpoint에 직접 필요한 global exception, security, OpenAPI 파일
- 위 production 변경에 대응하는 domain/application/controller/persistence/security/OpenAPI/migration test와 fixture

`mate-docs` 장기 도메인 문서가 필요하다는 Wiki Update Check 결과는 총괄 대화에서 별도 repository slice로 만든다. 이 Backend PR이 cross-repo 문서를 수정하지 않는다.

## risk_checks

- role column이나 `CompanyRole.includes`가 실제 authorization 원천으로 남아 있는가
- permission 집합이 VIEWER 최소를 잃거나 unknown code를 저장할 수 있는가
- 새 leaf가 추가될 때 기존 ADMIN/대표자가 자동으로 강등되는가
- actor가 최종 target set이 아니라 delta만 검사해 자신이 없는 permission을 남기거나 부여할 수 있는가
- 같은 등급·상위 등급·대표자 변경이 approval policy를 우회해 direct 적용되는가
- 대표자 해제 시 과거 permission이 암묵 복원되거나 replacement position 없이 commit되는가
- 회사 등록 확인의 대표자 선택을 무시하거나, 대표자가 아닌 등록을 position 없이 허용하거나, 두 선택 중 하나에서 최초 full ADMIN을 만들지 못하는가
- 희망 공고 설정을 회사 정보 leaf에 연결해 AGENT 또는 custom permission 사용자에게 기존보다 넓게 여는가
- 두 ADMIN의 동시 강등/탈퇴/제거로 active ADMIN이 0명이 되는가
- position 삭제 count와 membership 배정 사이 race로 deleted position을 참조하는가
- custom `대표자`, system position rename/delete, active duplicate name을 DB 우회로 만들 수 있는가
- cross-company position/permission ID로 다른 회사 정보가 노출되거나 수정되는가
- company document/business verification raw SQL에 legacy ADMIN predicate가 남는가
- 회사 귀속 문서에서 uploader라는 이유로 회수된 `COMPANY_VERIFICATION_DOCUMENT_MANAGE`를 계속 우회하는가
- auth response/JWT가 stored role을 읽거나 stale permission을 장기 보유하는가
- department, 추천 전용 permission·authorization 재설계, Account 개인정보 편집, 범용 audit가 범위에 다시 들어오는가

## rollback과 forward compatibility

- expand와 contract migration, code, tests가 한 MAT-144 PR에 함께 있어 downstream MAT-145/147/150 없이 단독 merge·test·review할 수 있다.
- 배포 전 문제는 PR 전체를 되돌리면 된다.
- V80 적용 후에는 role/job_title/department가 제거되므로 old binary만 즉시 재배포하는 rollback은 지원하지 않는다. 운영 적용 전 DB snapshot을 확보하고, 적용 후 rollback이 필요하면 permission set에서 role을 계산하고 position name에서 nullable job_title을 복구하며 department는 null로 두는 forward recovery migration을 먼저 적용한 뒤 old binary를 배포한다.
- permission/position row는 legacy role/job_title보다 정보량이 많으므로 장애 시 schema를 파괴하지 않고 forward-fix를 우선한다.
- MAT-150은 새 table과 application policy만 소비하며 MAT-144 schema를 다시 해석하거나 승인 없는 bypass path를 만들지 않는다.
- PR slice self-review 결과: 하나의 권한 원천 전환을 위해 schema, 기존 authorization port, auth compatibility, position foundation을 함께 바꿔야 main이 중간 dual-source 상태로 남지 않는다. HTTP approval workflow를 제외했으므로 한 PR로 독립 merge/test/revert 가능한 최소 foundation이며, 적용된 destructive Flyway migration은 위 forward recovery 절차가 필요하다는 제한을 명시한다.

## Final validation

- implement 단계에서는 각 coding step의 focused validation만 실행한다. full build나 전체 coverage 판정은 step마다 반복하지 않는다.
- test workflow는 실제 diff를 기준으로 migration backfill, authorization matrix, 대표자/last-admin concurrency, position race와 HTTP security test matrix를 독립 작성·실행한다.
- review workflow는 permission 누락·과다 부여, raw role predicate 잔존, package 책임 집중, migration/rollback과 test 증거를 독립 검토한다.
- inspect workflow에서만 다음 full QC를 한 번 실행한다.

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

- inspect에서 `rg`로 production/source migration의 `requireRole`, `CompanyRole.includes`, `COMPANY_MEMBERSHIPS.ROLE`, SQL `role='ADMIN'`, `job_title`, `department` 잔존을 검사하고, 허용된 과거 migration·문서 문맥 외 신규 사용이 0인지 확인한다.
- plan approval 전에는 implement workflow, code edit, approval 기록, commit·push·PR을 시작하지 않는다.
