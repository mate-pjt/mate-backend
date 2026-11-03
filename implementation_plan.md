---
status: approved
readiness: ready
active_track: MAT-55-normal-zero-recheck
linear_issue: MAT-55
repository: mate-backend
parent_issue: MAT-40
---

# MAT-55 정상 0건 단건 기초금액 재확인 후속 수정

## 승인과 범위

사용자가 정상 0건 응답의 재확인 시각 수정과 테스트·리뷰, 문제없을 때 dev 병합까지 명시 승인했다. 이 승인으로 본 최소 설계와 검증을 진행한다. 후속 계약 원천은 Linear MAT-55의 comment `dbcf5161-61fa-47e7-a73d-a8b64e40a0fc`이며, 기존 MAT-55 완료 범위를 재개하지 않는다. 운영 접속·설정·DB 변경·배포·재수집, 분류번호 0 및 NOTICE_NOT_FOUND 수정, 스키마·API·간격 변경, 새 검증 도구는 제외한다.

## 현재 동작과 설계

파서는 `00`과 `03`만 성공으로 받아 구조를 해석하고 `03`에만 explicitNoData를 설정한다. batchFailure는 preparation service에서 정규화 전에 반환된다. 완전한 단건 BASE_AMOUNT 후보는 PreparationPolicy에서 실패·제외가 없고, 요청과 응답의 첫 페이지 및 페이지 크기, totalCount와 저장·파싱 item 수, 대상 공고 식별자가 일치해야 한다. 현재 마지막 0건 분기는 explicitNoData만 받아 `00/0` 후보를 만들지 않는다.

`BidNoticeBaseAmountPreparationPolicy.isStructurallyComplete`의 기존 검사를 모두 유지하고 `totalCount == 0`이면 성공으로 판정한다. 정상 코드 여부는 이미 파서에서 검증된다. 파서가 받아들인 빈 items 표현도 기존 파서 계약을 따른다. `03/0`은 그대로 완전하고 오류 코드, 잘못된 envelope, 빠진 pagination, 요청·응답 페이지나 크기·건수 불일치, 대상 누락 및 다른 scope/operation은 완전 후보가 되지 않는다. 파서의 성공 코드 판정이나 API를 변경하지 않는다.

후보의 `normalItemCount=0`은 기존 NormalizationService에서 정상 0건으로 인식한다. `checkedAt`은 원문 `fetchedAt`이며 기존 lifecycle 정책이 lastCheckedAt과 nextCheckAt 또는 재확인 종료를 결정한다. 과거 관찰은 기존 시간 역행 방지 정책을 따른다. CompleteSnapshotReconciler는 0건에서 분류 조정 호출을 건너뛰고 evidence만 저장하며 금액·분류를 삭제하지 않는다. 따라서 제품 수정은 PreparationPolicy 한 곳이면 충분하며 NormalizationService와 parser 변경은 필요하지 않다. 실제 값에 대한 기존 처리·기술 상태 처리도 유지한다.

HTTP API, DB schema, transaction 경계, 권한·인증·secret·로그 및 외부 호출은 변경하지 않는다. 외부 입력의 성공 코드와 구조 검사는 기존 파서 및 위 조건을 그대로 사용한다. 단일 PR은 독립적으로 테스트·리뷰 및 revert 가능하며 별도 선행 배포 의존성은 없다. 장기 문서 변경 필요성은 inspect에서 판단한다.

## Coding step

1. 허용된 PreparationPolicy 한 곳의 0건 조건을 수정한다. 오류·불완전 응답과 pagination 일치 검사는 유지한다.
2. 기존 `BidNoticeBaseAmountPreparationPolicyTest`에 정상 `00/0`, 기존 `03/0`의 공사·물품·용역 complete 후보 및 실패·제외, 건수/페이지/크기 불일치, target 누락, WINDOW/A_VALUE 배제를 필요한 범위로 검증한다. 파서 결과를 사용하는 경우 batchFailure가 정규화로 넘어가지 않는 경계를 유지한다.
3. 기존 `NaraBidNoticeBaseAmountPayloadParserTest`에서 `00/0`과 `03/0`의 성공, 오류 코드·잘못된 envelope의 batch failure 및 pagination 누락/잘못된 타입의 불완전 표시를 검증한다. 기존 검사로 충분한 부분은 중복 추가하지 않는다.
4. 기존 `BidNoticeBaseAmountSourcePayloadIntegrationTest`에서 실제 ingest→coordinator→DB 경로로 `00/0`을 검증한다. 기존 `03/0` 일정 테스트를 보존하고 `00/0` 공사에 대해 `last_checked_at=fetchedAt`, 해당 fixture의 `next_check_at=fetchedAt+10분` 및 complete evidence를 확인한다. 물품 기존 분류와 공식 금액을 먼저 저장한 뒤 `00/0` 처리로 값·활성 분류 보존과 일정 저장을 확인한다. 용역은 정책 단위 테스트에서 같은 0건 분기를 확인하고, 기존 종료·시간 역행 테스트는 회귀로 유지한다. 기존값 보존 assertion은 행 수만이 아니라 값과 활성 상태를 확인한다.

## Focused validation / 인계

Backend repository root에서 공통 lock wrapper만 사용한다. 구현 후 예시 명령:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeBaseAmountPreparationPolicyTest' --tests '*NaraBidNoticeBaseAmountPayloadParserTest' --tests '*BidNoticeBaseAmountSourcePayloadIntegrationTest'
```

실행 결과와 실패·skip은 구현 및 독립 test 단계에서 기록한다. 실제 DB 저장 확인에 필요한 기존 통합 테스트만 포함하며 전체 검사나 새 검증 체계를 추가하지 않는다. 독립 review는 코드·계약·diff·결과를 직접 확인한다. 최종 inspect/commit/push/PR 및 dev 병합은 총괄 대화에서 담당한다.
