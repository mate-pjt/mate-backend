# 업종 마스터 raw ingest 리팩터링 설계안

status: approved
active_track: MAT-23-industry-master-raw-ingest-refactor
linear_issue: MAT-23
parent_issue: MAT-14
refactors: MAT-22
blocks: MAT-17

## 0. 이번 Track의 목적

이번 track의 목표는 MAT-22에서 만든 업종 마스터 internal bulk upsert API를 `원문 ingest + 즉시 정규화` 구조로 리팩터링하는 것이다.

MAT-22는 다음 흐름을 만들었다.

```text
mate-pipelines / Airflow
-> 나라장터 업종 API 응답을 item 목록으로 정리
-> backend bulk upsert API 호출
-> IndustryMasterUseCase.upsertAll()
-> industries / industry_category_mappings 저장
```

이 방식은 동작하지만 공고 수집 흐름과 다르다. 공고는 나라장터 원문 JSON을 backend가 저장하고, backend가 그 원문을 기준으로 정규화한다.

업종 마스터도 공식 기준 데이터다. 따라서 나라장터 응답 원문을 보존해야 변경 추적, 재처리, 디버깅, 공식 데이터 근거 확인이 가능하다.

이번 track에서 확정한 새 흐름은 다음과 같다.

```text
mate-pipelines / Airflow
-> 나라장터 업종 및 근거법규 API 호출
-> 응답 원문 JSON을 backend raw ingest API로 전달

mate-backend
-> 업종 source payload snapshot 저장
-> 같은 요청 안에서 payloadJson 파싱
-> IndustryMasterUseCase.upsertAll()
-> industries / industry_category_mappings 저장
-> 처리 결과 반환
```

중요한 결정은 하나다.

```text
업종은 Airflow가 별도 process API까지 호출하지 않는다.
backend ingest API 하나가 원문 저장과 즉시 정규화를 함께 처리한다.
```

## 1. 왜 공고와 완전히 똑같이 나누지 않는가

공고 source payload는 다음 특성이 있다.

- 매일 계속 들어온다.
- page가 많다.
- page 안의 일부 공고만 깨질 수 있다.
- 기초금액, 면허제한, 참가가능지역, 첨부파일, AI 파싱 같은 후속 작업이 이어진다.
- 원본 저장과 정규화 처리를 분리하면 재시도와 운영 추적이 쉽다.

반면 업종 마스터는 성격이 다르다.

- 공식 기준 데이터다.
- 변경 빈도가 낮다.
- 전체 목록을 다시 받아도 부담이 작다.
- 응답 구조가 공고보다 단순하다.
- 후속 task chain이 길지 않다.

그래서 업종까지 다음처럼 쪼개면 과하다.

```text
save_industry_source_payload
-> process_industry_source_payload
-> validate_industry_mapping
```

1차에서는 backend API 하나에서 처리한다.

```text
raw ingest request
-> source payload 저장
-> 즉시 정규화
-> 결과 응답
```

단, 나중에 운영자가 특정 snapshot을 재처리해야 할 수 있으므로 내부 구조는 reprocess API를 추가할 수 있게 둔다.

## 2. 도메인 기준

Mate에서 사용자에게는 `업종`이라고 말하지만, 도메인 의미는 `입찰 참가 자격 업종/면허`에 가깝다.

매칭 기준은 업종명이 아니라 나라장터 공식 업종 코드다.

```text
canonical source field = indstrytyCd
backend field          = code
database column        = industries.code
```

`industries`는 나라장터 공식 업종 마스터를 정규화한 테이블이다.

`industry_categories`와 `industry_category_mappings`는 Mate 화면 필터용 대분류를 위한 테이블이다. 나라장터가 직접 주는 분류와 1:1로 같지 않다.

이번 track은 공고별 면허제한을 다루지 않는다. 공고별 면허제한은 나중에 `bid_notice_industries` 또는 자격조건 구조에서 다룬다.

## 3. API 계약

### 3.1 Endpoint

추천 endpoint는 다음과 같다.

```http
POST /internal/v1/nara/industry-master/source-payloads/ingest
Content-Type: application/json
```

이 API는 사용자 화면용 API가 아니다. Airflow/pipelines가 호출하는 내부 수집 계약이다.

기존 공고 source payload endpoint가 `/internal/v1/nara/source-payloads`를 쓰고 있으므로, 업종은 `nara` namespace 아래에서 더 구체적인 resource를 둔다.

### 3.2 Request

request는 원천 수집 metadata와 나라장터 원문 JSON을 함께 보낸다.

```json
{
  "source": "NARA",
  "operation": "getIndstrytyBaseLawrgltInfoList",
  "requestKey": "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02",
  "requestParams": {
    "pageNo": 1,
    "numOfRows": 3000,
    "indstrytyUseYn": "Y"
  },
  "payloadJson": {
    "response": {
      "header": {
        "resultCode": "00",
        "resultMsg": "NORMAL SERVICE."
      },
      "body": {
        "items": [
          {
            "indstrytyCd": "0031",
            "indstrytyNm": "전기공사업",
            "indstrytyClCd": "04",
            "indstrytyClNm": "전기/통신/소방",
            "bsisLawNm": "전기공사업법"
          }
        ],
        "totalCount": 1
      }
    }
  },
  "fetchedAt": "2026-07-02T21:20:00"
}
```

필드 의미는 다음과 같다.

- `source`: 외부 원천. 1차는 `NARA`만 허용한다.
- `operation`: 나라장터 operation 이름. 1차는 `getIndstrytyBaseLawrgltInfoList`만 허용한다.
- `requestKey`: 같은 수집 결과를 중복 전달했는지 판단하기 위한 key.
- `requestParams`: 나라장터 호출에 사용한 파라미터.
- `payloadJson`: 나라장터 응답 원문.
- `fetchedAt`: Airflow가 원천 API 응답을 받은 시각.

### 3.3 Response

응답은 원문 저장 결과와 정규화 결과를 함께 반환한다.

```json
{
  "sourcePayloadId": 12,
  "requestKey": "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02",
  "status": "PROCESSED",
  "receivedItemCount": 2916,
  "processedItemCount": 2916,
  "failedItemCount": 0,
  "insertedCount": 12,
  "updatedCount": 2904,
  "skippedCount": 0
}
```

`IndustryMasterUseCase.upsertAll()`이 insert/update/skip을 이미 반환하면 그대로 사용한다. 현재 result가 더 단순하면 `processedItemCount` 중심으로 먼저 반환하고 세부 count는 후속으로 둔다.

## 4. 저장 구조

업종 원문 snapshot 테이블을 추가한다.

추천 이름은 다음과 같다.

```text
industry_source_payloads
```

추천 컬럼은 다음과 같다.

```sql
id BIGSERIAL PRIMARY KEY
source VARCHAR(30) NOT NULL
operation VARCHAR(100) NOT NULL
request_key VARCHAR(200) NOT NULL UNIQUE
request_params JSONB NOT NULL
payload_json JSONB NOT NULL
status VARCHAR(30) NOT NULL
fetched_at TIMESTAMPTZ NOT NULL
processed_at TIMESTAMPTZ
item_count INTEGER NOT NULL DEFAULT 0
processed_item_count INTEGER NOT NULL DEFAULT 0
failed_item_count INTEGER NOT NULL DEFAULT 0
error_message VARCHAR(1000)
created_at TIMESTAMPTZ NOT NULL
updated_at TIMESTAMPTZ NOT NULL
```

1차 상태값은 단순하게 간다.

```text
RECEIVED
PROCESSED
FAILED
```

업종은 공고처럼 page 안의 일부 item 실패를 별도 DB failure row로 관리하지 않는다. 대신 다음 정책을 쓴다.

```text
payload envelope가 깨짐 -> FAILED
필수 item 필드가 깨짐 -> FAILED
정규화 성공 -> PROCESSED
같은 requestKey 재전송 -> 기존 결과 반환 또는 idempotent no-op
```

`PARTIALLY_PROCESSED`는 이번 track에서 쓰지 않는다. 업종 마스터는 실패하면 전체를 고쳐 다시 수집하는 편이 운영상 단순하다.

## 5. Idempotency 정책

`requestKey`는 unique로 둔다.

같은 `requestKey`가 다시 오면 기본 정책은 다음을 추천한다.

```text
이미 PROCESSED -> 기존 sourcePayloadId와 결과 반환
이미 FAILED -> 409 Conflict 또는 기존 실패 결과 반환
처리 중 상태 없음 -> 이번 track에서는 고려하지 않음
```

업종 ingest는 한 요청 안에서 원문 저장과 즉시 정규화를 처리하므로 `PROCESSING` 상태는 1차에서 두지 않아도 된다.

단, 구현 중 transaction 경계 때문에 `RECEIVED`가 남을 수 있다면 `RECEIVED` 재처리 정책을 명확히 해야 한다. 1차 추천은 한 transaction 안에서 저장과 정규화까지 완료해 중간 상태를 남기지 않는 것이다.

## 6. 정규화 정책

backend는 `payloadJson`에서 나라장터 item 목록을 파싱한다.

추천 parser 이름은 다음과 같다.

```text
NaraIndustryMasterPayloadParser
```

parser는 다음을 수행한다.

- 나라장터 resultCode/resultMsg 확인
- body.items 배열 추출
- item별 업종 코드/명/분류/근거법규 필드 추출
- `IndustryMasterUpsertCommand`로 변환 가능한 중간 result 생성
- item count 계산

필수 필드는 다음이다.

```text
indstrytyCd -> code
indstrytyNm -> name
```

nullable로 받을 수 있는 필드는 다음이다.

```text
classificationCode
classificationName
baseLawName
baseLawArticle
baseLawUrl
relatedRegulation
includedLicenseText
registeredAt
changedAt
```

Mate 대분류는 나라장터 원문에 직접 들어 있는 값이 아니다.

따라서 이번 track의 대분류 매핑 정책은 다음 중 기존 MAT-7/MAT-22 구현과 호환되는 쪽으로 간다.

```text
1차 기본값: categoryCodes가 없으면 ETC
자동 매핑 테이블/룰이 이미 있으면 parser 이후 application service에서 적용
존재하지 않는 categoryCode가 생기는 흐름은 만들지 않음
```

pipelines는 대분류를 최종 확정하지 않는다.

## 7. Layering 방향

web adapter는 원문 ingest 요청을 application command로 넘기는 얇은 경계다.

추천 흐름은 다음과 같다.

```text
IndustryMasterSourcePayloadController
-> IndustryMasterSourcePayloadIngestRequest.toCommand()
-> IndustryMasterSourcePayloadIngestionUseCase.ingest()
-> industry source payload 저장
-> NaraIndustryMasterPayloadParser.parse(payloadJson)
-> IndustryMasterUseCase.upsertAll(commands)
-> source payload 상태 PROCESSED/FAILED 기록
-> IndustryMasterSourcePayloadIngestResponse
```

구현할 때 기존 MAT-22 파일을 그대로 살릴지, 이름을 바꿀지는 실제 코드 수정 slice에서 결정한다. 다만 최종 public class 이름은 bulk upsert가 아니라 source payload ingest 의미를 가져야 한다.

## 8. 기존 MAT-22와의 관계

MAT-22는 완료된 1차 구현 이력으로 둔다.

이번 track은 MAT-22를 되돌리는 작업이 아니라, 새 이슈와 새 commit으로 API 계약을 더 나은 방향으로 리팩터링하는 작업이다.

구현 agent는 다음을 확인한다.

- MAT-22의 `/internal/v1/industries/bulk-upsert` API를 유지할지 제거할지.
- 유지한다면 사용처가 없는 internal legacy API가 되어 혼란이 생기지 않는지.
- 제거한다면 controller/request/response/test 이름과 OpenAPI 문서를 새 계약으로 정리할지.

추천은 1차에서 제거 또는 교체다. 아직 pipelines가 bulk upsert API에 강하게 의존하기 전이므로, 두 internal API를 동시에 둘 이유가 약하다.

## 9. MAT-17과의 계약

MAT-17 pipelines 구현은 MAT-23 완료 후 다음 흐름으로 맞춘다.

```text
collect_nara_industry_master
-> 나라장터 getIndstrytyBaseLawrgltInfoList 호출
-> response JSON 원문 보존
-> POST /internal/v1/nara/industry-master/source-payloads/ingest
-> response count/status 로깅
```

pipelines가 하지 않는 일은 다음과 같다.

- `industries` 테이블 직접 write
- Mate 대분류 최종 확정
- 나라장터 item을 backend command 형태로 직접 정규화
- 별도 process API 호출

pipelines는 수집과 전달에 집중한다.

## 10. 비범위

이번 track에서 하지 않는다.

- Airflow DAG/client 구현
- 사용자 화면용 업종 필터 조회 API
- 관리자 업종 추가/수정/삭제/restore API
- 관리자 대분류 수동 보정 API
- 공고별 면허제한 API 수집
- `bid_notice_industries` 저장
- 회사 보유 업종 입력 모델
- 운영자용 reprocess API
- 공고 source payload 구조 변경

## 11. 테스트 기준

focused test로 다음을 검증한다.

- raw payload ingest request가 성공하면 source payload snapshot이 저장된다.
- 저장된 payloadJson에서 업종 item이 파싱된다.
- parser 결과가 `IndustryMasterUseCase.upsertAll()`로 전달된다.
- 정상 요청 응답에 sourcePayloadId, requestKey, status, count가 포함된다.
- 같은 requestKey 재전송 시 중복 snapshot이 생기지 않는다.
- 나라장터 resultCode 실패 또는 envelope 오류는 FAILED로 기록된다.
- 필수 업종 코드/명이 없는 payload는 실패한다.
- 기존 industry master service/persistence regression이 계속 통과한다.

가능하면 parser unit test, application service integration test, controller test를 분리한다.

## 12. 구현 Slice 제안

implement workflow는 한 번에 크게 갈아엎지 말고 다음 slice로 나눠 진행한다.

### Slice 1. API 계약과 저장 테이블

- `industry_source_payloads` migration 추가
- ingest request/response DTO 추가
- controller path와 response skeleton 추가
- 기존 MAT-22 bulk upsert API 제거/대체 여부 결정

### Slice 2. 원문 저장 use case

- `IndustryMasterSourcePayloadIngestionUseCase` 추가
- requestKey idempotency 처리
- 원문 snapshot 저장 adapter 추가
- 저장 성공/중복 요청 테스트

### Slice 3. 나라장터 업종 payload parser

- `NaraIndustryMasterPayloadParser` 추가
- 정상 payload, 빈 items, resultCode 실패, 필수 필드 누락 테스트
- parser result를 application command로 변환

### Slice 4. 즉시 정규화 연결

- ingest service에서 parser와 `IndustryMasterUseCase.upsertAll()` 연결
- 성공 시 status `PROCESSED`
- 실패 시 status `FAILED`와 errorMessage 기록
- controller/application regression 테스트

### Slice 5. MAT-17 handoff 정리

- pipelines agent가 호출할 endpoint, request sample, response sample 정리
- `tasks/implement.md`의 Handoff Summary에 backend 계약을 짧게 남김

## 13. 구현 Agent 시작 전 확인

구현 agent는 작업 시작 전에 다음을 사용자에게 확인한다.

```text
이번 slice 코드는 사용자가 직접 칠까요, 아니면 agent가 완성할까요?
```

구현 agent는 사용자가 직접 코드를 치겠다고 하면 다음 형식으로 진행한다.

```text
1. 수정할 파일
2. 왜 필요한지
3. 작성할 코드
4. 작성 후 확인할 테스트
```

## 14. 승인 상태

사용자와 design workflow에서 다음 결정을 승인했다.

- 업종은 raw payload 원문을 backend로 전달한다.
- backend는 원문 snapshot을 저장한다.
- backend는 같은 요청 안에서 즉시 정규화한다.
- Airflow는 업종에 대해 별도 process API를 호출하지 않는다.
- MAT-22는 완료 이력으로 유지하고, MAT-23에서 새 commit으로 리팩터링한다.
