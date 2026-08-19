# MAT-114 물품·용역 분류별 기초금액 원문 처리와 재확인 계약 확장

status: approved
readiness: ready
active_track: MAT-114-base-amount-business-type
linear_issue: MAT-114
repository: mate-backend
parent_issue: MAT-109
workflow: implement
phase: approved
baseline: origin/main@6faaa37
dependency: MAT-110 merged
database_migration: V73

## 1. 목적

MAT-110에서 분리한 기초금액 수집 상태와 공식 값 저장 구조를 공사뿐 아니라 물품·용역까지 확장한다.

현재 Backend는 공사 기초금액만 처리할 수 있다. `bidClsfcNo=0` 한 건을 공고 단위 값으로 저장하고, 자동 재확인과 수동 재수집에서도 업무 유형을 전달하지 않는다. 물품·용역은 하나의 공고에 여러 분류별 기초금액이 올 수 있으므로 기존 공사 계약을 그대로 반복해서는 값을 정확히 식별하거나 완전한 목록을 교체할 수 없다.

이번 작업은 다음 흐름을 하나의 실행 가능한 Backend 단위로 완성한다.

```text
업무 유형이 포함된 원문 접수
-> 공고 업무 유형과 정합성 검증
-> 공사 공고 단위 / 물품·용역 분류 단위 값 정규화
-> 개별 값 최신성 반영
-> 완전한 단건 응답일 때만 전체 목록 교체
-> 수집 상태와 완전 snapshot 증거 갱신
-> 자동 재확인·수동 재수집 응답에 업무 유형 전달
```

## 2. 현재 기준

- `bid_notice_base_amount_collection_states`는 수집 상태와 완전 snapshot 증거를 관리한다.
- `bid_notice_base_amounts`는 `NOTICE` 또는 `CLASSIFICATION` 단위 공식 값을 관리한다.
- 개별 공식 값 최신성은 `sourceInputAt`으로 비교한다.
- 완전한 단건 snapshot의 관찰 시각은 원문을 실제로 받은 `fetchedAt`이며, 근거 원문은 `sourcePayloadId`로 기록한다.
- 공사 A값은 기초금액과 별도 상태·값으로 유지한다.
- 물품·용역 A값은 `NOT_APPLICABLE`이며 이번 작업에서도 수집하지 않는다.
- 원문 Job의 token, lease, terminal callback과 Finalizer의 `REQUIRES_NEW` 트랜잭션 계약은 유지한다.

## 3. 범위

### 포함

- 기초금액 원문 접수와 외부 호출 실패 보고의 `businessType` 계약
- 공통 원문 처리 Job, 기초금액 원문, 자동 재확인 target, 수동 재수집 request의 업무 유형 저장
- 공사 `NOTICE`, 물품·용역 `CLASSIFICATION` 값 정규화와 저장
- 완전한 `BID_NOTICE` 응답의 whole-set 교체
- 기존 물품·용역 공고의 자동 재확인 활성화
- 자동 재확인 target과 수동 claim 응답의 `businessType`
- 기존 공사 수집과 멱등 계약 보존

### 제외

- 공개·관리자 기초금액 조회 API와 상태 표현: MAT-115
- Airflow Window·재확인·수동 수집 호출: MAT-111
- 관리자 화면: MAT-112
- 물품·용역 A값
- 구매품목과 기초금액 분류의 별도 관계 테이블
- 공고 목록, 첨부파일, 구매품목 원문 처리 변경

## 4. 업무 유형 계약

### 4.1 전송 경계와 내부 타입

기초금액 원문 접수 요청과 외부 호출 실패 보고 요청에 `businessType`을 추가한다.

```text
CONSTRUCTION
GOODS
SERVICE
```

- 신규 Pipeline은 항상 값을 명시한다.
- 기존 요청의 필드 누락 또는 `null`은 하위 호환을 위해 `CONSTRUCTION`으로만 해석한다.
- Web DTO에서 application command로 변환된 뒤에는 non-null enum만 사용한다.
- 명시된 알 수 없는 값은 기존 입력 오류 계약으로 거부한다.
- 요청 업무 유형이 공고의 `BidType`, 자동 target 또는 수동 request의 저장 업무 유형과 다르면 정상 중복이나 item 실패로 숨기지 않고 정합성 오류로 거부한다.
- 원문 전체를 대표하는 값이므로 item별로 서로 다른 업무 유형을 허용하지 않는다.

### 4.2 A값 제한

- `BASE_AMOUNT`는 세 업무 유형을 모두 허용한다.
- `A_VALUE`는 `CONSTRUCTION`만 허용한다.
- 물품·용역 공고에 대한 A값 자동 target 생성, 수동 요청 생성, 원문 접수와 실패 보고는 모두 거부한다.
- 기초금액 파싱 과정에서 A값 snapshot을 만드는 현재 흐름도 공사일 때만 실행한다.

### 4.3 멱등성

- 기존 자동·수동 `requestKey` 문자열 형식은 유지한다. 공고 ID의 업무 유형은 변경되지 않으므로 키 형식을 바꿔 과거 요청 호환성을 깨지 않는다.
- 대신 기존 `requestKey`로 찾은 Job, 원문, target 또는 수동 request와 신규 요청의 `businessType`을 반드시 비교한다.
- 같은 키와 같은 논리 요청은 기존처럼 멱등 성공한다.
- 같은 키를 다른 업무 유형에 재사용하면 C006 정합성 오류로 중단한다.

## 5. DB 계약

`V73`에서 다음 저장 계약을 함께 적용한다.

### 5.1 업무 유형 컬럼

다음 데이터에 non-null `business_type`을 추가한다.

- 기초금액 원문 payload
- 자동 재확인 Run target
- 수동 재수집 request

공통 원문 처리 Job에는 기존 nullable `business_type` 컬럼을 사용하되 결합 제약을 확장한다.

- `BASE_AMOUNT`: 세 업무 유형 중 하나 필수
- `A_VALUE`: `CONSTRUCTION` 필수
- 다른 원문 operation: 기존 계약 유지

### 5.2 안전한 backfill

- 기존 기초금액 원문과 공통 Job은 MAT-114 이전에 공사만 지원했으므로 `CONSTRUCTION`으로 backfill한다.
- 자동 target과 수동 request는 연결된 공고의 `bid_type`으로 backfill한다.
- 연결 누락, 원문·Job 1:1 위반, 지원하지 않는 조합이 발견되면 임의 추정하지 않고 migration을 중단한다.
- backfill과 사전 검증이 끝난 뒤 non-null 및 업무 유형·operation 결합 제약을 적용한다.

### 5.3 페이지 중복 제약

기초금액 `WINDOW` 원문은 같은 Run 안에서도 업무 유형별 페이지를 구분할 수 있도록 공통 Job의 partial unique 계약에 `business_type`을 포함한다.

- `BASE_AMOUNT`: Run + operation + businessType + pageNo
- 그 밖의 Job: 기존 unique 계약 유지

### 5.4 기존 물품·용역 상태 활성화

MAT-110에서 생성됐지만 `next_check_at`이 비어 있는 기존 물품·용역 기초금액 수집 상태를 자동 재확인 대상으로 전환한다.

- 활성 공고이며 아직 정상 확인되지 않은 상태만 대상으로 한다.
- 기존 성공·종료 증거를 덮어쓰지 않는다.
- 초기 `next_check_at`은 기존 행의 생성 시각을 기준으로 설정해 재확인 대상 조회가 제한된 batch로 순차 처리하도록 한다.
- 신규 공고는 업무 유형과 관계없이 기초금액 수집 상태의 최초 `next_check_at`을 공고 저장 시각으로 설정한다.

별도 신규 테이블은 만들지 않는다.

## 6. 값 식별과 최신성

### 6.1 공사

```text
businessType = CONSTRUCTION
bidClsfcNo = 0
-> scope = NOTICE
-> classificationNo = null
```

- 공사에서 양의 분류 번호가 오면 item 오류로 격리한다.
- 기존 공사 저장·조회 계약을 유지한다.

### 6.2 물품·용역

```text
businessType = GOODS | SERVICE
bidClsfcNo = 양의 정수 문자열
-> scope = CLASSIFICATION
-> classificationNo = 정규화된 양의 10진 문자열
```

- `0`, 음수, 소수, boolean, blank, 숫자가 아닌 값은 item 오류로 격리한다.
- 숫자 문자열은 정규화해 같은 분류가 표기 차이로 중복 저장되지 않게 한다.
- 하나의 원문에서 같은 분류와 같은 `sourceInputAt`인데 정규화 결과가 다르면 배열 순서로 선택하지 않고 영구 처리 실패로 확정한다.

### 6.3 두 시각의 역할

두 시각은 섞지 않는다.

- `sourceInputAt`: 개별 공고 또는 분류 값의 최신성 비교
- `fetchedAt`: 완전한 단건 응답 전체를 언제 관찰했는지 비교

개별 공식 값은 기존 규칙을 유지한다.

```text
저장값 없음
-> insert

incoming.sourceInputAt > stored.sourceInputAt
-> update

incoming.sourceInputAt == stored.sourceInputAt
-> unchanged

incoming.sourceInputAt < stored.sourceInputAt
-> unchanged
```

같은 준비 batch 안에서 동일 identity와 동일 `sourceInputAt`의 정규화 결과가 다르면 저장 전에 영구 처리 실패로 확정한다. 반면 별도 Job에서 이미 저장된 값과 같은 `sourceInputAt`이 다시 도착하면 기존 승인 계약대로 `unchanged`로 처리하며, DB의 동일 시각 값을 새로운 비교 기준으로 확장하지 않는다.

## 7. 완전 응답과 whole-set 교체

### 7.1 완전성 판정

`BID_NOTICE` 원문만 전체 목록 교체 후보가 된다. 준비 단계에서 원문 envelope와 요청 조건을 함께 검증한다.

- 단건 공고 요청이다.
- 첫 페이지 요청이다.
- `numOfRows`가 유효한 양의 정수다.
- 원천 `totalCount`와 실제 원문 item 수가 일치한다.
- `totalCount`가 한 페이지 크기를 넘지 않아 남은 페이지가 없다.
- 모든 item의 공고번호·차수가 target 공고와 일치한다.
- parser item failure와 정규화 제외가 없다.
- 공사는 정상 1건 또는 나라장터가 명시한 정상 0건이다.
- 물품·용역은 분류별 정상 item 전체이거나 나라장터가 명시한 정상 0건이다.

필드 누락, 타입 오류, 불완전 pagination 또는 target 불일치는 완전 snapshot으로 인정하지 않는다.

### 7.2 WINDOW

`WINDOW` 원문은 관찰한 공고·분류 값만 개별 최신성 규칙으로 반영한다.

- 원문에 보이지 않은 기존 분류를 삭제하지 않는다.
- collection state의 완전 snapshot 증거를 갱신하지 않는다.
- 일부 item 실패가 있어도 기존 item failure 계약에 따라 나머지 정상 값은 처리할 수 있다.

### 7.3 BID_NOTICE

완전하고 item failure가 없는 단건 응답만 whole-set을 교체한다.

- 공사 정상 1건: `NOTICE` 값 반영
- 물품·용역 정상 N건: 관찰한 `CLASSIFICATION` 값 반영 후, 더 최신인 완전 snapshot에서 관찰되지 않은 기존 활성 분류를 soft delete
- 정상 0건: 수집 사실과 snapshot 증거는 갱신하지만 기존 정상 공식 값은 삭제하지 않음
- 불완전 응답 또는 item failure: 기존 값을 삭제하지 않고 완전 snapshot 증거도 갱신하지 않음

완전 snapshot이 기존 `lastCompleteSnapshotAt`보다 오래되면 전체 목록을 되돌리지 않는다. 최신 snapshot을 적용한 경우에만 다음을 함께 기록한다.

```text
lastCompleteSnapshotAt = sourcePayload.fetchedAt
lastCompleteSourcePayloadId = sourcePayload.id
```

따라서 `sourceInputAt`은 값의 최신성, `fetchedAt`은 전체 관찰의 최신성을 담당한다. 정상 0건도 값을 임의 삭제하지 않으면서 “언제 0건을 확인했는지”를 남길 수 있다.

## 8. 준비·저장 책임 분리

한 서비스나 Persistence Adapter에 책임을 몰지 않는다.

### 8.1 Parser와 준비 단계

DB transaction 밖에서 다음을 수행한다.

```text
원문 envelope·pagination 검증
-> businessType별 identity 정규화
-> sourceInputAt과 공식 값 정규화
-> 같은 identity의 중복·모순 검증
-> 완전성 판정과 whole-set 준비 결과 생성
```

Parser는 원천 필드 해석만 담당하고 DB 상태나 삭제 정책을 판단하지 않는다.

### 8.2 공식 값 적용 component

공고 또는 분류 identity별로 다음 책임만 담당한다.

- 안정된 순서로 기존 공식 값 잠금
- `sourceInputAt` 비교
- insert, update, unchanged, conflict 결과 산출

업무 유형별 전체 목록 교체나 collection state 전이는 담당하지 않는다.

### 8.3 완전 snapshot reconciler

다음 책임을 별도 component로 둔다.

- 완전 `BID_NOTICE` 여부 재검증
- `fetchedAt` 기준 snapshot 최신성 판단
- 물품·용역의 미관찰 활성 분류 soft delete
- 정상 0건의 값 보존
- collection state의 `fetchedAt + sourcePayloadId` 증거 갱신

### 8.4 Normalization service와 Finalizer

- Normalization service는 공식 값 component, snapshot reconciler와 기존 A값 component를 조합한다.
- A값 component는 공사일 때만 호출한다.
- Finalizer는 기존 `REQUIRES_NEW` 트랜잭션과 Job token 검증을 유지한다.
- 최종 transaction 안에서 공식 값, collection state, item failure, 수동 요청 결과와 Job terminal 상태가 함께 확정된다.
- 중간 저장이 실패하면 모두 rollback한다.

## 9. 접수와 트랜잭션

### 9.1 접수 transaction

```text
Web 입력 검증·businessType 확정
-> operation/target/manual request 잠금
-> 공고 BidType 정합성 검증
-> requestKey 기존 Job 조회와 논리 요청 비교
-> Job과 원문 저장
-> 자동 target 또는 수동 request 결과 연결
-> commit
-> AFTER_COMMIT 처리 이벤트
```

- 외부 호출과 JSON 파싱은 이 transaction 안에서 수행하지 않는다.
- 기존 requestKey가 있으면 terminal operation에서도 같은 논리 요청에 한해 멱등 응답을 유지한다.
- 신규 requestKey는 기존 operation 상태 계약을 그대로 적용한다.

### 9.2 Finalizer transaction

```text
Job processing token 잠금
-> 준비 결과와 저장 업무 유형 재검증
-> 공식 값 반영
-> 완전 snapshot reconcile
-> 공사 A값 반영
-> collection state·item failure·수동 결과 반영
-> Job terminal 확정
```

- 다른 token의 늦은 worker는 저장하지 못한다.
- 기술적 일시 오류는 기존 lease·재시도 경로를 유지한다.
- 영구 원문 모순은 Job을 `FAILED`로 확정한다.

## 10. 자동 재확인과 수동 재수집

### 10.1 자동 재확인

- 대상 조회는 공고의 `BidType`을 함께 반환한다.
- snapshot target에도 동일한 업무 유형을 저장한다.
- 결과 claim과 외부 실패 보고 시 저장된 업무 유형과 요청을 비교한다.
- 기초금액 대상은 세 업무 유형 모두 가능하다.
- 적용 여부 및 A값 대상은 공사로 명시적으로 제한한다.
- 기존 batch 상한, nextCheckAt, 다른 활성 Run 중복 방지와 고정 재확인 스케줄은 유지한다.

### 10.2 수동 재수집

- 수동 요청 생성 API 입력에는 `businessType`을 받지 않는다.
- Backend가 잠근 공고의 `BidType`에서 업무 유형을 확정해 저장한다.
- claim 응답은 저장된 `businessType`을 필수로 반환한다.
- `BASE_AMOUNT`는 세 업무 유형 모두 생성할 수 있다.
- `A_VALUE`는 공사 공고만 생성할 수 있다.
- 원문 접수와 외부 실패 보고는 claim의 업무 유형과 일치해야 한다.

## 11. API 변경

기존 endpoint 경로는 유지한다.

- 기초금액 원문 접수 request: nullable transport `businessType` 추가
- 외부 호출 실패 보고 request: nullable transport `businessType` 추가
- 자동 재확인 target response: 필수 `businessType` 추가
- 수동 재수집 claim response: 필수 `businessType` 추가
- 수동 재수집 생성 request: 변경 없음

원천 JSON, service key와 내부 token의 공개 범위는 늘리지 않는다. 기존 내부 인증과 수동 재수집 token 검증도 유지한다.

## 12. 변경 파일 경계

allowed_files:

- `mate-api/src/main/resources/db/migration/V73__*.sql`
- `mate-api/src/main/java/**/baseamount/**`
- 업무 유형 전달에 필요한 `sourcepayloadjob`·`collectionrun` 공통 계약
- 기초금액 web request, response, controller와 mapper
- 기초금액 persistence adapter와 mapper
- 공고 최초 기초금액 상태 생성 코드
- 관련 기존 fixture와 test source
- `implementation_plan.md`

공통 모듈 변경은 기초금액 `businessType` 전달과 DB 제약에 필요한 최소 범위로 제한한다. 공고 목록이나 다른 원문 Job의 계약은 변경하지 않는다.

## 13. 위험과 방어

risk_checks:

- legacy 요청을 공사로 해석하는 구간이 Web adapter 밖으로 퍼지지 않는가
- 명시된 businessType과 공고 BidType이 다른 원문이 저장되지 않는가
- requestKey 중복 검증에 businessType이 포함되는가
- 공사 `0`과 물품·용역 양의 분류가 서로 다른 identity로 저장되는가
- 물품·용역 처리 중 공사 A값 상태를 건드리지 않는가
- WINDOW, pagination 불완전 응답과 item failure가 기존 분류를 삭제하지 않는가
- 정상 0건이 기존 정상 값을 삭제하지 않는가
- 개별 값의 `sourceInputAt`과 전체 snapshot의 `fetchedAt`이 혼용되지 않는가
- 오래된 완전 snapshot이 최신 분류 목록과 증거를 되돌리지 않는가
- Job token, lease, manual result와 terminal callback이 exactly-once인가
- V73 backfill이 기존 공사 Job과 다른 원문 operation을 오분류하지 않는가
- 기존 물품·용역 backlog 활성화가 대상 batch 상한을 우회하지 않는가

## 14. 구현 자가 점검

구현자는 각 Slice를 마칠 때 승인 계획과 실제 diff를 항목별로 대조한다.

- Controller는 전송 타입 변환만 하고 업무 규칙을 판단하지 않는다.
- Parser, 개별 값 적용, whole-set 교체, 재확인 orchestration의 책임이 분리되어 있다.
- 한 클래스에 parsing, DB 접근, 상태 전이와 HTTP 응답 조립이 함께 모이지 않는다.
- transaction 안에 외부 호출이나 불필요한 JSON 처리가 없다.
- public 경계와 비직관적인 최신성·0건 보존 규칙에는 역할과 이유를 설명하는 KDoc을 둔다.
- 같은 계약을 여러 계층에서 서로 다른 enum·문자열 분기로 중복 구현하지 않는다.
- 기존 공사 흐름과 다른 원문 operation의 diff를 불필요하게 넓히지 않는다.

## 15. 구현 중 검증

테스트 시나리오와 테스트 매트릭스는 이 계획에서 미리 지정하지 않는다. 구현 workflow는 기본 실행 가능성과 관련 회귀만 확인하고, test workflow가 승인 계약과 실제 diff를 독립적으로 분석한다.

```bash
.agents/bin/gradle-safe clean compileKotlin
.agents/bin/gradle-safe compileTestKotlin
.agents/bin/gradle-safe test --tests '*BaseAmount*'
.agents/bin/gradle-safe test --tests '*MateApiApplicationTests'
.agents/bin/gradle-safe ktlintCheck
git diff --check
.agents/bin/workflow check
```

모든 Backend Gradle 실행은 `.agents/bin/gradle-safe`를 사용한다. 공통 lock이 사용 중이면 기다리고 별도 Gradle JVM이나 Testcontainers 세션을 시작하지 않는다.

## 16. 완료 조건

done_when:

- 원문 접수와 실패 보고에서 업무 유형이 공고·target·수동 request와 일치한다.
- application과 DB의 기초금액 업무 유형은 non-null이다.
- 공사는 공고 단위, 물품·용역은 분류 단위 공식 값으로 저장된다.
- 개별 값은 `sourceInputAt`, 완전 snapshot은 `fetchedAt + sourcePayloadId` 계약을 사용한다.
- WINDOW와 불완전 응답은 기존 분류를 삭제하지 않는다.
- 완전하고 실패 없는 단건 응답만 whole-set을 교체한다.
- 정상 0건은 관찰 증거를 남기되 기존 정상 값을 삭제하지 않는다.
- 자동 재확인과 수동 claim이 정확한 업무 유형을 반환한다.
- 물품·용역 A값 경로가 생성되거나 실행되지 않는다.
- 기존 공사와 공통 Job 멱등·token·transaction 계약이 유지된다.
- 구현 검증과 workflow check가 통과한다.

## 17. Rollback

- 배포 전에는 MAT-114 코드와 V73을 함께 revert한다.
- V73이 적용된 환경에서는 과거 migration을 수정하거나 삭제하지 않고 후속 migration으로 제약과 컬럼을 되돌린다.
- 기존 공사 데이터의 의미는 유지되므로 rollback 중 임의 데이터 삭제는 하지 않는다.
- 물품·용역 분류 값이 이미 수집됐다면 원문과 공식 값을 보존한 채 기능 노출만 중단한다.

## 18. Wiki Update Check

새로운 공통 운영 교훈은 발견되지 않았다. `sourceInputAt`과 `fetchedAt` 역할 분리, whole-set 완전성, 공통 Gradle lock은 기존 계획과 하네스 규칙을 따른다. 구현 중 반복 가능한 새 실패 패턴이 확인될 때만 별도 승인 후 Wiki 후보로 올린다.
