# Backend 최종 점검 작업표

status: draft

이 문서는 `mate-backend` inspect workflow가 관리한다.

## 사용 원칙

- 커밋 전 QC 기준과 현재 점검 대기 항목을 확인한다.
- inspect 실행 결과는 이 파일에 누적하지 않고 final response로 보고한다.
- QC gate 실패 시 diagnose workflow로 넘긴다.
- 커밋 메시지는 사용자 승인 전에는 실행하지 않는다.

## 현재 점검 대기

- 없음

---

## Inspect. J2/J3 jOOQ source payload persistence

## Status

Passed after generated coverage exclude fix

## Preflight result

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, `tasks/review.md`, `tasks/inspect.md` 확인 완료.
- 미해결 P0/P1 review finding 없음.
- 활성 J2/J3 필수 테스트는 `tasks/test.md` 기준 완료 상태.

## QC result

- `2026-06-22 10:55 KST` `./gradlew clean build -x test` - pass
- `2026-06-22 10:56 KST` `./gradlew test` - pass
- `2026-06-22 10:57 KST` `./gradlew jacocoTestCoverageVerification` - pass

## Notes

- 최초 coverage gate는 generated jOOQ classes가 JaCoCo class verification 대상에 포함되어 실패했다.
- `mate-api/build.gradle.kts`에서 `kr.co.mate.mate_api.generated.jooq` generated package만 coverage 대상에서 제외했다.
- 남은 위험: 이번 slice는 build configuration 변경이므로 exclude 패턴이 실제 application package를 넓게 제외하지 않는지 review에서 확인하면 된다.

---

## Inspect. M2-M6 jOOQ bid notice migration

## Status

Passed after `BidNotice` coverage test fix

## Preflight result

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, `tasks/review.md`, `tasks/inspect.md` 확인 완료.
- 미해결 P0/P1 review finding 없음.
- 미해결 P2/P3 review finding은 차단 조건이 아니므로 후속 개선 항목으로 유지한다.
- inspect 중 `BidNotice` per-class coverage 75% 실패를 확인했고, implement slice `QC-1`에서 테스트 보강 후 재검증했다.

## QC result

- `2026-06-22 15:17 KST` `./gradlew clean build -x test` - pass
- `2026-06-22 15:18 KST` `./gradlew test` - pass
- `2026-06-22 15:18 KST` `./gradlew jacocoTestCoverageVerification` - pass

## Notes

- `BidNotice.update()` 동작과 보호 setter 경로를 테스트로 보강했다.
- 최종 QC 기준으로 build, ktlint check, ArchUnit 포함 test, JaCoCo coverage verification 모두 통과했다.
- 남은 위험: `tasks/review.md`의 P2/P3는 후속 slice에서 다룰 수 있다.
