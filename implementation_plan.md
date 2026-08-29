status: approved
readiness: ready
active_track: MAT-168-certificate-company-source
linear_issue: MAT-168
repository: mate-backend
parent_issue: MAT-158

# MAT-168 회원가입 회사 기본정보의 증명서 기준 통일

## 목표

인증 회사 회원가입에서 회사명·대표자명·개업일·사업장 주소·사업자번호는 같은 사업자등록증명 OCR revision을 사용하고, 나라장터·G2B는 전화번호·업종·공공 인증 같은 보강정보만 제공하게 한다.

## 승인된 계약

- OCR 결과와 영속 모델에 회사명·사업장 주소의 원본/정규화값, confidence, provenance를 추가한다.
- 회사명·사업장 주소는 기존 사업자번호·대표자명·개업일·발급일과 함께 OCR 성공 필수값이다.
- 증명서 전체 사업장 주소를 회사 `baseAddress`로 사용하고 `detailAddress`는 비운다.
- 나라장터의 회사명·주소가 다르더라도 등록값을 바꾸지 않고 차이 여부만 제안 API로 제공한다.
- 나라장터에 회사가 없어도 증명서와 국세청 검증이 유효하면 인증 가입을 계속한다.
- 나라장터·G2B 일시 장애는 문서 재업로드가 아니라 공개정보 보강 재시도 대상으로 유지한다.
- 문서 내용 실패와 기술 재시도 실패를 기존 failure category/retry 정책으로 구분한다.

## Coding steps

### `mat168-backend-ocr-contract`

- Mate AI wire 해석, application OCR 결과, digest 검증과 OCR 결과 저장에 회사명·사업장 주소를 추가한다.
- migration은 신규 필드를 기존 성공 결과에 안전하게 확장하며 rollback/forward recovery를 고려한다.

### `mat168-backend-signup-policy`

- 가입 proposal의 기본정보 source를 OCR 결과로 전환한다.
- 나라장터·G2B 값은 보강정보와 비교 근거로만 사용한다.
- proposal과 register command가 같은 document version/revision을 사용하도록 기존 replay·stale 방어를 유지한다.

### `mat168-backend-recovery-contract`

- 회사명·주소 누락/저신뢰도는 재업로드, 기술 장애는 같은 파일 재시도라는 API 상태를 유지한다.
- 나라장터 미등록/일시 실패에서도 증명서 기본정보가 사라지지 않도록 한다.

## 허용 경로

- `mate-api/src/main/java/kr/co/mate/mate_api/**/companydocument/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/companyregistration/**`
- `mate-api/src/main/resources/db/migration/**`
- `mate-api/src/test/**/companydocument/**`
- `mate-api/src/test/**/companyregistration/**`
- `mate-api/src/test/**/businessverification/BusinessRegistrationVerificationPersistenceAdapterTest.kt`
- `mate-api/src/test/**/OpenApiConfigTest.kt`
- `implementation_plan.md`

## Focused validation

```bash
.agents/bin/gradle-safe test --tests '*CompanyDocument*' --tests '*CompanyRegistration*' --tests '*BusinessRegistration*'
.agents/bin/gradle-safe migrationTest --tests '*CertificateCompanyProfileOcrMigrationTest'
.agents/bin/gradle-safe test --tests '*OpenApiConfigTest'
git diff --check
```

## 완료 조건

- OCR 성공 결과·DB·조회 응답에 회사명과 전체 사업장 주소가 같은 revision으로 보존된다.
- 회사 생성 및 미인증 회사 전환 모두 증명서 회사명·주소를 사용한다.
- 나라장터 미등록이면 증명서 정보로 가입하고, 불일치면 증명서 값을 유지하면서 차이를 반환한다.
- 필수 OCR 값 누락은 인증 proposal을 만들지 않는다.
- 기존 사업자 진위 확인, 30일 발급일, checksum, 멱등 replay, stale revision 방어가 회귀하지 않는다.

## 제외 범위

- 기존 인증 회사 정보 변경(MAT-162)
- 사업자등록번호 변경
- 전화번호·업종·공공 인증을 증명서 값으로 대체
- 사용자 직접 입력값을 인증 정보로 승격
