---
status: approved
readiness: ready
active_track: MAT-290-team-member-profile-fields
linear_issue: MAT-290
repository: mate-backend
parent_issue: none
authority: owner
---

# MAT-290 팀원 계정 정보 조회

범위 원천: https://linear.app/mate-pjt/issue/MAT-290
제품 기준: adc0e265ef0e2aa78ccb376e1fa322edd664b290
하네스 기준: aca07c77 (원격 #138 병합 트리 대응)

## 승인 출처와 경계

2026-11-18 10:28:29 UTC 사용자 메시지 Sentinel_fc4a83149d6c8191affae97e561a11d9가 제품 5개 파일의 두 nullable 필드 연결, 관련 테스트, 단일 구현 단계에 직접 승인했다. 선행 질문 Sentinel_c5d09f825e808191a5c604455cfa4ef9는 같은 회사 기존 조회 권한과 사용자 PR merge 승인을 명시했다. user_message_read로 원문을 확인했다. 이번 승인은 11월 17일 거절 후 추가된 구체 범위 승인이다. 과거 거절을 지우거나 자동 승인으로 가장하지 않는다.

계획/전체 전략/단일 profile-fields 단계의 승인 주체는 owner, 실행 주체는 MAT-290 Codex다. 별도 검증·리뷰 세부 판단은 위임된 범위로 기록하며 PR 승인/merge/배포는 하지 않는다.

## 설계와 단일 단계 profile-fields

기존 회사·활성 계정/소속·COMPANY_MEMBER_LIST_VIEW 검사를 유지한다. VIEWER·AGENT·ADMIN·READ_ONLY_MEMBER 포함 조회 가능 구성원에게 같은 회사 팀원의 값을 제공한다. 기존 계정 JOIN의 BIRTH_DATE/MOBILE_PHONE → read model → result → 공통 DTO로 연결한다. 새 AccountPort 호출/N+1/DB migration은 없다.

LocalDate?는 YYYY-MM-DD, String?은 저장된 PhoneNumber.value(하이픈 없음·선행 0 유지)다. 각각 독립 null이고 새 두 JSON 키는 항상 존재한다. 시각 변환·숫자 변환·입력 재검증은 하지 않는다. 기존 페이지/count/정렬/오류/capabilities/no-store를 유지한다. 개인정보를 로그에 새로 출력하지 않는다.

제품 범위: CompanyTeamMemberQueryPersistenceAdapter.kt, CompanyTeamMemberQueryPort.kt, CompanyTeamMemberUseCases.kt, CompanyTeamMemberQueryService.kt, CompanyTeamMemberResponses.kt.
검증 범위: 이 경계의 기존 테스트와 최소 OpenAPI 계약 테스트. 실제 고객 데이터 대신 합성값만 사용한다.
제외: 신규 수집/계정 변경/Google People/권한 모델 개편/타 repo 제품 변경.

기존 readOnly transaction과 실패 계약을 보존한다. rollback은 PR revert이며 DB 복구는 없다. 독립 merge/test/review/revert 가능한 단일 slice다.

## 검증

Focused: `.agents/bin/gradle-safe test --tests '*CompanyTeamMember*' --tests '*CompanyMembershipControllerTest'`
QC: `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`
4개 null 조합과 목록/상세 동일, 회사 격리·권한, 기존 count/정렬/capabilities, schema/wire 일치를 검증한다.
장기 문서 후보: 회사 조회 권한의 개인정보 열람 의미. inspect에서 최종 판정한다.

## 진행

설계 조사 완료. 구현/테스트 결과는 실행 후 기록한다. 실제 배포/서버 실행 SHA를 증명하지 않는다.

## 구현·검증 결과 — 2026-11-18

기존 계정 JOIN에서 두 값을 읽고 공통 read model/result/response로 전달했다. 새 두 값은 진단 문자열에서 숨긴다. 제품 5개 파일과 관련 테스트 5개만 변경했다.

최종 focused 실행은 회사 팀원 관련 49건과 기존 architecture 19건, 총 68건 통과했다. 실패·오류·skip은 모두 0이다. 네 가지 독립 null 조합, 목록/상세 값 일치, HTTP의 null 키와 no-store, 기존 회사/계정/권한 제한, READ_ONLY_MEMBER와 capability, 생성 OpenAPI의 required·nullable·date 계약을 확인했다. 합성 데이터만 사용했다.

독립 정적 리뷰의 기능·보안 P0/P1/P2 지적은 없었고 KDoc 3곳을 보완했다. 후속 실행 검증에서 신규 OpenAPI 테스트의 Jackson 3 map 오용을 발견하여 인덱스 기반 배열 순회로 수정했다. 제품 동작 변경 없이 테스트 자체 오류를 바로잡은 뒤 전체 68건을 다시 실행했다.

실행은 Mac을 SSH 전달 경로로만 사용하고 mate-dev에서 수행했다. 기존 Kotlin 2GB 부족 및 연결 중단 이후, 사용자 승인에 따라 공용 journal 복구를 별도 수행한 뒤 기존 gradle-safe와 같은 잠금 경로를 사용했다. 최종 실행은 max-workers=1, no-daemon, Gradle Xmx4g, Kotlin in-process로 별도 compiler daemon의 중복 메모리를 피했다. 제품 컴파일 이후 테스트 컴파일·실행까지 정상 진행했다.

실패 이력: 재개 1회는 신규 테스트 비교 API 컴파일 오류(4분 54초), 재개 2회는 OpenAPI 테스트 배열 순회 오류(4분), 이후 수정·재검증 통과. 토큰 사용량은 실행 도구에서 제공하지 않아 미측정이다. 하네스 기준은 aca07c77이며 최신 dev 545ef153과 파일 tree가 동일함을 확인했다.

제한: 운영 배포·실서버 API·프런트 화면 연결은 검증하지 않았다. DB부터 HTTP까지 단일 E2E가 아니라 각 경계를 조합해 검증했다. PR은 사용자 승인 전 병합하지 않는다.

추가 검증: ktlintCheck 및 verifyTestInfrastructureConventions 최종 통과(1분 30초). formatter 변경은 이번 테스트 파일의 공백·줄바꿈에 한정했다.
