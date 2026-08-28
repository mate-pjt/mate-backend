# MAT-159 마이페이지 회사 기본 정보 조회와 연락처 수정

status: approved
readiness: ready
active_track: MAT-159-company-basic-profile
linear_issue: MAT-159
repository: mate-backend
parent_issue: MAT-158
baseline: origin/main@9d42b8c

## 목적

현재 회사에 소속된 사용자가 마이페이지에서 회사의 핵심 기본 정보를 안정적으로 조회하고, 권한이 있으면 운영 연락처인 전화번호를 수정할 수 있게 한다. 조회 시 외부 API를 호출하지 않고 이미 확정·저장된 회사와 주 업종 정보만 사용한다.

## 사용자 결과

- `COMPANY_INFORMATION_VIEW` 권한이 있으면 회사명, 사업자등록번호, 대표자명, 인증 상태, 주소, 전화번호, 설립연도와 주 업종을 볼 수 있다.
- MAT-159에서는 `COMPANY_INFORMATION_EDIT` 권한이 있으면 회사가 직접 관리하는 정보 중 전화번호를 변경하거나 비울 수 있다. 이 leaf permission 자체가 전화번호 전용인 것은 아니며, 기존 수동 프로필 보정에도 사용된다.
- 권한이 없거나 다른 회사에 접근하면 Backend가 요청을 거부한다.
- 시공능력, 공공 인증, 희망 입찰 금액은 기존 독립 API로 조회하며 이 응답에 합치지 않는다.

## API 계약

### 회사 기본 정보 조회

- `GET /api/v1/companies/{companyId}`
- response:
  - `companyId`
  - `companyName`
  - `businessNumber`
  - nullable `representativeName`
  - `verificationStatus`
  - `address`: `zipCode`, `baseAddress`, `detailAddress`
  - `telephoneNumber`
  - nullable `establishedYear`
  - nullable `primaryIndustry`: `code`, `name`
  - `updatedAt`
- 조회 권한은 `COMPANY_INFORMATION_VIEW`다.
- 응답은 `Cache-Control: no-store`를 사용한다.

### 회사 연락처 수정

- `PATCH /api/v1/companies/{companyId}/contact-information`
- request: nullable `telephoneNumber`
- 공백만 있는 값은 비움으로 정규화하고, 그 외 값은 앞뒤 공백을 제거한 뒤 기존 전화번호 길이 제한을 적용한다.
- response: 갱신된 `telephoneNumber`, `updatedAt`
- 수정 권한은 `COMPANY_INFORMATION_EDIT`다.
- 전화번호는 낮은 위험도의 운영 정보이므로 별도 version column이나 migration 없이 마지막으로 성공한 요청을 반영한다.

## 데이터와 책임

- web adapter는 principal, path/request DTO와 `CommonResponse` mapping만 담당한다.
- application service는 회사 권한 확인, 조회·수정 port 호출과 결과 조합을 담당한다.
- 회사 프로필 query port는 `companies`와 현재 주 업종을 읽어 하나의 read model로 반환한다.
- 연락처 command port는 해당 회사의 전화번호만 변경하며 공식 회사 정보는 수정하지 않는다.
- 전화번호 정규화와 허용 범위는 transport나 SQL에 흩뜨리지 않고 한 경계에서 적용한다.
- 조회 경로에서 나라장터 등 외부 API를 호출하지 않는다.

## 관련 권한 경계

- 회사가 직접 관리하는 전화번호와 기존 수동 프로필 보정은 `COMPANY_INFORMATION_EDIT`다.
- 사업자등록증명 등 회사 증빙의 업로드·교체·조회·삭제는 `COMPANY_VERIFICATION_DOCUMENT_MANAGE`다.
- 저장된 정보와 나라장터 등 공개 정보를 다시 수집하는 요청은 `COMPANY_INFORMATION_REFRESH_REQUEST`다.
- 공개 정보 재수집 결과가 기존 확정값과 달라 변경 제안이 만들어지면, 승인·거절은 `COMPANY_INFORMATION_CHANGE_REVIEW`다.
- 증빙을 업로드할 수 있다는 이유만으로 사업자등록번호·대표자명·공식 주소를 직접 덮어쓸 수 없다.
- 현재 사업자등록증명 교체는 같은 사업자 identity의 최신 검증 문서를 바꾸는 흐름이며, 문서의 OCR 값으로 회사 기본 정보를 변경 제안하는 기능은 MAT-159 범위에 포함하지 않는다.

## 실패·보안·동시성

- 인증되지 않은 요청은 기존 인증 계약을 따른다.
- active membership과 필요한 leaf permission이 없으면 403을 반환한다.
- 존재하지 않는 회사는 권한 확인 뒤 기존 회사 조회 오류 계약으로 처리해 다른 회사의 존재 여부를 불필요하게 노출하지 않는다.
- 잘못된 전화번호 입력은 400으로 반환하고 저장값을 변경하지 않는다.
- DB 조회·단일 필드 갱신 외 원격 호출이 없으므로 재시도 job이나 장기 transaction을 추가하지 않는다.
- 로그와 오류에 회사 전체 profile이나 사용자 credential을 남기지 않는다.

## Coding steps

### Step 1 — 회사 기본 정보 조회

- 회사 기본 정보와 현재 주 업종을 반환하는 전용 query 경계를 추가한다.
- 권한 검증, nullable 대표자명·주소·설립연도·업종, 인증 상태와 응답 필드 계약을 focused test로 검증한다.
- 기존 시공능력·공공 인증 조회 API의 책임과 반환 계약은 바꾸지 않는다.

### Step 2 — 운영 연락처 수정

- 전화번호 정규화·검증과 해당 필드만 갱신하는 command 경계를 추가한다.
- 수정 권한, 정상 변경, 값 비우기, 잘못된 입력, 다른 회사 접근과 비대상 필드 불변을 focused test로 검증한다.

각 step은 구현 workflow에서 상세 전략을 제시하고 승인받은 뒤 해당 step만 편집한다. Step별로 focused validation과 `git diff --check`를 통과한 후 다음 step으로 이동한다.

## allowed_files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/**`
- 대응하는 `mate-api/src/test/**/companyprofile/**`
- 계약 검증에 필요한 OpenAPI test
- `implementation_plan.md`

새 책임 때문에 다른 경로가 실제로 필요하면 구현 전에 계획을 갱신하고 승인을 다시 받는다. DB migration과 다른 repository 변경은 허용하지 않는다.

## non_goals

- 사업자등록번호, 회사명, 대표자명, 공식 주소 등 인증 기반 정보의 직접 수정
- 회사 정보 최신화·변경 제안 workflow 변경
- 시공능력·공공 인증·공사실적·희망 입찰 금액 API 변경
- 회사 서류함 목록
- 팀원 관리, 회사 합치기, 알림, 계정 설정
- 거대한 마이페이지 overview API
- `mate-frontend`, `mate-web-reference` 변경

## risk_checks

- 주 업종 이력이 여러 건이어도 current 주 업종 하나만 반환하는가
- 정상 미인증 회사의 대표자명·주소·설립연도·주 업종이 없어도 기본 정보 조회가 실패하지 않는가
- 조회 권한과 수정 권한이 서로 잘못 대체되지 않는가
- 전화번호 수정이 공식 인증 정보나 주 업종을 함께 덮어쓰지 않는가
- 다른 회사 ID로 정보 유무를 추측하거나 수정할 수 없는가
- 기존 회사 프로필 query와 manual update 책임이 한 service나 adapter에 과도하게 몰리지 않는가

## validation

Coding step에서는 새 계약과 직접 회귀에 해당하는 focused test만 실행한다.

```bash
.agents/bin/gradle-safe test --tests '*CompanyBasicProfile*Test' --tests '*CompanyProfileQueryControllerTest'
```

정확한 test class 이름은 구현 전략에서 기존 naming에 맞춰 확정한다. 모든 Backend Gradle 명령은 `.agents/bin/gradle-safe`로만 실행한다.

전체 `clean build`, 전체 test, ktlint와 JaCoCo는 coding step마다 반복하지 않고 inspect workflow에서 한 번 수행한다.

## rollback

- 신규 조회·연락처 endpoint와 그 전용 port/service/adapter를 제거하면 기존 API와 DB 상태로 즉시 돌아간다.
- schema 변경이 없으므로 migration rollback이나 backfill은 없다.

## 승인

- MAT-158 마이페이지 범위와 권한 경계는 총괄 대화에서 합의했다.
- 증빙 교체는 현재 동일 사업자 identity의 검증 문서 교체이며, 문서 OCR 값으로 회사 기본 정보를 바꾸는 기능은 포함하지 않는다는 정정을 반영했다.
- MAT-159 계획은 2026-08-28 사용자 승인을 받았다.
