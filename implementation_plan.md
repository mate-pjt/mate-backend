# 공고 면허제한 원본 수신/정규화/색인 설계안

status: approved
active_track: MAT-9-bid-notice-license-limit-normalization
linear_issue: MAT-9
parent_issue: MAT-16
repo: mate-backend
phase: ready-for-implement

## 0. 이번 Track의 목적

이번 track의 목표는 `mate-pipelines`가 나라장터 면허제한 API에서 가져온 원본 JSON을 backend로 전달했을 때, backend가 그 원본을 저장하고 Mate 도메인 구조로 정규화하는 것이다.

전체 흐름은 다음과 같다.

```text
Airflow
-> 나라장터 getBidPblancListInfoLicenseLimit 호출
-> backend internal ingest API 호출
-> backend 원본 JSON 저장
-> 제한그룹/요구조건/허용업종 정규화
-> 공고-업종 검색 색인 생성
```

여기서 중요한 점은 `bid_notice_industries`가 원본 데이터가 아니라는 것이다. 이 테이블은 공고 목록 필터와 추천 후보 조회를 빠르게 하기 위해, 면허제한 조건 모델에서 파생되는 검색용 색인이다.

## 1. 도메인 기준

공고 면허제한은 "이 공고에 참여하려면 어떤 업종이나 면허가 필요한가"를 나타낸다.

나라장터 면허제한 API는 단순 업종 목록이 아니라 조건 구조를 내려준다.

```text
서로 다른 lmtGrpNo = OR
같은 lmtGrpNo 안의 여러 lmtSno = AND
permsnIndstrytyList = 해당 요구조건을 대신 만족할 수 있는 OR 후보
indstrytyMfrcFldList = 건설업 주력분야 조건 원문
```

예를 들어 다음 응답은:

```text
group 1 / seq 1 / 정보통신공사업
group 1 / seq 2 / 소프트웨어사업자
group 1 / seq 3 / 초경량비행장치사용사업
```

다음처럼 해석한다.

```text
정보통신공사업 AND 소프트웨어사업자 AND 초경량비행장치사용사업
```

반대로 그룹이 나뉘면:

```text
group 1 / 금속창호ㆍ지붕건축물조립공사업
group 2 / 토목공사업, allowed 토목건축공사업
```

다음처럼 해석한다.

```text
금속창호ㆍ지붕건축물조립공사업
OR
(토목공사업 OR 토목건축공사업)
```

자세한 도메인 기준은 `mate-docs/docs/domain/bid-notice-license-limit.md`를 따른다.

검증 샘플은 `outputs/nara-sample-flow/nara_sample_flow_20260705_095729.md`에 있다.

## 2. 이번 Track에서 하는 것

이번 track에서 backend가 담당할 범위는 다음이다.

- 면허제한 원본 ingest HTTP API 추가
- 면허제한 source payload 저장
- source payload 처리 상태 관리
- 나라장터 면허제한 row 파싱
- 제한그룹 저장
- 제한요구조건 저장
- 허용 대체 업종 저장
- 주력분야 원문 저장
- 업종 마스터와 code-first 매핑
- 매핑된 업종으로 `bid_notice_industries` 검색 색인 생성
- 처리 실패/부분 실패 기록

## 3. 이번 Track에서 하지 않는 것

이번 track에서 하지 않는 것은 다음이다.

- 회사가 실제로 참가 가능한지 법적으로 확정 판정하지 않는다.
- 회사 보유 면허/업종 프로필과 매칭하지 않는다.
- 주력분야 단위의 정확한 참가 가능 판정은 하지 않는다.
- 공고 목록 조회 API에 업종 필터를 붙이지 않는다.
- 관리자 화면/API를 만들지 않는다.
- 첨부파일/AI 파싱 결과와 합치지 않는다.
- 참가가능지역 조건 모델은 이번 track에서 만들지 않는다.

즉 이번 작업은 "공고 면허제한을 원본 의미를 잃지 않게 저장하고, 업종 필터에 쓸 색인까지 만든다"가 목표다.

## 4. Internal API 설계

pipelines가 호출할 internal API를 추가한다.

```http
POST /internal/v1/nara/bid-notice-license-limits/source-payloads/ingest
```

요청 body는 source payload 계열과 같은 모양을 따른다.

```json
{
  "source": "NARA",
  "operation": "getBidPblancListInfoLicenseLimit",
  "requestKey": "NARA:getBidPblancListInfoLicenseLimit:bidNtceNo=R25BK00937461:bidNtceOrd=000",
  "requestParams": {
    "inqryDiv": "2",
    "bidNtceNo": "R25BK00937461",
    "bidNtceOrd": "000",
    "pageNo": 1,
    "numOfRows": 100,
    "type": "json"
  },
  "payloadJson": {
    "response": {
      "header": {},
      "body": {}
    }
  },
  "fetchedAt": "2026-07-05T09:57:29+09:00"
}
```

응답은 저장/처리 결과만 간단히 반환한다.

```json
{
  "isSuccess": true,
  "data": {
    "sourcePayloadId": 10,
    "status": "PROCESSED",
    "groupCount": 2,
    "requirementCount": 2,
    "indexedIndustryCount": 3,
    "failedItemCount": 0
  }
}
```

## 5. DB 모델 초안

정확한 컬럼명은 기존 migration 스타일에 맞추되, 의미는 다음을 유지한다.

```text
bid_notice_license_limit_source_payloads
- id
- source
- operation
- request_key
- request_params jsonb
- payload_json jsonb
- fetched_at
- status
- processed_at
- item_count
- success_count
- failed_count
- error_message
- created_at
- updated_at
```

```text
bid_notice_license_limit_groups
- id
- bid_notice_id
- source_payload_id
- group_no
- relation_to_other_groups = OR
- raw_bid_ntce_no
- raw_bid_ntce_ord
- created_at
- updated_at
```

```text
bid_notice_license_limit_requirements
- id
- group_id
- source_payload_id
- sequence_no
- required_industry_id nullable
- raw_license_name
- parsed_license_name
- parsed_license_code
- major_field_raw
- relation_within_group = AND
- mapping_status
- created_at
- updated_at
```

```text
bid_notice_license_limit_allowed_industries
- id
- requirement_id
- industry_id nullable
- raw_industry_name
- parsed_industry_name
- parsed_industry_code
- mapping_status
- relation_within_requirement = OR
- created_at
- updated_at
```

```text
bid_notice_industries
- bid_notice_id
- industry_id
- source_type = LICENSE_LIMIT
- created_at
```

`bid_notice_industries`는 unique key를 둔다.

```text
(bid_notice_id, industry_id, source_type)
```

## 6. 정규화 정책

### 6.1 공고 매칭

원본 row의 `bidNtceNo + bidNtceOrd`로 `bid_notices`를 찾는다.

없으면 source payload는 실패로 처리하지 않는다. 대신 해당 item을 실패 항목으로 기록한다.

이유:

```text
면허제한 수집이 공고 목록 정규화보다 먼저 도착할 수 있다.
이 경우 전체 payload를 실패시키면 재처리가 어려워진다.
```

초기 정책:

```text
공고 없음 -> item failed
정상 row는 계속 처리
payload status = PARTIALLY_PROCESSED
```

### 6.2 업종 매핑

업종 매핑은 code-first로 한다.

```text
lcnsLmtNm = 전기공사업/0037
-> code 0037로 industries 조회
```

코드가 없거나 코드 매칭이 실패하면 이름 단건 매칭을 시도한다.

```text
이름으로 정확히 1건 매칭 -> MATCHED_BY_NAME
이름 후보 여러 건 -> AMBIGUOUS_NAME
매칭 실패 -> UNMAPPED
```

매핑 실패해도 원문 조건은 저장한다. 다만 `bid_notice_industries` 색인에는 매핑된 업종만 넣는다.

### 6.3 payload 상태

상태는 다음을 사용한다.

```text
RECEIVED
PROCESSED
PARTIALLY_PROCESSED
FAILED
```

개별 row 문제는 부분 성공으로 처리한다.

예:

```text
공고 없음
필수 원본키 없음
업종 매핑 실패
```

DB 연결 실패, SQL 오류, 코드 오류는 전체 실패로 본다.

### 6.4 재처리

같은 `requestKey`가 다시 들어오면 멱등 처리한다.

추천 정책:

```text
source payload는 requestKey unique
같은 requestKey 재수신 시 기존 row를 반환하거나 payloadJson을 비교해서 동일하면 no-op
조건 모델은 source payload 처리 시 기존 bid_notice_id 기준 LICENSE_LIMIT 파생 데이터를 교체
```

구현 난이도가 높으면 1차 slice에서는 같은 requestKey duplicate 방지만 먼저 해도 된다.

## 7. 구현 Slice 권장

기능 구현 agent가 실제 slice는 다시 잡아도 되지만, 추천 순서는 다음이다.

### Slice 1. 스키마와 기본 모델

- source payload table
- group table
- requirement table
- allowed industry table
- bid_notice_industries가 없다면 추가
- jOOQ codegen 반영

검증:

- migration 적용
- jOOQ 생성 성공

### Slice 2. 파서와 매핑 로직

- `lcnsLmtNm` 파싱
- `permsnIndstrytyList` 파싱
- `indstrytyMfrcFldList` 원문/간단 구조 파싱
- industry code-first 매핑

검증:

- 샘플 문자열 단위 테스트
- `R25BK00937461`, `R25BK00934857`, `R25BK00934017` 형태 테스트

### Slice 3. ingest use case

- 원본 source payload 저장
- response body items 추출
- 공고 매칭
- 그룹/요구조건/허용업종 저장
- 색인 생성
- 상태 업데이트

검증:

- 정상 payload -> PROCESSED
- 일부 공고 없음 -> PARTIALLY_PROCESSED
- 중복 requestKey -> 멱등

### Slice 4. internal controller

- `/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest`
- 요청 validation
- use case 연결

검증:

- controller integration test
- 잘못된 payload 요청 실패 테스트

## 8. 구현자가 먼저 확인할 파일

최소 확인 파일:

```text
mate-docs/docs/domain/bid-notice-license-limit.md
mate-docs/docs/architecture/source-payload-policy.md
outputs/nara-sample-flow/nara_sample_flow_20260705_095729.md
```

backend 안에서는 기존 패턴을 먼저 찾는다.

```text
industry source payload ingest
source payload status
jOOQ repository
Money/Clock/transaction conventions
```

## 9. 설계상 확정

- 면허제한은 별도 API로 수집한다.
- backend는 원본 JSON을 저장한다.
- backend가 정규화를 담당한다.
- 제한그룹/제한순번 구조를 보존한다.
- 공고 목록 필터를 위해 `bid_notice_industries` 검색 색인을 생성한다.
- 회사 기준 정확한 참가 가능 판정은 후순위다.

## 10. 남은 질문

이번 track 구현 중 결정이 필요한 질문은 크지 않다.

다만 구현자가 실제 기존 스키마를 보고 다음을 조정할 수 있다.

- 기존 `bid_notice_source_payloads`를 확장할지, 면허제한 전용 source payload table을 둘지
- `bid_notice_industries`가 이미 있다면 source_type 컬럼을 추가할지
- 부분 실패 item을 별도 table로 남길지, source payload summary에만 둘지

추천은 다음이다.

```text
면허제한 전용 source payload table
부분 실패 item table은 1차에서 추가
```

운영에서 "어떤 공고 row가 왜 빠졌는지"를 추적해야 하므로 실패 item table은 초기에 넣는 편이 좋다.
