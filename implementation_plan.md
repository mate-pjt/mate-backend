---
status: approved
readiness: ready
active_track: MAT-201-team-edit-capabilities
linear_issue: MAT-201
repository: mate-backend
parent_issue: none
---

# MAT-201 팀원 편집 안내와 실제 허용 정책 정합화

## 승인과 범위 원천

2026-09-09 사용자는 이미 합의한 정책의 잔존 불일치 검증·수정을 “좋아 진행해줘”로 승인했다. 새 권한 정책을 만들지 않는 수정이며 구체적인 구현·검증 선택은 이 승인 범위 안에서 수행한다. 실제 Linear MAT-201의 최신 allowed_files/risk_checks/validation_commands가 범위 원천이다. Backend f8c199e, Web 1620bce를 조사했다. 기존 완료된 worktree에서 codex/MAT-201-team-edit-capabilities로 전환했으며 별도 대화나 worktree를 만들지 않는다.

## 확인한 문제와 계약

Case A: AGENT+PERMISSION_MANAGE가 VIEWER+INVITE 대상에서 INVITE를 제거하는 최종 요청은 허용되지만, 조회가 기존 대상 권한을 최종 요청으로 취급해 canChangePermissions=false를 반환한다. 편집 진입 여부는 적법한 직접 변경을 선택할 수 있는지를 나타내야 한다. 최소 VIEWER로의 변경 가능성을 기존 정책으로 판단하거나 동등하게 기존 정책에 근거한 명시적 진입 판정을 사용한다. 최종 집합은 실제 mutation이 기존 부분집합·등급·승인 조건을 그대로 검사한다.

Case B: 비관리자도 선택 가능한 권한 축소가 있으면 canSelfDemote=true를 반환한다. 최소 VIEWER만 가진 일반 구성원은 실제 줄일 권한이 없어 false를 유지한다. 마지막 일반 ADMIN의 축소는 false, 대표자는 ADMIN 유지 일반 직급 해제가 가능하므로 true를 유지한다. 실제 자기 변경의 부분집합·VIEWER 최소·직급·마지막 ADMIN 검사는 변경하지 않는다.

READ_ONLY_MEMBER의 모든 변경 capability=false, 동급/대표자 승인 경로, 권한 관리 leaf 필요, 자기/타인 구분을 유지한다. 새 DTO/endpoint/error/DB/transaction 또는 실제 mutation policy 변경은 없다. 조회값은 안내이며 서버의 현재 상태 재검사를 대체하지 않는다.

## 책임과 전달

기존 query service의 잘못된 입력 사용을 교정한다. 도메인 판단을 보조 함수로 분리할 경우 기존 companymembership/service 안에 두고 최종 grant 검사와 역할을 구분한다. API shape와 DB가 같아 독립 merge/test/review/revert 가능하다. Web selector와 자기 변경 연결은 이미 구현되어 제품 변경이 필요 없다. Web 회귀 증거는 기존 코드를 기준으로 참조하며 제품 수정 필요 시 별도 slice로 분리한다.

## 구현 단계와 검증

1. Case A와 AGENT/추가 leaf VIEWER 자기 축소를 조회→실제 mutation으로 연결하는 회귀를 작성하고 기존 구현의 RED를 확인한다.
2. 조회의 직접 편집 및 자기 축소 자격만 교정한다. 최소 VIEWER, 마지막 ADMIN, 대표자 ADMIN 유지, 자기/타인, 동급/상위/하위, READ_ONLY_MEMBER를 회귀 검증한다. actor 밖 leaf 유지/추가와 최소 VIEWER 제거가 여전히 거절되는지 확인한다.
3. 구현 자체 감사 후 새 독립 TEST와 REVIEW로 실제 계약·테스트 무결성을 점검한다. 최종 inspect는 총괄이 수행한다.

사용자 지정대로 구현 GPT-6 medium, 새 TEST medium, 새 REVIEW xhigh를 사용하고 총괄이 피드백한다. 모든 Gradle은 .agents/bin/gradle-safe를 사용한다. focused RED/GREEN·관련 회귀·ktlint 후 inspect에서 clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g를 수행한다. 오류를 fixture 문제와 제품 문제로 구분하고 원래 검증을 약화하지 않는다.

## 보안·문서·완료

회사 경계·활성 소속·최종 mutation 권한 검사는 유지한다. 새 쓰기·경쟁 구간이 없고 revert로 복구 가능하다. 장기 문서 갱신은 기존 정책 적용이므로 NOT_REQUIRED 후보이며 inspect에서 최종 판정한다. commit/push/PR은 이번 범위가 아니며 후속 사용자 요청 시 수행한다.
