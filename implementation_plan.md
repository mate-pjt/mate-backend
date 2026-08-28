# MAT-160 마이페이지 회사 서류함 목록 조회

status: approved
readiness: ready
active_track: MAT-160-company-document-box-list
linear_issue: MAT-160
repository: mate-backend
parent_issue: MAT-158
baseline: origin/main@bde2bd8

## 목적

회사 서류 관리 권한이 있는 구성원이 마이페이지에서 현재 회사에 귀속된 활성 문서를 페이지 단위로 확인하고, 기존 상세·버전 이력·원본 접근·교체·삭제 흐름으로 이동할 수 있게 한다.

## 제외 범위

- 문서 업로드·교체·삭제·원본 접근 API의 동작 변경
- OCR, 국세청·나라장터 검증 또는 회사 정보 변경 제안 흐름 변경
- 새로운 문서 종류나 DB schema 추가
- `mate-frontend`, `mate-web-reference` 등 다른 repository 변경

## API 계약

- `GET /api/v1/companies/{companyId}/documents?page=0&size=20`
- page는 0 이상, size는 1 이상 100 이하로 제한한다.
- `COMPANY_VERIFICATION_DOCUMENT_MANAGE` 권한이 필요하다.
- 응답은 `content`, `page`, `size`, `totalElements`, `totalPages`를 반환한다.
- 각 행은 문서 ID·종류와 표시 버전의 ID·번호·상태·파일명·형식·크기·페이지 수·업로더 표시명·등록/변경 시각·current 여부를 포함한다.
- object storage 위치, checksum, OCR 추출 원문, 내부 실패 상세는 반환하지 않는다.
- 응답은 `Cache-Control: no-store`를 사용한다.

## 데이터 계약

- 현재 회사에 귀속되고 `ACTIVE`, `deleted_at IS NULL`인 문서만 조회한다.
- 회사 등록·인증 확정 전 계정 소유 문서와 삭제·purge 대상 문서는 제외한다.
- 한 문서당 한 행을 반환한다.
- 교체 후보 버전이 있으면 그 버전을 표시하고, 없으면 현재 적용 버전을 표시한다. 따라서 교체 처리 중 상태가 오래된 current 버전에 가려지지 않는다.
- 목록과 count는 같은 document 조건을 사용한다.
- 표시 버전의 마지막 변경 시각 내림차순, 문서 ID 내림차순으로 안정 정렬한다.

## 책임과 의존 방향

- web adapter는 principal, companyId, pagination 입력 검증과 HTTP response mapping만 담당한다.
- application service는 회사 권한을 확인하고 page query port 결과를 application result로 조합한다.
- persistence adapter는 회사 귀속 문서의 count/page 조회와 표시 버전 선택을 담당한다.
- 기존 상세·버전·access ticket use case는 변경하지 않고 목록에서 받은 식별자로 그대로 사용한다.

## 실패·보안·동시성

- 인증되지 않은 요청은 기존 인증 계약을 따른다.
- active membership 또는 필요한 leaf permission이 없으면 403을 반환한다.
- 다른 회사 ID를 사용한 요청도 동일한 권한 경계에서 거부한다.
- 목록은 read-only이며 transaction이나 재시도 job을 추가하지 않는다.
- offset pagination은 결정적인 tie-break 정렬로 반복 조회 시 순서 흔들림을 막는다.
- 민감한 원본 위치와 OCR 데이터는 DTO, 예외, 로그에 포함하지 않는다.

## Coding step

### Step 1 — `mat160-company-document-page`

- 회사 서류함 page query/result와 persistence read model을 추가한다.
- application에서 `COMPANY_VERIFICATION_DOCUMENT_MANAGE`를 검증한 뒤 count/page 조회를 연결한다.
- 회사별 목록 endpoint와 안전한 response DTO를 추가한다.
- 귀속 범위, 권한, replacement candidate 우선 표시, 빈 page, 안정 정렬과 pagination을 focused test로 검증한다.
- 기존 상세·버전·원본 접근 계약은 회귀 테스트로 유지한다.

이 PR slice는 목록 조회라는 하나의 사용자 동작이므로 계층별로 불완전한 중간 step을 만들지 않고 한 coding step으로 구현한다.

## Focused validation

```bash
.agents/bin/gradle-safe test --tests '*CompanyDocumentBox*Test' --tests '*CompanyDocumentReadServiceTest' --tests '*CompanyDocumentReadPersistenceAdapterTest' --tests '*CompanyDocumentControllerTest' --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

전체 clean build, 전체 test, ktlint와 JaCoCo는 coding step에서 반복하지 않고 inspect workflow에서 한 번 수행한다.

## Rollback

- 신규 목록 endpoint와 전용 query/result/read model을 제거하면 기존 문서 API와 DB 상태로 돌아간다.
- migration과 데이터 변경이 없어 별도 backfill 또는 DB rollback이 없다.

## 승인

- MAT-160 기능 범위와 한 문서당 한 행, replacement candidate 우선 표시, 안전한 metadata, 권한과 pagination 계약은 2026-08-28 사용자 승인을 받았다.
