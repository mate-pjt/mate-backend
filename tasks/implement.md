# Backend 기능 구현 작업표

track: MAT-22-industry-master-internal-bulk-upsert-api
status: completed

이 문서는 `mate-backend` implement workflow가 관리한다.

현재 문서는 `implementation_plan.md`의 `active_track: MAT-22-industry-master-internal-bulk-upsert-api`에 맞춘 기능 개발 명세다.
이전 track의 구현 이력은 Git history, GitHub PR, Linear에서 확인하고, 이 파일은 현재 개발할 기능만 유지한다.

## 현재 목표

`mate-pipelines`/Airflow가 수집한 나라장터 업종 마스터 데이터를 backend internal HTTP API로 전달하고,
backend가 기존 `IndustryMasterUseCase.upsertAll()` 흐름을 통해 업종 마스터를 bulk 저장/갱신할 수 있게 한다.

```text
mate-pipelines / Airflow
-> POST /internal/v1/industries/bulk-upsert
-> request DTO validation
-> IndustryMasterUpsertCommand 변환
-> IndustryMasterUseCase.upsertAll()
-> industries / industry_category_mappings 저장 또는 갱신
```

## 공통 구현 원칙

- 사용자 화면용 API가 아니라 내부 시스템 간 API다.
- HTTP endpoint는 `/internal/v1/industries/bulk-upsert`로 둔다.
- 성공 응답은 `200 OK`를 사용한다.
- controller는 얇게 두고 DTO validation, use case 호출, 응답 변환만 담당한다.
- 업종 저장 정책은 기존 `IndustryMasterUseCase`와 persistence adapter에 위임한다.
- `requestKey`는 이번 track에서 DB execution log로 저장하지 않고 응답/로그 추적용으로만 사용한다.
- `source`는 `NARA`, `operation`은 `getIndstrytyBaseLawrgltInfoList`만 허용한다.
- `categoryCodes`가 비어 있으면 `ETC`로 보정한다.
- 존재하지 않는 Mate 대분류 코드는 저장 계층의 검증 실패로 요청 전체를 실패시킨다.
- request item 하나라도 필수값이 잘못되면 batch 전체를 실패시킨다.
- 사용자 업종 필터 조회 API, 관리자 수정/삭제/restore API, Airflow DAG, 나라장터 API client는 이번 범위가 아니다.
- 구현 agent는 테스트나 리뷰를 위한 안내를 작성하지 않는다.

## 구현 Slice

### I1. Internal bulk upsert API 계약 추가

#### Status

[x] Completed

#### Goal

Airflow가 호출할 업종 마스터 internal bulk upsert HTTP 계약을 추가하고,
request DTO를 application command로 변환해 기존 `IndustryMasterUseCase.upsertAll()`에 위임한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/request/IndustryMasterBulkUpsertRequest.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/response/IndustryMasterBulkUpsertResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/mapper/IndustryMasterInternalWebMapper.kt`

#### Acceptance criteria

- [ ] `POST /internal/v1/industries/bulk-upsert` endpoint가 추가된다.
- [ ] 모든 controller 응답은 `CommonResponse<T>`로 감싼다.
- [ ] request DTO는 `requestKey`, `source`, `operation`, `items`, item의 `code`, `name` 필수값을 검증한다.
- [ ] `source=NARA`, `operation=getIndstrytyBaseLawrgltInfoList`만 허용한다.
- [ ] item의 `categoryCodes`가 비어 있으면 `ETC`로 보정해 command를 만든다.
- [ ] 나라장터 원천 시간(`registeredAt`, `changedAt`)은 nullable로 받는다.
- [ ] web adapter는 jOOQ generated type이나 persistence command를 노출하지 않는다.
- [ ] response에는 `requestKey`, `receivedCount`, `insertedCount`, `updatedCount`, `skippedCount`가 포함된다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalController.kt`
  - Airflow가 호출할 `/internal/v1/industries/bulk-upsert` controller를 추가했다.
  - request DTO를 application command로 변환한 뒤 기존 `IndustryMasterUseCase.upsertAll()`에 위임한다.
  - Swagger/OpenAPI 설명에 requestKey, source, operation, categoryCodes 보정 정책을 명시했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/request/IndustryMasterBulkUpsertRequest.kt`
  - batch metadata와 업종 item 목록을 받는 internal request DTO를 추가했다.
  - `requestKey`, `source`, `operation`, `items`, item `code`, item `name` validation을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/response/IndustryMasterBulkUpsertResponse.kt`
  - Airflow가 batch 처리 결과를 확인할 수 있는 response DTO를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/mapper/IndustryMasterInternalWebMapper.kt`
  - web request DTO를 `IndustryMasterUpsertCommand`로 변환하는 확장 함수를 추가했다.
  - `categoryCodes`가 비어 있으면 `ETC`로 보정한다.
- `tasks/implement.md`
  - MAT-22 구현 작업표를 만들고 I1 완료 상태를 기록했다.

#### Behavior changed

- backend에 업종 마스터 internal bulk upsert HTTP endpoint가 생겼다.
- Airflow는 나라장터 업종 마스터 item 목록을 한 번에 전달할 수 있다.
- endpoint는 `CommonResponse<IndustryMasterBulkUpsertResponse>`를 `200 OK`로 반환한다.
- Swagger/OpenAPI에서 internal Bearer 보안, 공통 오류 응답, request/response 필드 설명을 확인할 수 있다.
- web adapter는 request DTO를 application command로 변환하고, 저장 정책은 기존 industry use case에 맡긴다.
- request의 `categoryCodes`가 비어 있으면 Mate 대분류 기본값 `ETC`로 저장 command를 만든다.

#### Acceptance criteria result

- PASS: `POST /internal/v1/industries/bulk-upsert` endpoint가 추가됐다.
- PASS: 모든 controller 응답은 `CommonResponse<T>`로 감싼다.
- PASS: request DTO는 `requestKey`, `source`, `operation`, `items`, item의 `code`, `name` 필수값을 검증한다.
- PASS: `source=NARA`, `operation=getIndstrytyBaseLawrgltInfoList`만 허용한다.
- PASS: item의 `categoryCodes`가 비어 있으면 `ETC`로 보정해 command를 만든다.
- PASS: 나라장터 원천 시간(`registeredAt`, `changedAt`)은 nullable로 받는다.
- PASS: web adapter는 jOOQ generated type이나 persistence command를 노출하지 않는다.
- PASS: response에는 `requestKey`, `receivedCount`, `insertedCount`, `updatedCount`, `skippedCount`가 포함된다.

#### Validation run

- PASS: `./gradlew compileKotlin`
- PASS: `./gradlew ktlintCheck`

## 구현 완료 기준

- 구현 agent는 MAT-22의 backend production code 변경을 I1에서 완료했다.
- 새 테스트 작성과 검증 매트릭스 확정은 별도 test workflow가 독립적으로 판단한다.
- API 필드 계약은 Swagger/OpenAPI annotation을 1차 문서로 사용한다.
- `mate-docs`에는 이미 Airflow와 backend의 책임 경계가 정리되어 있으므로, 이번 implement slice에서는 endpoint 스펙을 중복 기록하지 않는다.
