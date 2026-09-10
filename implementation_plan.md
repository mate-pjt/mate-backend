---
status: approved
readiness: ready
active_track: MAT-223-merge-clock-consistency
linear_issue: MAT-223
repository: mate-backend
parent_issue: none
---

# MAT-223 합치기 시각 일관성 복구

## 승인과 범위 원천

2026-09-09 사용자 “이것도 수정해서 가자”는 MAT-201 전체 검증에서 발견한 별도 시간 기준 결함의 이슈 등록·제품 수정·검증 승인이다. 실제 Linear MAT-223의 최신 계약이 범위 원천이다. MAT-201 미커밋 작업은 mate-backend-mat208에 그대로 보존했다. 이 작업은 origin/main 22aca56 기반 mate-backend-mat223의 codex/MAT-223-merge-clock-consistency에서 독립 전달한다. 새 사용자 task는 만들지 않는다.

## 확인한 실패와 불변식

기존 대표자 통합 회귀 nextCase→decideMember에서 DB 생성보다 application 수정이37.025ms/25.532ms 앞서 updated_at>=created_at 제약이 실패했다. 실제 등록 persistence도 databaseNow로 case를 만들고 후속 review는 application Clock으로 갱신한다. 생성만 application Clock으로 바꾸거나 테스트 fixture만 고치면 기존 DB-ahead/app-ahead 행의 위험이 남는다.

실제 잠금 뒤 읽은 선행 저장 시각과 요청 Clock 시각 중 늦은 시각을 해당 작업의 유효 시각으로 사용한다. PostgreSQL 시각 정밀도와 비교 방식도 일치시킨다. 새로운 잠금 순서나 인프라 시계 변경 없이 기존 행을 보호하며, 실제 변경 대상의 선행 시각을 필요한 범위에서 포함한다. updated_at만 보정하지 않고 해당 사건/하위 이전의 시각을 함께 일치시킨다.

이미 저장된 기한 값과 기존 경계 조건은 바꾸지 않는다. 보정된 시각으로 동일 기존 정책을 재검사하여 기한 밖이면 기존 오류로 거절한다. 새로운 거절의 이의기한은 보정된 거절 시각에서 기존 기간 정책으로 계산한다. 7일/3일 기간·권한·revision·대표자·관리자 보호·동일 요청 처리·거절 시 DB불변은 유지한다. 대량 timestamp 갱신, 제약 완화, 시스템 NTP 조정은 하지 않는다.

## 구조와 책임

adapter/out/persistence/companymerge의 순수 공통 보조 함수는 이미 읽은 시각들의 하한 계산만 담당한다. writer/adapter는 기존 잠금·자격 검사 뒤 정책/저장에 유효 시각을 전달한다. Review, Proposal, Contact, Finalize 및 같은 case를 변경하는 Expiry/Cleanup 경로를 확인하고 실제 영향이 있는 곳만 적용한다. 하위 회사·소속·결정 이전도 기존 제약을 지키는 시각을 공유한다. 등록의 DB 기준 생성 계약을 바꾸지 않고 실제 등록 경로로 재현한다.

DTO/HTTP/API 오류 코드/DB migration/Web 변경은 없다. command now의 의미가 보완되면 port의 시각 계약을 정확히 문서화한다. 도메인 기간 계산과 정책을 복사하거나 별도 권한 정책을 만들지 않는다. 기존 transaction의 원자성과 잠금 순서를 유지한다. Revert 가능한 독립 Backend PR slice다.

## 구현 단계

1. 기존 실제 등록 persistence 테스트 준비를 재사용하여 CROSS_COMPANY 사건을 만들고, 주입 Clock을 생성 DB 시각보다 뒤로 두어 실제 검토 명령이 실패하는 RED를 고정한다. 원래 대표자 회귀2건과 원본 전체 로그도 보존한다.
2. 공통 유효 시각 계산과 필요한 writer 연결을 최소 구현한다. DB-ahead, 기존 app-ahead 후 Clock 후퇴, 연속 변경, PostgreSQL 정밀도, 응답/이의제기 기한 직전·정각, 새 거절 기한, 최종화의 하위 기록 제약을 검증한다. 잘못된 revision/권한/expired 요청은 기존 오류와 DB불변을 유지한다.
3. focused GREEN+ktlint 및 전체 주석 규칙·구현 자체 감사 완료 후 새 독립 TEST medium, 새 REVIEW xhigh를 수행한다. 총괄이 inspect 전체 QC와 최종 diff를 직접 확인한다.

내부 구현 GPT-6 medium과 총괄 피드백으로 진행한다. 위 승인 범위의 세부 구현·테스트 선택은 재질문하지 않는다. 범위 밖 정책 변화나 보안 경계 변화가 필요하면 근거를 총괄에 먼저 보고한다. 모든 Backend Gradle은 .agents/bin/gradle-safe만 사용하며 lock owner/worker/container를 종료하지 않는다.

## 검증과 인수

결정적 RED→관련 focused GREEN→독립 테스트·리뷰→`.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`. 최종 결과와 기존 MAT-201 실패의 해소 근거를 구분해 보고한다. MAT-201 코드가 포함되지 않은 이 브랜치의 결과를 두 변경을 합친 검증으로 주장하지 않는다. 장기 문서는 기존 사건 순서·기한 규칙 적용 후보이며 inspect가 최종 판단한다. Commit/push/PR은 후속 사용자 요청 시 진행한다.

## 직접 호출 경로 확인

총괄이 실제 Linear MAT-223 범위를 확장했다. 같은 case를 쓰는 companyregistrationdispute의 운영 재검토·인증 취소 경로에도 공통 유효 시각을 적용하고 판정 이력·최초 응답·replay의 시각을 일치시킨다. 실제 종료 대상의 ACTIVE 문서와 정리 job도 생성/시작보다 이른 삭제·완료를 만들지 않게 하며 원래 lease/재시도 기간과 권한·멱등 계약은 유지한다.

## 최종 실행 기준 정합화

초기 실제 등록 RED와 관련 81건 GREEN은 f8c199e 기준이다. 공용 Gradle gate가 MAT-221/PR #99의 영구 파일 잠금으로 전환되어 총괄이 22aca56을 ff-only 반영했고, 기존 수정·신규 28파일 해시는 모두 보존됐다. 이후 운영 판정 focused·ktlint와 총괄 전체 QC는 최신 기준에서 실행한다. 변경된 harness는 이 제품 diff에 포함하지 않는다.

## 실제 변경 범위와 완료 인과 시각

기존 초대 취소 수신자 SQL은 companymembership/membershipinvitation persistence 내부의 작은 selector로 추출하여 원래 취소 UPDATE와 최종화의 시각 조회가 공유한다. 이는 직접 사용하는 저장 경계의 중복 제거이며 application port나 권한 정책을 추가하지 않는다. Finalize는 선택된 원본 소속과 실제 변경하는 회사·초대·identity만 읽고 IN_PLACE 불변 기록은 제외한다. CANCEL은 종료되는 인증 회사만 대상으로 한다. 정리 완료는 실제 PURGED 문서의 purged_at 이후이며 같은 보정 시각으로 기존 lease를 재검사한다.
