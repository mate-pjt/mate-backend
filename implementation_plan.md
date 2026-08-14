# MAT-97 실데이터 기준 공고 표시·구매품목 파싱 결함 보완

```yaml
status: approved
readiness: ready
active_track: MAT-97-bid-notice-real-data-fixes
linear_issue: MAT-97
repos:
  - mate-backend
workflow: implement
phase: approved
owner: orchestrator
baseline: origin/main
database_migration: required
```

## 1. 배경과 목표

MAT-91 병합 후 실제 나라장터 공고를 새로 수집해 공개·관리자 화면을 확인하면서 원천 필드와 Mate 저장·응답 사이의 결함을 발견했다.

- 공고 원문에는 게시일시, 자격등록마감, 계약방법, 낙찰방법과 낙찰하한율이 있지만 일부 값이 저장·조회되지 않는다.
- 구매품목 원문의 실제 단가와 납품조건 필드는 `uprc`, `dlvryCndtnNm`인데 기존 parser가 이를 읽지 않는다.
- 관리자 공고 API가 면허제한 수집 상태를 직접 제공하지 않아 제한 없음, 수집 전, 실패를 화면에서 구분하기 어렵다.
- 구매품목 수동 수집 claim 응답이 내부 enum을 공개 계약에 직접 노출한다.

이번 작업은 실제 공식 응답에 맞춰 이 결함을 수정하고, 기존 보존 원문에서 복구 가능한 값을 backfill한다.

## 2. 공고 표시 메타데이터

나라장터 공고 목록 item에서 다음 필드를 정규화한다.

- `bidNtceDt`: 공고 게시일시
- `bidQlfctRgstDt`: 입찰참가자격등록 마감일시
- `cntrctCnclsMthdNm`: 계약방법
- `sucsfbidMthdNm`: 낙찰방법
- `sucsfbidLwltRate`: 낙찰하한율

필수 필드는 누락·타입·지원값을 엄격하게 검증하고, 선택 필드는 빈 문자열을 `null`로 정규화한다. 낙찰하한율은 0 이상 100 이하, 소수점 세 자리 이하만 허용한다. 잘못된 값은 해당 item 오류로 격리하고 임의 기본값으로 저장하지 않는다.

저장 최신성은 기존 `sourceVersionAt` 조건을 유지한다. 오래되거나 동일한 원문이 최신 공고 값을 덮어쓰지 않는다.

## 3. 기존 데이터 복구

Flyway migration은 보존된 공고 목록 원문 중 해당 공고의 최신 원문 item을 선택해 기존 결측값만 복구한다.

- 원문 JSON 배열이 아닌 데이터는 안전하게 제외한다.
- 날짜, enum, 숫자 형식을 SQL에서 검증한 뒤 변환한다.
- 값이 없거나 검증되지 않은 경우 추측해서 채우지 않는다.
- 공사 발주 지역은 공사 공고 원문의 `cnstrtsiteRgnNm`만 사용한다.

## 4. 낙찰하한율 공개 계약

목록과 상세 응답은 값과 제공 상태를 함께 반환한다.

```text
값 존재  -> lowerBoundRate=<value>, lowerBoundRateStatus=PROVIDED
값 없음  -> lowerBoundRate=null, lowerBoundRateStatus=NOT_PROVIDED
```

`NOT_PROVIDED`는 수집 실패를 의미하지 않는다. 나라장터 공고 목록 원문이 해당 값을 제공하지 않았다는 뜻이다.

## 5. 구매품목 필드 보완

구매품목 parser는 공식 응답의 실제 필드를 우선 사용하고 기존 호환 alias를 유지한다.

```text
단가       -> uprc, unitPrice, unitPrc
납품조건   -> dlvryCndtnNm, dlvrCndtn, deliveryCondition
```

단가가 저장되면 기존 조회 집계가 품목별 단가, 총금액과 단가 범위를 계산한다. 숫자 형식과 원문 key 검증 계약은 변경하지 않는다.

## 6. 관리자와 내부 API 경계

- 관리자 공고 목록과 관리 요약에 `licenseLimitStatus`를 추가한다.
- 값이 없으면 `UNKNOWN`으로 반환하며 빈 업종 목록만 보고 제한 없음으로 추정하지 않는다.
- 구매품목 수동 수집 claim 응답의 `sourceOperation`은 내부 enum 객체가 아니라 공식 API operation 문자열로 반환한다.

## 7. 비목표

- MAT-95의 업종 마스터 허용 관계 보강
- MAT-96의 나라장터 상세 메타데이터 전수 보강
- 관리자 화면 디자인 변경
- Collection Run, 공통 Job, processing token 계약 변경
- 원문 JSON 공개

## 8. 검증

- Flyway 전체 migration과 jOOQ 정합성
- Kotlin production/test compile
- Spring Context 시작
- 관련 parser와 공개·관리자 API 회귀
- 전체 테스트와 JaCoCo gate
- ktlintCheck
- git diff --check
- workflow check

테스트 시나리오와 반례는 구현 계획에 고정하지 않고 실제 production diff와 계약을 기준으로 독립 판단한다.
