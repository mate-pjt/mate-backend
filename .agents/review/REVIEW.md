<!--
근거 요약 (초안, 2026-12-08)
- 지난 지적: `pr_review.py mine-findings` 결과 101건(PR 33개, 2026-12-01~12-08).
  고침 80 · 반박 받아들임 9 · 사용자에게 물음 11 · 닫힐 때 열림 1.
  범주: nit 23, test_gap 18, correctness 13, migration 13, concurrency 9, security 7, error_handling 5, auth 5, regression 4, requirement_mismatch 4.
- 고친 지적이 2번 이상인 묶음: 동시성(application/service 5), 하네스 스크립트(.agents/bin correctness 6·test_gap 4·regression 3),
  오류 처리(application/service 3), 테스트 부족(application/service 3·adapter/input/web 테스트 3·persistence 2), 권한(adapter/input/web 2·application/service 2), CORS 보안(global/config 2).
- 반박이 받아들여진 묶음: Flyway 번호 사이 빈칸 5건(#175·#181·#185·#189), 사소함 3건(#163·#182·#186), 사용자 결정으로 닫힌 보안 1건(#181).
- 규칙 파일: AGENTS.md "반복 실수" 표의 "없음(판단 필요) — AI 리뷰" 행(입력 adapter 위임),
  .agents/rules/03_layer_rules.md(트랜잭션·Persistence), 04_exception_logging.md, 05_infra.md(시간·동시 실행·Flyway), 06_api_naming.md, 07_testing.md.
- 자세한 표: agent-briefs/2026-12-01-jisung-api/plans/review-drafts/findings-mate-backend.md
-->
# mate-backend 리뷰 기준

공통 체크리스트에 더해 이 저장소에서 특히 본다. 근거는 이 저장소의 실제 지난 지적과 `.agents/rules/`다.
Backend 코드는 `mate-api/src/main/java/kr/co/mate/mate_api/` 아래(Kotlin)에 있다.

## 1. 트랜잭션과 잠금 순서 (`concurrency`, 사람 확인)

지난 지적 9건 중 7건이 고쳐졌다(#167·#168·#189·#190). 같은 모양이 반복됐다.
- 잠그기 전에 읽은 값으로 판단·기록하지 않는가. 잠금을 잡은 **뒤** 상태·권한을 다시 확인하는가
  (#166 권한을 잠금 전에만 확인, #189 잠금 대기 전에 읽은 시각·역할로 기록, #190 잠금 전 비밀번호 저장).
- 실패 경로가 이미 쓴 행을 남긴 채 commit되지 않는가(#190: 세션 발급 실패를 값으로 돌려줘 비밀번호 변경이 commit됨).
- 여러 행을 서로 다른 잠금 세기로 잡을 때 순서가 엇갈려 교착이 생기지 않는가(#168: `FOR UPDATE`와 `FOR KEY SHARE`).
- 세션·토큰을 발급하는 조회는 계정 상태 변경(사용 중지·일괄 종료)과 같은 행을 잠그는가(#167).
- 규칙: `@Transactional`은 application service나 전용 finalizer에, 외부 API·긴 계산은 트랜잭션 밖에(03_layer_rules.md).

## 2. 권한·보안 경계 (`auth`·`security`, 사람 확인)

- 권한 확인은 대상 행을 잠그거나 존재 여부를 알려 주기 **전**에 한다(#180: 남의 회사 ID로 잠금·404 구분 가능).
- 내부 토큰 필터(`InternalApiTokenFilter`)와 관리자 세션의 경계: 토큰 설정이 비어 있을 때 열리는 경로가 없는가(#163·#171),
  필터와 컨트롤러가 같은 경로 해석(디코딩 여부)을 쓰는가(#163).
- 쿠키 인증 API의 CORS 허용 목록에 사용자 프론트 주소가 섞이지 않는가(#167, 2건 고침).
- 업로드 서명 주소(S3 PUT)는 크기·checksum을 서명에 넣는가(#182, 2건 고침).
- 비밀번호·토큰·원문을 응답·로그에 남기는 변경은 계획에 있더라도 `security`로 사람에게 넘긴다(#189 C1).

## 3. 오류 처리

- 예상 못 한 `RuntimeException`도 약속한 실패 응답(리다이렉트, 상태 코드)으로 끝나는가(#167·#187, `MateException`만 잡던 곳).
- 사용 중지 계정·잘못된 ID(0 이하) 같은 입력은 잠금·조회 전에 `ErrorCode`로 거절하는가(#147·#191). 같은 서비스의 다른 입력과 처리 방식이 같은가.
- 모든 예외 경로는 실패 응답·재시도 상태·영구 실패 상태 중 하나로 끝난다(04_exception_logging.md).

## 4. 이 PR이 바꾼 동작의 테스트 (`test_gap`)

고친 테스트 부족 지적 18건의 모양:
- 새 방어 코드(401 차단, 권한 분기)를 실제로 지나가는 테스트가 있는가. 설정을 고정해 다른 층에서 먼저 걸러지면 검증이 아니다(#163).
- 새 HTTP 경로는 HTTP 계층에서 호출해 본다(#175). 관리자 세션 쿠키 권한도 확인한다(#189).
- 저장 경로를 여러 곳 바꿨으면 각각 통합 테스트가 있는가(#174: 4곳 중 1곳만 검증, #184: 새 용도 값 저장·재조회).
- 테스트 fixture가 이름대로의 조건을 만드는가(#165: '삭제 필터' 테스트가 실제로는 '미공개 필터'만 확인).
- 계층별 기대 위치는 07_testing.md(도메인 단위, 서비스 흐름, jOOQ·PostgreSQL 통합, HTTP 계약).

## 5. 계층과 API 계약

- 입력 adapter는 DB 조회와 핵심 분기를 application service로 넘긴다(AGENTS.md: 아직 검사 없음, AI 리뷰 대상).
- API를 바꾸면 같은 PR에서 `swagger-readonly/app.json`(관리자 API는 `admin.json`)이 갱신됐는가(AGENTS.md "기록 위치").
- 목록 API의 최대 size, 중복 요청의 request key 의미(06_api_naming.md). 입력 목록 개수 상한이 기존 같은 종류 API와 맞는가(#166).
- 현재 시각은 주입된 `Clock`으로(05_infra.md, #175 nit). `OffsetDateTime` 비교는 오프셋이 다른 값끼리 섞이지 않는가(#190 nit).

## 6. 하네스 스크립트(`.agents/bin/**`)

하네스 변경에서 고친 지적이 15건이다(#150·#151·#156·#176).
- 검사가 실패를 삼켜 통과로 끝나지 않는가: 프로세스 치환 안의 git 실패, 빈 입력, 템플릿 주석이 값으로 읽힘(#150).
- 키·경로 비교가 부분 문자열이 아니라 경계 비교인가(#150: `MATEP-29`가 `MATEP-290`과 맞음).
- 정리 작업이 다른 실행(다른 worktree의 Gradle·Kotlin 데몬, 공통 잠금)을 건드리지 않는가(#151).
- 스크립트 변경에는 그 경계를 재현하는 회귀 테스트가 함께 있는가. macOS에서도 도는가(`sha256sum` 등, #150).
- `AGENTS.md` 표의 설명이 실제 검사(`ArchitectureTest.kt` 등)와 맞는가(#157·#158·#162, 4건 고침).

## 지적하지 않는다

- **Flyway 번호 사이 빈칸.** base의 최대 번호보다 크면 빈 번호는 괜찮다. 사용자가 "만들 때 정한 번호 유지, 겹칠 때만 바꿈"을 승인했다
  (2026-12-07, #181 스레드). 반박 받아들임 5건(#175·#181·#185·#189). 지적할 것은 **base 최대 번호보다 낮거나 같은 번호**뿐이다(#187, 운영은 out-of-order 꺼짐).
- 다음 PR에서 쓸 기록 형식을 근거로 한 컬럼 길이 취향(#163 G3), 이미 다른 규칙이 막는 경로의 중복 방어(#186), 드문 경우의 임시 파일 잔여(#182 G3).
- CI가 강제하는 것: `ArchitectureTest`(계층 방향 일부), `SourceConventionTest`(패키지 전체 경로), ktlint, `guard commit`(PR 크기·key·증거).

## 렌즈

2차 상세 점검은 `lenses/`에 있다: `transaction-concurrency`, `migration`, `security-boundary`, `network-boundary`.
