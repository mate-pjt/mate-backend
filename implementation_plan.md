---
status: approved
readiness: ready
active_track: MAT-200-team-read-access
linear_issue: MAT-200
repository: mate-backend
parent_issue: none
---

# MAT-200 합치기 중 팀원 조회와 변경 제한 정합화

## 범위 원천과 확인

실제 Linear MAT-200을 2026-09-09 읽었다. 범위 원천은 해당 이슈의 goal/done_when/non_goals/allowed_files/risk_checks/validation_commands다. 기존 완료된 작업 폴더에서 최신 origin/main bdb30f9를 기반으로 codex/MAT-200-team-read-access를 만들었다. 새 worktree나 별도 사용자 task를 만들지 않는다.

현재 코드의 findPage/get은 requirePermission 성공 뒤 변경용 actors.loadActive에서 READ_ONLY_MEMBER를 COMPANY_CHANGE_LOCKED로 거절한다. CompanyMergeAccessPolicy는 MEMBER_LIST_VIEW를 허용한다. 현재 QueryServiceTest는 authorization/actor loader를 mock하므로 이 모순을 재현하지 않는다. 아직 실행 테스트 또는 제품 수정은 없다.

## 계약과 구조

READ_ONLY_MEMBER는 저장된 조회 권한이 있는 자기 회사의 팀원 목록/상세만 읽는다. 다른 회사, 비활성 계정/소속, 권한 없는 조회의 거절을 유지한다. 목록·상세 반환 데이터와 개인정보 노출 범위는 기존 계약을 유지한다.

조회용 actor 로딩을 변경용 로딩과 명시적으로 분리한다. 기존 loadActive 및 mutation 호출부의 회사 합치기 제한을 완화하지 않는다. 조회도 활성 계정/소속과 요청 회사 일치를 보장한다. 동일 상태의 merge access를 조회용 문맥으로 전달하여 결과의 변경 capability에 적용한다. 단순히 저장 권한을 실효 권한으로 바꾸는 방식만으로는 canLeave/canSelfDemote 등이 열릴 수 있으므로 READ_ONLY_MEMBER에서 팀 단위 및 행 단위 변경 capability를 명시적으로 모두 차단한다.

NORMAL/INITIATOR의 기존 capability 계산은 보존한다. 새 API, DTO 필드, 오류 코드, DB migration, 데이터 쓰기, 잠금 또는 상태 저장은 추가하지 않는다. 기존 읽기 transaction을 유지하며 이후 변경 요청은 서버가 현재 상태를 다시 검사한다. MAT-201의 일반 권한 부분집합/비관리자 자기 축소 판정과 MAT-202 화면 개발은 제외한다.

## 구현 및 검증 단계

1. 실제 authorization와 actor loader를 연결한 회귀 테스트로 READ_ONLY_MEMBER 목록/상세 실패를 RED로 고정한다. 적절한 기존 통합 fixture를 재사용하고 mocked authorization-only 테스트를 근거로 삼지 않는다.
2. 조회 actor 로딩 및 조회 결과 변경 capability를 최소 수정한다. 변경용 loader의 기존 차단을 유지한다. NORMAL/INITIATOR, READ_ONLY_MEMBER 자신/타인/대표자, 타 회사, 비활성 계정/소속, 조회 권한 없음, 제한 해제 재조회 사례를 검증한다.
3. 실제 HTTP 또는 Spring 통합 경로에서 읽기 성공과 초대·직급·권한·내보내기 등 변경 거절/DB 불변을 확인한다. 신설 요청 capability와 자기 변경 capability도 제한된 상태에서 false인지 확인한다. 기존 팀원/권한/합치기 회귀를 독립 TEST에서 검증한다.

구현은 내부 GPT-6 medium 에이전트, 독립 TEST는 새 GPT-6 medium, REVIEW는 새 GPT-6 xhigh, 최종 inspect는 총괄이 직접 수행한다. 공유 Gradle gate를 반드시 따른다. 2026-09-09 사용자가 위 구체 계획을 확인한 뒤 “진행해줘”로 승인했다. 승인된 조회 분리·변경 capability 제한과 RED/GREEN 검증을 내부 구현자가 수행하고 총괄이 피드백한다. 기존 범위 안의 구현·검증 선택은 재질문하지 않으며 정책 또는 범위 변경 시에만 총괄에 보고한다.

## 보안·실패·독립 전달

조회 허용으로 source/target 회사 경계를 넘거나 저장 관리자 권한이 변경 자격으로 복원되지 않아야 한다. 모든 실제 mutation 권한 검사는 유지한다. 사용자 정책 선택은 추가로 필요하지 않다. 기존 읽기 API의 결함 수정 한 PR로 독립 merge/test/review/revert 가능하며 후속 MAT-201과 스키마 호환 문제는 없다.

모든 Gradle은 .agents/bin/gradle-safe만 사용한다. focused 조회/권한/actor/합치기 통합 테스트와 ktlint, 최종 inspect에서 저장소 위험별 full QC를 실행한다. 실패를 숨기거나 공통 lock/다른 서버를 종료하지 않는다. 장기 문서는 기존 조회 허용 원칙의 구현 정합화이므로 갱신 불필요 후보이며 inspect에서 최종 판단한다. commit/push/PR은 별도 사용자 요청 시 진행한다.
