# MAT-145 회사 인증 충돌·합치기·삭제·이의제기

status: approved
readiness: ready
active_track: MAT-145-company-merge-dispute
linear_issue: MAT-145
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@29e6e9a

## 목적

같은 사업자번호의 미인증 회사가 존재할 때 문서 인증자가 기존 회사를 이어 쓰거나 새 인증 회사로 시작할 수 있게 한다. 새 인증 회사를 선택하면 미인증 회사의 구성원과 직접 만든 회사 데이터를 검토 가능한 합치기 절차로 보호하고, 합치기·이의제기 없이 기한이 끝난 회사는 안전하게 제거한다.

## 제외 범위

- MAT-146 운영자 심사 API와 mate-admin 화면
- mate-web-reference 및 mate-frontend 변경
- 운영자가 구성원의 직급·대표자·권한을 대신 결정하는 기능
- 나라장터 수집 모델 변경이나 과거 외부 수집 행의 직접 복사
- 추천, 구독, 과금 기능

## 도메인·데이터 계약

- 한 사업자번호에는 활성 인증 회사 최대 한 개와 활성 미인증 회사 최대 한 개만 존재한다. 인증 충돌 처리 중에는 두 회사가 동시에 존재할 수 있다.
- 기존 미인증 회사의 활성 구성원이 인증하면 같은 회사 ID를 인증 상태로 전환하고 구성원·직급·권한·유효한 초대·회사 소유 데이터를 유지한다.
- 외부 인증자는 기존 미인증 회사를 이어 쓰거나 새 인증 회사로 시작하는 선택을 명시한다. 이어 쓰면 같은 회사 ID를 사용하되 기존 구성원은 이전 검토 대상이 된다.
- 새 인증 회사로 시작하면 미인증 회사에 7일의 합치기·이의제기 기한을 부여하고 회사 단위 변경을 잠근다. 공고·기존 회사정보 조회, 개인 기능, 합치기 신청·이의제기·문의는 허용한다.
- 합치기 신청 또는 이의제기가 접수되면 삭제를 정지한다. 합치기 거절 후 3일 안에 이의제기할 수 있고, 접수되지 않으면 삭제한다.
- 구성원별 승인·거절과 승인 시 직급·역할 preset·추가 leaf 권한은 검토 초안으로 저장한다. 모든 기존 구성원을 명시적으로 처리하고 대표자 승인 대기가 없어야 최종 병합할 수 있다.
- 인증 회사에 활성 대표자가 없으면 ADMIN이 복수의 최초 공동대표를 지정할 수 있다. 대표자가 있으면 기존 활성 대표자 한 명의 승인이 있어야 공동대표를 추가한다.
- 기준 인증 회사의 대기 초대는 유지한다. 병합 대상 회사의 대기 초대는 검토 중 수락을 막고, 회사가 유지되면 복구하며 병합되면 취소한다. 대상 계정이 실제 이전 구성원이면 중복 초대를 종료한다.
- 공식 회사정보와 인증 문서는 인증 회사가 우선한다. 구성원과 회사가 직접 만든 설정·데이터만 검토 후 승계하고 외부 수집 데이터는 인증 회사를 대상으로 다시 수집한다.
- 최종 병합은 승인된 구성원·직급·권한·회사 데이터를 한 transaction에서 전환한다. 승인되지 않은 Account는 유지하되 회사 소속이 없는 상태로 만든다.
- 삭제 확정 시 회사와 소속을 즉시 사용 불가로 만들고 영속적인 정리 작업을 생성한다. 정리 worker는 회사 소유 DB 데이터와 문서를 반복 실행 가능한 순서로 제거하며 실패를 재시도한다.
- 병합·거절·이의제기·삭제 결정과 사용자 문의는 최소 감사 기록으로 보존한다.

## API 계약

- 기존 회사 등록 proposal/확정 흐름에 미인증 회사 충돌 정보와 `기존 회사 이어쓰기 | 새 인증 회사 생성`의 명시적 선택을 추가한다. 충돌 상황에서 선택이 없으면 어떤 회사도 변경하지 않고 계약 오류를 반환한다.
- 등록 결과는 같은 회사를 인증한 경우와 새 인증 회사·충돌 절차를 만든 경우를 구분해 반환한다.
- 인증된 Account는 자신의 미인증 회사에서 합치기 신청, 상태 조회, 거절 후 이의제기와 문의를 수행할 수 있다.
- 인증 회사의 `COMPANY_MERGE_REVIEW` 권한 보유자는 신청 목록·상세와 직급별 구성원을 조회하고, 구성원별 또는 일괄 검토 초안을 저장하고, 신청 전체를 거절하거나 최종 병합한다.
- 직급·권한을 수정하려면 기존 `COMPANY_MEMBER_PROFILE_EDIT`, `COMPANY_MEMBER_PERMISSION_MANAGE` 권한도 만족해야 한다. 대표자 지정은 별도 대표자 규칙을 추가 검증한다.
- 모든 mutation은 요청 재전송과 동시에 발생한 검토를 안전하게 처리하고, 상태·revision 충돌을 명확한 409 계열 도메인 오류로 반환한다.
- 처리 결과와 마감·정지·지연 상태는 사용자가 화면 문구를 추론하지 않도록 명시적인 상태와 시각으로 제공한다.

## 책임과 의존 방향

- Domain은 회사 충돌 상태 전이, 삭제 기한, 대표자 승인, 관리자 최소 한 명, 구성원 검토 완료 조건을 판단한다.
- Application은 등록 선택, 신청, 검토 초안, 대표자 승인, 최종 병합, 이의제기, 삭제 확정과 재수집 요청 순서를 조합한다.
- Persistence는 사업자 identity 및 합치기 aggregate 잠금, 검토 초안 저장, 최종 원자 전환, 정리 작업 claim·완료·실패를 담당한다.
- HTTP adapter는 인증 주체와 DTO 검증·응답 변환만 담당하며 회사 정책을 계산하지 않는다.
- Scheduler는 처리 시간이 된 삭제·정리 작업을 application use case에 전달하고 재시도 정책을 직접 소유하지 않는다.
- 기존 회사 구성원 권한·직급·알림·문서 purge 기능을 재사용하고, MAT-145 서비스 하나에 등록·병합·삭제 책임을 몰아넣지 않는다.

## 실패·재시도·동시성·보안·rollback

- 사업자번호 identity와 합치기 요청을 잠가 동시에 두 인증 회사가 생기거나 같은 구성원이 중복 이전되지 않게 한다.
- 검토 초안은 revision을 사용하고, 오래된 화면의 저장·최종 병합은 거절한다.
- 최종 병합은 전부 성공하거나 전부 실패하며 일부 구성원만 먼저 활성화하지 않는다.
- 정리 worker는 DB에 남은 상태와 다음 시도 시각을 기준으로 claim하고, 중복 실행과 Backend 재시작에도 같은 결과를 낸다. 문서 object 제거는 기존 purge 경계를 재사용한다.
- 문의와 문서 내용은 필요한 권한에만 노출하고 로그에는 원문·민감 storage 위치를 남기지 않는다.
- rollback 시 새 상태·API 사용을 중지해도 기존 인증 회사와 미인증 회사가 식별 가능해야 하며, 이미 완료한 병합을 자동으로 되돌리지 않는다.

## 허용 변경 경로

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V91__*.sql` 이후 MAT-145 전용 migration
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/scheduler/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companymerge/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/notification/AccountNotificationType.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/CompanyMergeErrorCode.kt`
- MAT-145 회사 변경 잠금을 공통 적용하는 기존 company authorization production 파일
- MAT-145 상태 잠금·초대 종료·알림 연결에 직접 필요한 기존 company membership/notification production 파일
- 위 production 계약을 직접 검증하는 focused test

## Coding steps

### Step 1 — `mat145-company-conflict-lifecycle`

- 한 사업자번호의 인증·미인증 회사 공존 경계와 등록 선택을 완성한다.
- 이어쓰기와 새 인증 회사 생성 결과, 7일 기한, 미인증 회사 변경 잠금, 기준·대상 회사 초대 상태를 검증한다.
- 결과: 인증 완료 직후 어느 회사가 기준이고 어느 회사가 보호·검토 대상인지 API와 DB에서 일관되게 확인할 수 있다.

### Step 2 — `mat145-company-merge-review-finalize`

- 합치기 신청·조회, 구성원별/일괄 검토 초안, 대표자 승인, 전체 거절과 최종 병합을 완성한다.
- 권한 조합, revision 충돌, 공동대표, 직급 재사용·생성, 관리자 불변식과 한 transaction 이전을 검증한다.
- 결과: 인증 회사가 모든 구성원을 검토하고 승인한 결과대로 회사와 사람을 한 번에 합칠 수 있다.

### Step 3 — `mat145-company-appeal-cleanup`

- 거절 후 이의제기·문의, 삭제 기한 정지·재개, 처리 지연 상태, 삭제 확정과 재시도 가능한 정리 worker를 완성한다.
- Account 보존, 사용자 알림, 감사 기록, 회사 데이터·문서 purge 재시도와 중복 실행 안전성을 검증한다.
- 결과: 합치지 않은 미인증 회사가 사용자에게 즉시 제거되고 실제 데이터도 실패에 안전하게 정리된다.

## Focused implementation validation

```bash
.agents/bin/gradle-safe test --tests '*CompanyRegistration*Test' --tests '*CompanyMerge*Test' --tests '*CompanyCleanup*Test'
git diff --check
git diff --name-only
```

각 coding step은 해당 기능의 더 좁은 focused test만 실행하고, 반복 전체 Gradle 검증은 하지 않는다.

## Inspect full QC

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

## 승인

- 사용자가 2026-08-26 대화에서 위 도메인 규칙을 항목별로 승인했다.
- 사용자가 계획서는 과하지 않게 3개 기능 단위 coding step으로 구성하고, 작성 후 전체 구현·test·review·inspect·E2E를 진행하도록 승인했다.
