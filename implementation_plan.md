# MAT-95 업종 마스터 허용 관계 정규화 및 공고 면허제한 보강

```yaml
status: approved
readiness: ready
active_track: MAT-95-industry-inclusion-relations
linear_issue: MAT-95
repos:
  - mate-backend
workflow: design
phase: approved
owner: orchestrator
baseline: origin/main@3122427
database_migration: required
```

## 1. 배경과 목표

현재 Backend는 나라장터의 두 공식 원천을 서로 독립적으로 저장한다.

- 업종 마스터 API의 업종 코드·이름은 `industries`에 저장하지만 `inclsnLcns`는 `included_license_text` 원문 문자열로만 보존한다.
- 공고 면허제한 API의 `permsnIndstrytyList`는 공고별 요구조건과 허용 업종으로 정규화한다.

실제 `5246 식품판매업(집단급식소식품판매업)` 공고에서는 공고 면허제한 API가 15개 업종을 제공했지만, 업종 마스터의 `inclsnLcns`와 나라장터 화면은 17개를 표시했다. 누락된 `4013`, `5211`은 개별 공고 예외가 아니라 업종 마스터가 정의한 공식 호환 관계다.

이번 작업은 `inclsnLcns`를 일반적인 업종 간 허용 관계로 정규화하고, 공고 API의 직접 결과를 훼손하지 않은 채 공고별 최종 허용 업종을 보강하는 것이 목표다.

## 2. 확정된 원칙

- 업종별 예외 코드를 하드코딩하지 않는다.
- 나라장터 홈페이지 내부 `.do` API를 운영 의존성으로 사용하지 않는다.
- 공식 `업종및근거법규서비스`의 `inclsnLcns`만 보강 관계의 원천으로 사용한다.
- 공고 면허제한 API가 직접 제공한 값은 원천 정규화 결과로 그대로 보존한다.
- 마스터 보강 결과는 공고별 스냅샷으로 저장하고 직접 원천과 섞지 않는다.
- 공고별 스냅샷은 적용 당시의 업종 마스터 관계와 source payload를 가리킨다.
- 업종 마스터가 나중에 바뀌어도 과거 공고를 조회하는 순간 몰래 바꾸지 않는다.
- 기존 공고 갱신은 명시적인 bounded backfill로 수행한다.
- 활성 업종 마스터에서 찾을 수 없는 관계 코드는 활성 업종으로 승격하지 않고 `LEGACY_COMPATIBLE`로 구분한다.
- 업종 마스터가 비어 있거나 관계가 아직 동기화되지 않았으면 공고 API가 직접 제공한 결과만 유지한다.

## 3. 현재 코드와 변경 경계

현재 `NaraIndustryMasterPayloadParser`는 `inclsnLcns`를 문자열로만 전달하고, `IndustryMasterPersistenceAdapter`는 이를 `industries.included_license_text`에 저장한다.

현재 `BidNoticeLicenseLimitSourcePayloadPersistenceAdapter`는 다음을 한 transaction에서 처리한다.

```text
공고 요구조건 저장
-> 공고 API 허용 업종 저장
-> bid_notice_industries 검색 색인 동기화
```

공개 목록·상세와 업종 필터는 최신 면허제한 요구조건 및 허용 업종을 읽는다. 별도의 회사-공고 추천 use case는 아직 없으므로 이번 작업에서 존재하지 않는 추천 API를 만들지는 않는다. 대신 공개 조회, 검색 색인과 이후 추천이 함께 사용할 수 있는 최종 업종 코드 계약을 한 곳에 둔다.

## 4. `inclsnLcns` 정규화

공식 원문 형식은 다음과 같다.

```text
[순번^허용업종코드^허용업종명^기준업종코드^기준업종명],...
```

예를 들어 기준 업종 `5246`의 관계는 `5246`을 요구하는 공고에 대신 허용되는 업종 코드와 이름을 제공한다.

신규 순수 parser가 각 bracket group을 다음 값으로 변환한다.

```text
sequenceNo
sourceIndustryCode
sourceIndustryName
includedIndustryCode
includedIndustryName
```

검증 규칙은 다음과 같다.

- null 또는 blank는 관계 0건이다.
- 각 group은 정확히 5개 token이어야 한다.
- 순번은 양의 정수이고 한 item 안에서 중복되지 않아야 한다.
- 업종 코드와 이름은 비어 있을 수 없다.
- group의 기준 업종 코드는 현재 item의 `indstrytyCd`와 일치해야 한다.
- 같은 허용 업종 코드가 같은 내용으로 반복되면 한 건으로 정규화한다.
- 같은 코드가 다른 이름이나 다른 의미로 반복되면 원천 모순으로 보고 해당 업종 source payload 처리를 실패시킨다.
- 형식을 추측하거나 부분 문자열만 살려서 저장하지 않는다.

기존 `included_license_text`는 원문 증거로 계속 보존한다.

## 5. 업종 관계 데이터 모델

신규 `industry_inclusion_relations` 테이블을 추가한다.

```text
id
source_industry_id
source_payload_id
sequence_no
included_industry_code
included_industry_name
created_at
updated_at
deleted_at
```

주요 계약은 다음과 같다.

- `source_industry_id`는 `inclsnLcns`를 가진 기준 업종을 가리킨다.
- `source_payload_id`는 이 관계를 확인한 `industry_source_payloads` 원문을 가리킨다.
- 허용 대상은 code와 name으로 보존한다. 활성 `industries` row가 없다는 이유로 가짜 활성 업종을 만들지 않는다.
- 현재 활성 여부는 `included_industry_code`와 active `industries.code`의 존재 여부로 판단한다.
- 기준 업종별 현재 관계 집합을 whole-set으로 동기화한다.
- 최신 원문에서 사라진 관계는 soft delete하고, 다시 나타난 관계는 복구한다.
- 활성 `(source_industry_id, included_industry_code)`는 한 건만 허용한다.

업종 row와 해당 업종의 관계 집합은 `IndustryMasterService`의 같은 쓰기 transaction에서 저장한다. 원문 파싱은 transaction 밖에서 끝내고, 관계 파싱이 실패하면 업종과 관계를 일부만 저장하지 않는다.

## 6. 공고별 마스터 보강 스냅샷

공고 API가 직접 제공한 `bid_notice_license_limit_allowed_industries`는 원천 정규화 결과이므로 의미를 변경하지 않는다.

신규 `bid_notice_license_limit_inclusion_snapshots` 테이블을 추가한다.

```text
id
requirement_id
industry_inclusion_relation_id
industry_source_payload_id
industry_id nullable
industry_code
industry_name
reference_status
created_at
updated_at
deleted_at
```

`reference_status`는 다음 두 값만 가진다.

```text
ACTIVE              현재 active 업종 마스터와 code가 일치함
LEGACY_COMPATIBLE   공식 관계에는 있지만 현재 active 업종 마스터에는 없음
```

공고 면허제한 정규화 시 각 요구조건의 업종 코드로 현재 업종 관계를 조회한다.

```text
공고 API 직접 허용 업종
+ 적용 시점 업종 마스터 관계 스냅샷
= 공고의 최종 허용 업종
```

직접 원천과 마스터 스냅샷에 같은 코드가 있어도 저장 원천은 각각 유지한다. 공개 응답과 검색에서는 code 기준으로 한 번만 노출하고, 내부 read model은 `NOTICE_API`, `INDUSTRY_MASTER` 출처 집합을 함께 제공한다.

마스터 관계가 0건이거나 아직 동기화되지 않았다면 스냅샷 0건으로 정상 처리하며 직접 원천을 유지한다.

## 7. 저장과 동시성

면허제한 finalizer의 기존 `REQUIRES_NEW` 경계를 유지한다.

```text
processing token 검증
-> 대상 공고 행을 안정된 순서로 잠금
-> 공고 API 요구조건·허용 업종 저장
-> 현재 업종 마스터 관계 조회
-> 공고별 마스터 스냅샷 whole-set 교체
-> 최종 active 업종 검색 색인 동기화
-> Job terminal 확정
```

`bid_notice_industries`에는 active 업종과 연결된 최종 코드만 색인한다. `LEGACY_COMPATIBLE` 코드는 상세·코드 검색에는 사용할 수 있지만, 선택할 수 없는 active 회사 업종으로 만들지는 않는다.

같은 공고의 신규 면허제한 처리와 backfill이 동시에 실행될 수 있으므로 두 경로 모두 공고 행 잠금을 사용한다. backfill은 잠금 후에도 처리 대상이 여전히 해당 공고의 최신 면허제한 요구조건인지 재확인한다. 오래된 요구조건의 backfill이 최신 검색 색인을 되돌리지 못하게 한다.

## 8. 기존 공고 backfill API

기존 공고를 재수집하지 않고 현재 업종 관계로 보강하기 위한 bounded 내부 API를 추가한다.

```http
POST /internal/v1/industry-inclusion-reconciliations
```

요청:

```json
{
  "afterRequirementId": null,
  "limit": 200
}
```

응답:

```json
{
  "isSuccess": true,
  "data": {
    "processedRequirementCount": 200,
    "updatedSnapshotCount": 34,
    "nextRequirementId": 1820,
    "hasMore": true
  }
}
```

- `limit`은 1 이상 500 이하만 허용한다.
- 최신 active 면허제한 요구조건만 처리한다.
- 한 요청이 전체 공고를 긴 transaction으로 잠그지 않는다.
- 같은 cursor 범위를 재실행해도 결과가 수렴하도록 whole-set 교체한다.
- 잘못된 입력은 `C001`, 저장 불변식 위반은 `C006`으로 처리한다.
- 기존 internal API 보안 계약과 `CommonResponse<T>`를 사용한다.

## 9. 조회와 검색 계약

공개 목록·상세에서 사용하는 최종 업종은 다음 세 집합의 합집합이다.

```text
요구 업종
공고 API 직접 허용 업종
업종 마스터 보강 스냅샷
```

응답의 업종 항목에는 기존 code, name, mappedToMaster를 유지하고 다음 정보를 추가한다.

```text
referenceStatus: ACTIVE | LEGACY_COMPATIBLE | UNMAPPED
sources: NOTICE_API | INDUSTRY_MASTER의 중복 없는 목록
```

- 공고 API 값이 마스터에 매핑되지 않은 경우는 `UNMAPPED`다.
- 마스터가 공식 관계로 제공했지만 active 업종이 없는 경우만 `LEGACY_COMPATIBLE`다.
- 동일 코드는 한 번만 노출하고 출처만 합친다.
- 업종 코드 필터는 세 집합을 같은 기준으로 검색한다.
- 관리자 필터도 공개 검색과 동일한 최종 집합을 사용한다.
- 미래 회사 추천은 별도 해석을 만들지 않고 이 최종 코드 계약을 사용한다.

## 10. 오류와 엣지 케이스

- malformed `inclsnLcns`: source payload `FAILED`, 업종·관계 저장 없음
- 기준 업종 코드 불일치: source payload `FAILED`
- active 대상 업종 없음: 실패가 아니라 `LEGACY_COMPATIBLE`
- 업종 관계 미동기화: 직접 공고 데이터만 정상 사용
- 직접 원천과 마스터 관계 중복: 최종 응답 한 건, 출처 둘 다 유지
- soft-deleted 업종: active 업종으로 복구하지 않고 legacy 호환으로 처리
- 오래된 면허제한 source payload: 최신 공고 스냅샷과 검색 색인을 덮어쓰지 않음
- backfill 중 신규 면허제한 확정: 공고 잠금과 최신성 재검사로 직렬화
- 관계 저장 또는 스냅샷 저장 실패: 해당 쓰기 transaction 전체 rollback

## 11. 구현 Slice

### Slice 1: `mat-95-industry-inclusion-relations`

업종 source payload의 `inclsnLcns`를 검증·정규화하고 `industry_inclusion_relations`를 업종 마스터와 함께 저장한다. 이 Slice만으로 업종 수집 API와 DB 관계 저장이 실행 가능한 상태가 된다.

### Slice 2: `mat-95-license-limit-inclusion-snapshot`

신규 면허제한 처리 시 업종 관계를 공고별 snapshot으로 저장하고, 공개 목록·상세·업종 검색·관리자 필터가 동일한 최종 업종 집합을 사용하도록 연결한다.

### Slice 3: `mat-95-industry-inclusion-backfill`

기존 최신 면허제한 요구조건을 bounded batch로 보강하는 internal reconciliation API와 동시성 방어를 완성한다.

각 Slice는 Spring Context가 시작되고 해당 단계의 공개된 production 경로가 실행 가능한 상태로 끝낸다. 임시 Bean이나 다음 Slice를 전제로 한 깨진 endpoint를 만들지 않는다.

## 12. 비목표

- 업종별 수동 예외 목록
- 나라장터 내부 웹 API 호출
- 업종 마스터 full sync 완결성 자체의 재설계
- 존재하지 않는 회사-공고 추천 API 신규 구현
- 관리자 화면 구현
- 과거 시점별 업종 관계 이력 조회 API
- 공고 면허제한 원문 재수집

## 13. 검증

- Flyway 전체 migration과 jOOQ 생성 모델 정합성
- Kotlin production/test compile
- Spring Context 시작
- 업종 마스터 수집과 면허제한 비동기 Job 회귀
- 공개 목록·상세·검색 및 관리자 필터 회귀
- bounded backfill 반복 실행과 최신성 불변식 확인
- 전체 테스트와 JaCoCo gate
- ktlintCheck
- git diff --check
- workflow check

테스트 파일, 구체적인 반례와 테스트 매트릭스는 설계안에 고정하지 않고 production 계약과 실제 diff를 기준으로 독립적으로 판단한다.
