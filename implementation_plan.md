# 업종 마스터 internal bulk upsert API 설계안

status: approved
active_track: MAT-22-industry-master-internal-bulk-upsert-api
linear_issue: MAT-22
parent_issue: MAT-14
depends_on: MAT-7
enables: MAT-17

## 0. 목적

이번 track의 목표는 `mate-pipelines`가 수집한 나라장터 업종 마스터 데이터를 `mate-backend`에 bulk로 전달할 수 있는 internal HTTP API를 여는 것이다.

MAT-7에서 이미 업종 마스터의 핵심 저장 구조는 만들어졌다.

```text
IndustryMasterUseCase
-> IndustryMasterPort
-> jOOQ persistence adapter
-> industries / industry_categories / industry_category_mappings
```

하지만 MAT-7은 의도적으로 HTTP API를 만들지 않았다. 그래서 지금 `mate-pipelines`가 나라장터 `업종및근거법규서비스`를 호출해도 backend에 전달할 공식 계약이 없다.

이번 track은 그 빈 칸을 채운다.

```text
mate-pipelines / Airflow
-> backend internal bulk upsert API
-> IndustryMasterUseCase.upsertAll()
-> industries 저장/갱신
```

## 1. 도메인 기준

업종 마스터는 회사 보유 업종, 공고 요구 업종, 추천 조건이 함께 바라보는 공식 기준 데이터다.

Mate에서 사용자에게는 `업종`이라고 말하지만, 도메인 의미는 `입찰 참가 자격 업종/면허`다.

매칭 기준은 업종명이 아니라 나라장터 공식 업종 코드다.

```text
canonical source field = indstrytyCd
backend field          = code
database column        = industries.code
```

이번 API는 업종 마스터를 새로 해석하지 않는다. 나라장터 원천 필드를 HTTP DTO로 받아 application command로 변환하고, 기존 use case에 위임한다.

## 2. 왜 internal API인가

Airflow가 직접 Mate 도메인 DB에 쓰는 방식은 피한다.

이유는 다음과 같다.

- 업종 코드 중복 처리와 soft delete 정책은 backend 도메인 규칙이다.
- Mate 대분류 매핑 정책은 backend 기준 데이터와 연결된다.
- pipelines가 DB schema를 알기 시작하면 backend와 pipelines가 같은 테이블 구조에 강하게 묶인다.
- 나중에 validation, audit, auth, 실패 응답 정책을 backend에서 일관되게 다룰 수 있어야 한다.

따라서 pipelines의 책임은 "수집한 원천 데이터를 backend 계약에 맞춰 전달"하는 데까지다.

backend의 책임은 "그 데이터를 Mate 업종 마스터로 검증하고 저장"하는 것이다.

## 3. API 후보

1차 후보는 다음과 같다.

```http
POST /internal/v1/industries/bulk-upsert
Content-Type: application/json
```

이 endpoint는 사용자 화면용 API가 아니다. Airflow/pipelines 또는 내부 운영 작업이 호출하는 시스템 간 계약이다.

보안 정책은 현재 프로젝트의 internal API 관례를 따른다. 기존 internal source payload API가 별도 인증 없이 열려 있다면 이번 track도 같은 수준으로 맞추고, 별도 internal token은 후속 보안 track에서 다룬다.

## 4. Request 계약

request는 batch 단위 metadata와 item 목록을 분리한다.

```json
{
  "requestKey": "nara-industry-master:2026-07-02:001",
  "source": "NARA",
  "operation": "getIndstrytyBaseLawrgltInfoList",
  "collectedAt": "2026-07-02T21:20:00",
  "items": [
    {
      "code": "0031",
      "name": "전기공사업",
      "classificationCode": "04",
      "classificationName": "전기/통신/소방",
      "baseLawName": "전기공사업법",
      "baseLawArticle": "제4조",
      "baseLawUrl": "https://...",
      "relatedRegulation": "관련 규정 원문",
      "includedLicenseText": "포함 면허 원문",
      "active": true,
      "registeredAt": "2020-01-01T00:00:00",
      "changedAt": "2025-01-01T00:00:00",
      "categoryCodes": ["ELECTRIC_COMM_FIRE"]
    }
  ]
}
```

### 4.1 requestKey

`requestKey`는 pipelines가 같은 batch를 재전송했을 때 추적할 수 있게 하는 값이다.

이번 track에서는 `requestKey`를 별도 DB 테이블에 저장해 완전한 idempotency ledger로 만들지는 않는다. 업종 자체는 `industries.code` 기준 upsert라서 같은 item이 다시 들어와도 결과가 안정적이다.

다만 `requestKey`는 로그와 응답에 포함해 장애 분석에 사용할 수 있게 한다.

후속으로 "업종 마스터 수집 실행 이력" 테이블이 필요해지면 `requestKey` unique 정책을 추가한다.

### 4.2 source / operation

이번 API는 나라장터 업종 마스터 전용 internal endpoint다.

그래도 request에 `source`, `operation`을 포함하면 로그와 테스트에서 이 payload가 어떤 원천에서 왔는지 분명해진다.

1차 허용값은 다음으로 제한한다.

```text
source = NARA
operation = getIndstrytyBaseLawrgltInfoList
```

### 4.3 categoryCodes

`categoryCodes`는 Mate 화면용 대분류 코드다.

나라장터 API가 이 값을 직접 주는 것은 아니다. pipelines가 자동 매핑 결과를 넣을 수도 있고, backend가 기본값을 보정할 수도 있다.

이번 track에서는 다음 정책을 추천한다.

```text
categoryCodes가 있으면 그대로 검증 후 저장한다.
categoryCodes가 비어 있으면 ETC로 저장한다.
존재하지 않는 categoryCode가 오면 요청을 실패시킨다.
```

이렇게 하면 pipelines가 초기에 완벽한 대분류 매핑을 못 해도 전체 수집은 가능하고, 미분류 업종은 `ETC`에서 후속 검토할 수 있다.

## 5. Response 계약

응답은 batch 결과를 사람이 바로 이해할 수 있게 숫자로 준다.

```json
{
  "requestKey": "nara-industry-master:2026-07-02:001",
  "receivedCount": 100,
  "insertedCount": 10,
  "updatedCount": 90,
  "skippedCount": 0
}
```

`IndustryMasterUseCase.upsertAll()`의 결과가 이미 insert/update/skip을 제공한다면 그대로 매핑한다.

만약 현재 result가 그보다 단순하다면 이번 track에서는 기존 result를 최대한 그대로 노출하고, 부족한 세부 count는 후속 개선으로 둔다.

## 6. Validation 정책

이번 API는 pipelines가 호출하는 내부 API지만, "내부니까 대충 받아도 된다"로 가지 않는다.

필수값은 다음과 같다.

- requestKey
- source
- operation
- items
- item.code
- item.name

`categoryCodes`는 비어 있을 수 있다. 비어 있으면 `ETC`로 보정한다.

날짜 필드는 nullable로 둔다. 나라장터 값이 비어 있거나 형식이 바뀔 수 있기 때문이다.

잘못된 요청은 400으로 응답한다.

## 7. 부분 실패 정책

이번 API는 "업종 마스터 batch 저장"이다. source payload처럼 원본 페이지에 여러 공고가 섞인 구조가 아니라, 기준 데이터 목록을 갱신하는 내부 계약에 가깝다.

따라서 1차는 단순하게 간다.

```text
request DTO 자체가 잘못됨 -> 전체 400
필수값이 비어 있는 item 존재 -> 전체 400
존재하지 않는 categoryCode 존재 -> 전체 400
DB/system 오류 -> 전체 500
정상 요청 -> use case에 bulk 위임
```

개별 item만 제외하고 나머지를 저장하는 `PARTIALLY_PROCESSED` 방식은 이번 track에서 하지 않는다.

그 정책은 공고 source payload처럼 "외부 원본 페이지 하나에 정상/비정상 item이 섞여 들어오는 수집 데이터"에 더 적합하다.

업종 마스터 internal API는 pipelines 쪽에서 request를 만들기 전에 최소한의 item 정제가 가능하므로, 실패를 빠르게 드러내는 쪽이 낫다.

## 8. Layering 방향

input web adapter는 얇게 둔다.

```text
IndustryMasterInternalController
-> IndustryMasterInternalRequestMapper
-> IndustryMasterUseCase.upsertAll()
-> IndustryMasterInternalResponseMapper
```

controller는 DTO validation과 HTTP status 결정만 담당한다.

도메인 의미 검증과 저장 정책은 기존 application service와 persistence adapter에 둔다.

jOOQ generated type은 web adapter에 노출하지 않는다.

## 9. 파일/패키지 후보

기존 패키지 구조를 따라 다음 위치를 추천한다.

```text
adapter/input/web/industry/
  IndustryMasterInternalController.kt

adapter/input/web/industry/request/
  IndustryMasterBulkUpsertRequest.kt

adapter/input/web/industry/response/
  IndustryMasterBulkUpsertResponse.kt

adapter/input/web/industry/mapper/
  IndustryMasterInternalWebMapper.kt
```

테스트는 existing backend style에 맞춘다.

```text
src/test/java/.../adapter/input/web/industry/
  IndustryMasterInternalControllerTest.kt

src/test/java/.../application/service/industry/
  existing IndustryMasterServiceIntegrationTest 보강 가능
```

실제 파일 수와 위치는 기존 `bid` web adapter 패턴을 먼저 보고 맞춘다.

## 10. MAT-17과의 계약

MAT-17 pipelines 구현은 이 API가 생긴 뒤 다음 흐름을 따른다.

```text
collect_nara_industry_master
-> 나라장터 getIndstrytyBaseLawrgltInfoList 호출
-> page/item을 backend request DTO 형태로 변환
-> POST /internal/v1/industries/bulk-upsert
-> response count 로깅
```

pipelines는 `industries` 테이블에 직접 쓰지 않는다.

pipelines는 Mate 대분류를 최종 확정하는 주체도 아니다. 다만 초기 자동 매핑 결과를 `categoryCodes`로 전달할 수 있다.

## 11. 비범위

이번 track에서 하지 않는다.

- 나라장터 업종 API client 구현
- Airflow DAG 구현
- 사용자 화면용 업종 필터 조회 API
- 관리자 수정/삭제/restore API
- 관리자 대분류 수동 보정 API
- 공고별 면허제한 API 수집
- `bid_notice_industries` 저장
- 회사 보유 업종 입력 모델
- source payload 저장 테이블로 업종 마스터 원본을 보존하는 구조

## 12. 테스트 기준

focused test로 다음을 검증한다.

- 정상 bulk request가 200/201 계열 성공 응답을 반환한다.
- request item이 `IndustryMasterUpsertCommand`로 정확히 변환된다.
- 같은 code를 다시 보내도 중복 row가 생기지 않는다.
- categoryCodes가 비어 있으면 `ETC`로 저장된다.
- 존재하지 않는 categoryCode가 오면 실패한다.
- 필수값 누락 시 400 응답을 반환한다.
- response에 requestKey와 처리 count가 포함된다.

가능하면 controller slice test와 application integration test를 나눠서 본다.

## 13. 승인 후 구현 순서

승인되면 implement workflow는 다음 순서로 진행한다.

1. 기존 industry use case/result 형태 확인
2. internal request/response DTO 설계
3. DTO -> command mapper 작성
4. controller 추가
5. focused test 추가
6. MAT-17 agent가 사용할 샘플 request/response를 final report에 남김

구현 agent는 작업 시작 전에 사용자에게 다음을 물어본다.

```text
이번 slice 코드는 사용자가 직접 칠까요, 아니면 agent가 완성할까요?
```

## 14. 결정 필요 사항

현재 설계 기준으로 구현 가능하지만, 승인 전에 다음 정책을 확인한다.

- success status를 `200 OK`로 할지 `202 Accepted`로 할지
- `categoryCodes`가 비어 있을 때 `ETC`로 보정하는 정책을 확정할지
- internal API path를 `/internal/v1/industries/bulk-upsert`로 확정할지
- requestKey를 이번 track에서 로그용으로만 둘지, DB execution log까지 만들지

추천은 다음과 같다.

```text
status = 200 OK
empty categoryCodes = ETC
path = /internal/v1/industries/bulk-upsert
requestKey = 이번 track에서는 로그/응답용
```
