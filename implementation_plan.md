---
status: approved
readiness: ready
active_track: MAT-209-reviewer-continuation-verification
linear_issue: MAT-209
repository: mate-backend
parent_issue: MAT-198
---

# MAT-209 다른 적격 검토자의 합치기 계속 처리 검증

## 승인과 기준

2026-09-07 사용자는 신규 CROSS_COMPANY 흐름에 이미 시작자 제한이 없다는 코드 설명을 확인한 뒤, 실제 탈퇴·검토 권한 상실 후 계속 처리와 예전 IN_PLACE_MEMBER_REVIEW 코드·데이터 상태를 검증하라는 제안에 “진행해줘”라고 승인했다. 이 계획은 그 승인 범위를 기록하며 새로운 업무 정책이나 제품 변경을 확정하지 않는다. 테스트 작성·실행과 독립 검토, 총괄 inspect, Linear 근거 정리는 승인 범위다. commit·push·PR은 이 검증 결과로 별도 결정한다.

기준은 origin/main a92a6f5이며 합치기 제품 코드는 MAT-208 병합 3cf734e와 같다. 다른 작업의 변경을 보존하기 위해 완료된 mate-backend-mat208 경로를 재사용한다. branch는 codex/MAT-209-reviewer-continuation-verification이다.

## goal

인증 회사의 ACTIVE 구성원이며 COMPANY_MERGE_REVIEW를 보유한 다른 사람이 기존 검토 결과·revision을 이어서 처리하고 최종화하는지 실행 근거로 확인한다. ADMIN 프리셋 여부나 최초 인증자 ID를 신규 자격 조건으로 추가하지 않는다.

## 범위

- 새 회사 분리 흐름에서 시작자 탈퇴 및 검토 leaf 상실 이후 다른 적격 구성원의 조회 capability, 검토 수정, 최종화·재시도를 검증한다.
- 원본 회사 구성원, 다른 회사, inactive, 검토 leaf 부재는 계속 거절되는지 확인한다.
- revision 충돌, 권한 부여 범위, 대표자 승인, 최소 관리자 유지, 중복 가입·알림 방지를 기존 검사와 연결한다.
- 실제 소속 탈퇴 서비스 또는 실제 권한 변경 서비스를 가능한 좁은 Spring 통합 경계에서 사용하고, 단순 mock 응답으로 업무 완료를 주장하지 않는다.
- 기존 IN_PLACE 생성 위치, migration/backfill, 로컬 실행 환경에서 안전하게 읽을 수 있는 집계만 조사한다. 운영 데이터의 존재 여부는 연결 증거 없이 추정하지 않는다. 운영 DB 변경·데이터 이전·legacy 조건 삭제는 수행하지 않는다.

## allowed_files

implementation_plan.md, mate-api/src/test/java/kr/co/mate/mate_api의 companymerge 관련 기존 또는 신규 테스트. 제품 변경이 필요하다고 발견되면 재현 결과와 최소 수정 범위를 먼저 보고하고 사용자 합의 없이 정책을 정하지 않는다.

## test matrix — MAT-209-continuation

1. 시작자 정상 탈퇴 후 기존 draft/revision을 다른 target 검토자가 조회·수정·최종화한다.
2. 시작자가 검토 leaf를 잃은 뒤 자신은 거절되고 다른 적격 검토자가 계속 처리한다.
3. source 관리자, 다른 회사, inactive 및 leaf 없는 target은 조회 capability와 변경·최종화 경계를 우회하지 못한다.
4. 기존 revision을 사용한 다른 검토자의 stale 변경·최종화는 충돌하고 이미 반영한 결과를 보존한다. 같은 최종화 재시도는 중복 소속·알림을 만들지 않는다.
5. 기존 대표자 동의·부여 가능한 권한·최소 관리자 보호 테스트를 읽고 필요한 focused 범위로 함께 확인한다. 이번 검증과 무관한 업무 기능은 추가하지 않는다.

승인 근거: 사용자가 위 두 검증 주제의 진행을 승인했으며 세부 사례는 해당 업무 결과를 검증하는 데 필요한 경계다. matrix의 routine assertion 선택 때문에 재승인을 요청하지 않는다.

## validation

- 모든 Gradle 명령은 .agents/bin/gradle-safe를 사용하고 기존 공통 lock을 존중한다.
- 먼저 신규 테스트 class를 실행한 뒤 관련 companymerge 회귀 범위를 실행한다. 테스트/리뷰에서 신규 변경·실패·공백이 없으면 같은 검증을 반복하지 않는다.
- inspect는 최종 diff와 실제 위험에 맞는 필요 QC를 직접 판단한다. 장기 문서에는 검증 작업 상태를 넣지 않고 Linear에 기록한다.

## 완료 보고

신규 흐름의 실행 결과와 예전 경로 호환성 조사 결과를 분리해 기록한다. 운영 row를 조회하지 않았다면 데이터 없음이라고 쓰지 않는다. 테스트 diff가 남아 있으면 미병합 작업으로 보고하며 Linear를 성급히 Done 처리하지 않는다.
