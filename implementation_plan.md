status: approved
readiness: ready
active_track: MAT-162-certificate-profile-change
linear_issue: MAT-162
repository: mate-backend
parent_issue: MAT-158

# MAT-162 사업자등록증명 기반 회사 기본정보 변경 제안

## 목표

검증된 회사가 동일 사업자번호의 새 사업자등록증명을 교체·검증했을 때, 증명서 법적 기본정보와 현재 공식 회사 정보를 항목별로 비교해 변경 제안을 만든다. 승인권자는 현재값과 새 값을 함께 보고 항목별로 반영하거나 전체 거절할 수 있으며, 승인 전에는 현재 공식 회사 정보가 유지된다.

## 승인된 도메인 계약

- 변경 대상은 `회사명`, `대표자명`, `개업일`, `사업장 주소` 네 필드다.
- 사업자등록번호는 변경할 수 없고, 전화번호·업종·시공능력·공공 인증은 이번 범위에 포함하지 않는다.
- 공동대표는 이름 목록으로 분해하지 않고 증명서의 대표자명 전체 문자열을 하나의 필드로 비교·저장한다.
- 주소는 차이 판정에만 양끝/연속 공백을 정규화하고, 승인 시에는 OCR이 보존한 증명서 전체 주소를 회사 `baseAddress`에 저장하며 `detailAddress`는 비운다.
- 같은 필드의 나라장터 값은 제안·승인에 사용하지 않는다. 증명서 값만 새 공식값 후보가 된다.
- 새 증명서가 공식 검증되면 이전 문서 version을 근거로 한 미결 기본정보 제안은 `SUPERSEDED` 처리한다. 새 문서와 현재 회사 정보가 같으면 새 제안은 만들지 않는다.
- 같은 document version의 완료 replay는 중복 제안을 만들지 않는다.
- 문서 제출·교체는 `COMPANY_VERIFICATION_DOCUMENT_MANAGE`, 제안 조회·승인·거절은 `COMPANY_INFORMATION_CHANGE_REVIEW` 권한으로 분리한다.

## 기존 구조 재사용과 책임 경계

- 기존 `company_profile_change_proposals` aggregate와 항목별 decision API를 재사용한다.
- proposal source에 `BUSINESS_REGISTRATION_CERTIFICATE`, item field family에 `BASIC_INFORMATION`을 추가한다.
- 기본정보 target은 `COMPANY_NAME`, `REPRESENTATIVE_NAME`, `OPENING_DATE`, `BASE_ADDRESS`로 구분한다.
- 공식 검증 완료 persistence transaction에서 문서·회사 identity를 잠근 상태로 이전 제안을 supersede하고 새 제안을 생성한 뒤 문서 version을 current로 승격한다.
- 승인 application service는 인증·권한·요청 검증을 담당하고, transaction service가 회사/proposal/item을 잠근 뒤 모든 ACCEPT 가능성을 준비하고 원자적으로 적용한다.
- basic information persistence port는 현재 회사 필드가 proposal의 before 값과 같은지 비교해 stale을 막고, 선택된 필드만 한 번의 회사 update로 반영한다.
- transport DTO, application result, domain policy, jOOQ adapter를 각 계층에 유지한다.

## 데이터·DB 계약

- `company_profile_change_proposals`에 source document version과 OCR result provenance를 추가하고 두 값의 composite FK로 같은 OCR revision임을 보장한다.
- certificate source는 document version별 회사당 하나만 허용하는 partial unique index로 중복 생성을 막는다.
- `company_profile_change_proposal_items`에 basic field와 before/after text 값을 추가하고 field family별 typed shape CHECK를 확장한다.
- basic item은 독립 필드의 before 값 비교로 stale을 판단하므로 회사 전체 version 컬럼을 추가하지 않는다. 기존 `expected_target_version`은 basic item에서 `0`을 사용한다.
- 원본 OCR 값과 전체 문서 payload는 제안 API에 노출하지 않고, 검증된 정규화값·문서 식별자·발급일만 제공한다.

## HTTP 계약

### 조회

- 기존 `GET /api/v1/companies/{companyId}/profile-change-proposals`를 확장한다.
- source type에 `BUSINESS_REGISTRATION_CERTIFICATE`를 추가하고 `documentId`, `documentVersionId`, `versionNumber`, `issueDate`를 반환한다.
- basic item은 `fieldType=BASIC_INFORMATION`, `target.basicField`, `beforeValue.basicInformation.value`, `afterValue.basicInformation.value`를 반환한다.
- 기존 pagination·상태 필터·`CommonResponse<T>` 계약은 유지한다.

### 결정

- 기존 `POST /api/v1/companies/{companyId}/profile-change-proposals/{proposalId}/decisions`를 그대로 사용한다.
- UI의 선택 항목은 `ACCEPT`, 선택하지 않은 미결 항목은 `REJECT`로 한 batch에 전송한다. 전체 거절은 모든 미결 항목을 `REJECT`로 전송한다.
- 성공은 최신 proposal을 반환하고, 이미 결정됨·item version 충돌·현재 회사값 변경은 기존 409 conflict 계약과 최신 상태를 반환한다.

## Web 참조 화면 계약

- 변경 제안 card에서 증명서 기반 제안을 열 수 있는 modal을 제공한다.
- 각 변경 항목에 체크박스와 `현재값 → 새 값`을 함께 표시한다.
- 초기 선택은 비워 두고, 선택한 항목만 반영하는 `업데이트 하기`와 명시적인 `전체 거절`을 제공한다.
- `COMPANY_INFORMATION_CHANGE_REVIEW`가 없으면 card와 API 호출을 모두 생략한다.
- 제출 후 반환된 최신 proposal로 화면을 갱신하고 409이면 서버가 반환한 최신 상태를 보여준다.

## 실패·동시성·보안

- 새 문서가 이전 문서와 같은 값이면 제안 없음은 정상 결과다.
- 더 최신 증명서가 검증되면 이전 미결 기본정보 item은 결정할 수 없다.
- 제안 이후 다른 경로로 같은 회사 필드가 바뀌면 ACCEPT 준비 단계에서 stale conflict를 반환하고 어떤 항목도 반영하지 않는다.
- batch의 모든 항목과 권한을 검증한 뒤 한 transaction에서 적용해 부분 DB 반영을 허용하지 않는다.
- 회사에 속하지 않은 제안과 문서 provenance는 404로 숨기고, 권한 없는 사용자는 기존 권한 오류 계약을 사용한다.
- OCR raw 값, 파일 경로, storage key는 API·로그에 노출하지 않는다.

## Coding steps

### `mat162-proposal-source`

- Flyway schema와 domain/application read model에 certificate source, basic field/value, provenance를 추가한다.
- 공식 검증된 replacement에서 이전 proposal supersede와 새 항목 생성을 멱등하게 수행한다.
- focused validation: migration, verification persistence, proposal query tests.

### `mat162-proposal-decision`

- 기존 decision transaction에 basic information family의 prepare/apply를 연결한다.
- 회사 current value 비교, 선택 필드 원자 적용, 주소 detail 초기화와 stale conflict를 구현한다.
- focused validation: decision service/domain/persistence/controller tests.

### `mat162-web-review`

- reference Web API type/client와 항목별 선택 modal을 구현한다.
- 권한에 따른 API 생략, 승인/전체 거절, conflict 최신화 흐름을 Backend와 연동한다.
- focused validation: scoped tests, ESLint, TypeScript, 실제 Backend E2E.

### `mat162-docs`

- 장기 회사 profile 문서에 증명서 교체와 항목별 승인, provenance, 권한 분리를 반영한다.
- focused validation: diff check와 구현 계약 대조.

## 허용 경로

- `mate-api/src/main/java/kr/co/mate/mate_api/**/businessverification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/companydocument/**`
- `mate-api/src/main/resources/db/migration/**`
- `mate-api/src/test/**/businessverification/**`
- `mate-api/src/test/**/companyprofile/**`
- `mate-api/src/test/**/companydocument/**`
- `mate-api/src/test/**/OpenApiConfigTest.kt`
- `implementation_plan.md`
- Web의 `src/data/company-profile/**`, `src/features/company-profile/**` 및 해당 scoped test
- Wiki의 회사 profile source-of-truth 문서

## 검증 명령

```bash
.agents/bin/gradle-safe migrationTest --tests '*CompanyProfile*MigrationTest'
.agents/bin/gradle-safe test --tests '*BusinessRegistrationVerificationPersistenceAdapterTest' --tests '*CompanyProfile*Proposal*Test' --tests '*CompanyProfileProposalControllerTest'
.agents/bin/gradle-safe compileKotlin
git diff --check
```

Inspect에서는 exact full build·test·JaCoCo와 실제 Backend-Web E2E를 수행한다.

## 완료 조건

- 새 verified replacement의 네 기본정보 차이만 같은 document/OCR revision provenance로 제안된다.
- 최신 문서 supersede와 같은 문서 replay 멱등성이 DB 제약과 persistence 테스트로 보장된다.
- 승인권자가 현재값과 새 값을 항목별로 확인하고 선택한 값만 반영하거나 전체 거절할 수 있다.
- 승인 전 공식 회사 정보 유지, stale/동시 batch의 원자성, 권한 분리가 검증된다.
- 기존 G2B·NARA profile proposal 조회·결정이 회귀하지 않는다.

## 제외 범위

- 사업자등록번호 변경
- 증명서 OCR 결과의 자동 무검토 반영
- 전화번호·업종·시공능력·공공 인증 변경
- 공동대표를 별도 사람 entity나 목록으로 모델링
- 나라장터 값을 증명서 대신 선택
- 제안 이력의 별도 운영자 화면
