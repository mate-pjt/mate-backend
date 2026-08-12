# MAT-93 선택형 예비가격 상세 행 정상 처리

```yaml
status: approved
readiness: ready
active_track: MAT-93-optional-reserve-price-detail
linear_issue: MAT-93
repo: mate-backend
workflow: implement
phase: approved
owner: implement
baseline: origin/main@c9b96f9
database_migration: required
```

## 1. 발견 배경

실제 `mate-bid-result-backfill` E2E에서 공사 예비가격 상세 원문이 다음처럼 도착했다.

```json
{
  "plnprc": "44216598",
  "totRsrvtnPrceNum": "1",
  "compnoRsrvtnPrceSno": "",
  "bsisPlnprc": "",
  "drwtYn": "N"
}
```

현재 `ReservePriceNormalizer`는 총예가건수, 복수예가순번, 기초예정가격을 모두 필수값으로 간주하므로 정상 원문을 item failure로 처리한다. 조달청 「나라장터 낙찰정보서비스 1.1」 명세에서는 세 필드가 모두 선택 항목이며, 공식 외자 예제에도 세 값이 비어 있는 정상 응답이 있다.

## 2. 승인 계약

- 예정가격·기초금액 등 결과 공통 메타데이터와 복수예비가격 후보 행을 분리해 해석한다.
- `compnoRsrvtnPrceSno`와 `bsisPlnprc`는 둘 다 존재하거나 둘 다 없어야 한다.
- 둘 다 없으면 후보가 없는 정상 metadata-only 행이다. 가짜 순번이나 0원 후보를 만들지 않는다.
- 후보 행이 존재할 때에는 기존의 중복·누락 sequence 완결성 검증을 유지한다.
- `totRsrvtnPrceNum`은 선택값이다. 존재하면 0..15를 검증하고 source-declared 값으로 저장한다. 후보 행이 존재하는 경우에는 1 이상이어야 한다.
- 선언 건수가 없고 후보가 있으면 실제 후보 행 수를 완결성 검산에만 사용하되 DB의 declared count는 null로 보존한다.
- metadata-only whole set은 후보 목록을 빈 목록으로 원자 교체하면서 공통 메타데이터를 저장한다.
- candidate 행과 metadata-only 행이 한 target에 섞이면 원문 계약 모순으로 영구 실패한다.
- 기존 Job token, 최신성, 멱등성, whole-set 교체 transaction은 유지한다.

## 3. 구현 범위

### DB

V42 migration에서 reserve staging의 `sequence_no`, `candidate_price`, `declared_reserve_price_count`를 nullable로 확장하고 pair·범위 check constraint를 다시 정의한다. 결과 projection의 선언 건수는 원천의 정상 `0`을 보존하도록 0..15로 확장한다. 최종 `bid_notice_result_reserve_prices`의 후보 행 계약은 변경하지 않는다.

### Parser와 command

`NaraBidResultReservePriceItem`이 nullable sequence/candidate/declared count를 표현하도록 확장한다. Normalizer는 optional 값을 읽고 pair 계약을 검증한다. persistence command와 staging writer는 nullable 값을 손실 없이 전달한다.

### Whole-set finalizer

- candidate set: sequence가 1부터 expected count까지 완결적인지 검증하고 후보를 교체한다.
- metadata-only set: 정확히 한 행만 허용하고 기존 후보를 모두 soft delete한 뒤 공통 메타데이터만 반영한다.
- 공통값, source version, fingerprint 불변식은 기존대로 유지한다.

## 4. 비목표

- 공개 결과 API 응답 구조 변경
- 누락 값을 0 또는 임의 순번으로 보정
- 나라장터 원문 수정
- Pipeline 호출 흐름 변경

## 5. 검증

- Flyway V1..V42와 jOOQ 생성 정합성
- Kotlin compile, Spring Context, 전체 기존 테스트와 JaCoCo
- 공식 정상 후보 행과 metadata-only 행 처리
- 불완전 pair, 혼합 set, sequence 중복·누락 거부
- 실제 E2E 원문 재처리 후 Job 및 공개 결과 API 확인
- ktlint, git diff check, workflow check
