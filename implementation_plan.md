# MAT-113 대표면허 여부 수기 보완 누락 수정

```yaml
status: approved
readiness: ready
active_track: MAT-113-representative-license-manual
linear_issue: MAT-113
repository: mate-backend
parent_issue: MAT-71
related_issue: MAT-77
workflow: design
phase: approved
owner: design
baseline: origin/main@b0764b8
database_migration: none
```

## 1. 목적

회원가입 프로필 자동조회가 실패했을 때 회사 ADMIN이 화면에서 입력한 최근 시공능력평가액과 대표면허 보유 여부를 하나의 시공능력평가 수기 항목으로 저장하고 이후 같은 aggregate에서 수정할 수 있게 한다.

MAT-77이 이미 제공하는 시공능력평가 수기 생성·수정·삭제, 조회, optimistic version, provenance, typed history, 외부 변경 proposal 경계를 확장한다. 새로운 endpoint나 테이블을 만들지 않는다.

## 2. 기획 플로우와 완료 결과

확인한 signup 흐름은 다음과 같다.

```text
회사 등록
-> 사업자등록증 OCR 및 회사정보 확인
-> 회사 프로필 자동조회
-> 성공: 최근 시공능력평가액과 네 가지 여부 확인
-> 실패: 금액 + 대표면허 + 여성/장애인/사회적기업 여부 직접입력
-> 모든 필수 입력 완료 후 메이트 시작
```

직접입력 화면의 대표면허 선택지는 `네, 있어요!`와 `아니요, 없어요!`다. Backend 계약은 MAT-113 Acceptance Criteria에 따라 `true`, `false`, 명시적 `null`을 모두 보존한다. 화면은 정상 입력에서 `true/false`를 전송하고, `null`은 Backend의 `확인 불가·미확인` 상태로 남긴다.

완료 결과는 기존 생성·수정 API의 응답과 시공능력평가 조회 응답에서 동일한 `representativeLicense`가 반환되는 것이다.

## 3. 범위

### 포함

- 시공능력평가 수기 생성 요청에 `representativeLicense` 추가
- 시공능력평가 수기 수정 요청에 `representativeLicense` 추가
- transport DTO, application command, domain values, persistence command로 값 전달
- 생성·재활성화·수정 current row에 `true/false/null` 저장
- ADD·UPDATE·REMOVE history의 대표면허 before/after 정확성 보장
- 금액·평가연도·대표면허 전체 값과 provenance를 기준으로 no-op 판단
- 기존 조회 응답과 자동수집 proposal 우선순위 회귀 검증
- Web, OpenAPI, application, domain, PostgreSQL persistence 테스트 보완

### 제외

- signup frontend 구현
- 대표업종·주력업종 선택 정책 변경
- 여성·장애인·사회적기업 인증 API 변경
- 신규 회사 프로필 aggregate API
- 신규 DB migration 또는 schema 변경
- 자동수집 parser·worker·proposal 알고리즘 변경
- 추천 알고리즘 또는 법적 입찰 가능 여부 판정

## 4. API 계약

기존 endpoint를 유지한다.

```http
POST  /api/v1/companies/{companyId}/construction-capability-assessments
PATCH /api/v1/companies/{companyId}/construction-capability-assessments/{assessmentId}
```

생성 요청 예시:

```json
{
  "industryId": 9,
  "assessmentSubjectName": "토공사",
  "amountKrw": 120000000,
  "assessmentYear": 2025,
  "representativeLicense": true
}
```

수정 요청 예시:

```json
{
  "amountKrw": 130000000,
  "assessmentYear": 2025,
  "representativeLicense": null,
  "expectedVersion": 3
}
```

`representativeLicense` 계약:

- key는 생성·수정 모두 필수다.
- `true`: 회사 대표면허 보유
- `false`: 회사 대표면허 미보유
- 명시적 `null`: 확인 불가·미확인
- key 누락은 `400`이며 조용히 `null`로 바꾸지 않는다.
- 수정은 기존 capability API처럼 금액·평가연도·대표면허 전체 상태를 전달한다.
- `expectedVersion` exact match가 아니면 기존 `409`를 유지한다.
- 응답 DTO와 조회 API의 기존 `representativeLicense: Boolean?` 계약은 변경하지 않는다.

요청 DTO는 nullable 값과 key 누락을 구분하도록 기존 public certification 요청의 `@JsonCreator`·required `@JsonProperty` 패턴을 재사용한다. Springdoc에는 required이면서 `boolean | null`인 schema로 노출한다.

## 5. 도메인과 애플리케이션 경계

`CompanyCapabilityManualValues`를 capability의 수기 전체 값으로 확장한다.

```kotlin
data class CompanyCapabilityManualValues(
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
)
```

- `validateCreate`와 `validateValues`는 대표면허를 손실 없이 포함한다.
- Boolean 자체에는 추가 validation을 두지 않는다. 세 상태 모두 유효하다.
- `planUpdate`는 금액, 평가연도, 대표면허가 모두 같고 현재 source가 `ADMIN_MANUAL`일 때만 no-op이다.
- 외부 source의 값이 우연히 같아도 기존처럼 ownership을 `ADMIN_MANUAL`로 전환하는 material update다.
- application input command와 persistence command는 이 값을 명시적으로 전달한다.
- 기존 ADMIN membership 검증, 주입된 `Clock`, 짧은 `@Transactional` 경계를 유지한다.

## 6. Persistence와 history

기존 컬럼을 재사용한다.

```text
company_construction_capability_entries.representative_license
company_construction_capability_entry_history.before_representative_license
company_construction_capability_entry_history.after_representative_license
```

저장 규칙:

- 신규 ADD: current와 history after에 요청값 저장
- 재활성화 ADD: current와 새 history after에 요청값 저장
- UPDATE: current에 요청값 저장, history before에는 잠근 기존값, after에는 요청값 저장
- REMOVE: current 값은 보존한 채 비활성화하고 history before에 기존값, after는 null
- 모든 material 수기 저장은 `ADMIN_MANUAL`, `confirmed_by_account_id`, `confirmed_at`, 다음 version을 유지한다.
- state store는 `CompanyCapabilityManualValues` 전체를 기록하고 대표면허를 별도 보존 인자로 받지 않도록 정리한다.
- history writer는 before/after `CompanyCapabilityManualValues?`에서 각각 대표면허를 기록해 현재의 동일값 기록 오류를 없앤다.

DB migration과 jOOQ 재생성은 없다.

## 7. 자동수집과 조회 우선순위

- 수기 current는 기존 `ADMIN_MANUAL` effective value다.
- 이후 자동수집 값이 다르면 current를 직접 overwrite하지 않고 기존 MAT-77 change proposal 흐름을 사용한다.
- 이번 slice는 reconciliation policy를 변경하지 않고 회귀 테스트로 계약을 고정한다.
- 시공능력평가 조회 adapter와 response에는 대표면허 경로가 이미 있으므로 신규 조회 모델을 만들지 않는다.

## 8. 실패·동시성·보안·rollback

- 인증 없음: 기존 `401`
- 다른 회사 또는 ADMIN 아님: 기존 `403`, persistence 호출 전 차단
- 대표면허 key 누락 또는 잘못된 타입: `400`, use case 미호출
- 존재하지 않거나 비활성 assessment: 기존 `404`
- stale/zero `expectedVersion`: 기존 `409`
- 동일 전체 수기값 replay: `200`, version/history 증가 없음
- material 변경: row lock 안에서 current와 열린 history를 같은 transaction으로 갱신
- 저장 실패: current와 history 전체 rollback

Schema 변경이 없어 rollback은 이 PR을 되돌리는 것으로 끝난다. 기존 DB의 representative 값과 자동수집·조회 경로는 영향을 받지 않는다.

## 9. PR slice와 coding steps

MAT-113 하나를 하나의 수직 PR slice로 유지한다. 단독 merge 후 생성·수정·조회가 완결되고 독립 test, review, rollback이 가능하다.

1. HTTP 생성·수정 DTO에 required nullable 대표면허를 추가하고 Controller mapping을 연결한다.
2. application input command와 service에서 대표면허를 domain values로 전달한다.
3. `CompanyCapabilityManualValues`와 no-op 전이를 세 값 기준으로 확장한다.
4. persistence port·adapter·state store가 생성·재활성화·수정에서 요청 대표면허를 저장하게 한다.
5. history writer가 대표면허 before/after를 분리 기록하게 한다.
6. 계층별 테스트와 OpenAPI 계약을 보완하고 기존 자동수집 우선순위·조회 응답을 회귀 검증한다.

## 10. allowed_files

Production:

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyprofile/request/CompanyProfileManualRequests.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyprofile/CompanyProfileManualController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/companyprofile/CompanyCapabilityManualUseCases.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyprofile/manual/CompanyCapabilityManualCommandService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/companyprofile/CompanyCapabilityManualPolicy.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/companyprofile/CompanyCapabilityManualPersistencePort.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityManualPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityManualStateStore.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityManualHistoryWriter.kt`

Tests:

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/companyprofile/CompanyProfileManualControllerTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/companyprofile/manual/CompanyProfileManualCommandServicesTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/companyprofile/CompanyProfileManualPoliciesTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyProfileManualPersistenceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityManualBoundaryPersistenceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/companyprofile/projection/CompanyProfileCapabilityReconciliationPolicyTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/Mat77OpenApiContractTest.kt`
- 테스트 fixture나 compile 보정이 필요한 동일 bounded-context 테스트 파일
- `implementation_plan.md`

## 11. done_when

- 회사 ADMIN이 생성 요청의 `true/false/null` 대표면허를 current와 ADD history에 저장한다.
- 회사 ADMIN이 exact version 수정으로 대표면허를 변경하고 UPDATE history에 정확한 before/after를 남긴다.
- 재활성화와 REMOVE가 대표면허 및 stable ID/history 불변식을 지킨다.
- 동일 ADMIN_MANUAL 전체 값 replay는 no-op이고 대표면허만 달라져도 material update다.
- 생성·수정 요청에서 대표면허 key 누락은 400이고 explicit null은 정상 저장된다.
- 저장된 값이 기존 응답과 조회 API의 `representativeLicense`에 동일하게 반환된다.
- 이후 자동수집이 수기 current를 직접 overwrite하지 않는 기존 proposal 계약이 유지된다.
- 권한, validation, version conflict, OpenAPI, persistence 테스트가 통과한다.

## 12. risk_checks

- nullable Boolean을 key 누락과 혼동해 의도하지 않은 UNKNOWN을 저장하지 않는가
- 대표면허만 변경했는데 no-op으로 분류되지 않는가
- 금액·연도만 변경할 때 기존 대표면허가 요청값과 다르게 보존되지 않는가
- history before/after가 같은 대표면허로 잘못 기록되지 않는가
- insert·reactivation이 representative column을 빠뜨리지 않는가
- external source와 값이 같아도 수기 ownership transfer가 사라지지 않는가
- 수기 current가 후속 자동수집에 직접 overwrite되지 않는가
- cross-company 또는 비ADMIN 사용자가 current/history를 변경할 수 없는가
- 실제 값이 로그·`toString`에 노출되지 않는가

## 13. validation_commands

Focused implementation validation, `mate-api`에서 실행:

```bash
./gradlew test --tests '*CompanyProfileManualPoliciesTest' --tests '*CompanyProfileManualCommandServicesTest' --tests '*CompanyProfileManualControllerTest'
./gradlew test --tests '*CompanyProfileManualPersistenceTest' --tests '*CompanyCapabilityManualBoundaryPersistenceTest'
./gradlew test --tests '*CompanyProfileCapabilityReconciliationPolicyTest' --tests '*Mat77OpenApiContractTest'
./gradlew ktlintCheck
```

Inspect full QC, `mate-api`에서 실행:

```bash
./gradlew clean test jacocoTestReport jacocoTestCoverageVerification ktlintCheck
```

Repository checks:

```bash
git diff --check
.agents/bin/workflow check
```

## 14. 승인 gate와 후속 작업

사용자 승인 전에는 이 계획을 `approved`로 바꾸지 않고 구현·Linear 수정·commit·push·PR을 시작하지 않는다.

승인 후:

1. metadata를 `status: approved`, `readiness: ready`, `phase: approved`로 변경한다.
2. `.agents/bin/workflow approve plan`을 기록한다.
3. MAT-113 Linear에 `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`와 승인된 API 계약을 반영하고 실행 가능 상태로 정렬한다.
4. Wiki Update Check를 수행한다. 기존 MAT-77 계약의 누락 보완으로 장기 신규 결정이 없으면 Wiki 변경 없음으로 기록한다.
5. implement workflow를 별도 구현 작업에서 시작한다.

Wiki Update Check 결과: 신규 aggregate·schema·우선순위 정책을 도입하지 않고 MAT-77의 기존 수기 계약 누락만 보완하므로 공유 Wiki 변경은 필요하지 않다. 승인된 HTTP 세부 계약은 이 plan, Linear, OpenAPI 테스트가 소유한다.
