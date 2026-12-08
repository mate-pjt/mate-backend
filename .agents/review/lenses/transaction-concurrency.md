---
# 렌즈 형식 v1(A11이 읽는다). 앞머리는 risk.yml과 같은 YAML 부분집합(agent_review/risk.py parse_yaml)이다.
# 문자열은 그대로 쓰인다(YAML 이스케이프 없음): "\.forUpdate\(" 는 정규식 \.forUpdate\( 이다.
# 본문 절: "## 고르는 기준"(렌즈 고르기 호출에 넣음), "## 2차 점검"(고른 뒤 상세 리뷰에 넣음), "## 근거"(사람용).
name: 트랜잭션·동시성
version: 1
category: concurrency
triggers:
  paths: ["mate-api/src/main/**/application/service/**", "mate-api/src/main/**/adapter/out/persistence/**",
          "mate-api/src/main/**/adapter/input/scheduler/**"]
  added_lines: ["@Transactional", "REQUIRES_NEW", "TransactionTemplate", "PlatformTransactionManager",
                "@TransactionalEventListener", "TransactionSynchronization", "afterCommit",
                "\.forUpdate\(", "\.forNoKeyUpdate\(", "\.forShare\(", "\.forKeyShare\(", "\.skipLocked\(",
                "FOR (NO KEY )?UPDATE", "FOR (KEY )?SHARE", "pg_advisory", "@SchedulerLock",
                "\block[A-Z]\w*\(", "\bclaim\w*\(", "onConflict", "synchronized", "ReentrantLock"]
---
## 고르는 기준

이 렌즈는 한 요청 안에서 "읽고 → 판단하고 → 쓰는" 흐름이 생기거나 바뀌면 고른다. 같은 행을 다른 요청·스케줄러·이벤트가 동시에 바꿀 수 있으면 해당한다.
- 쓰기가 둘 이상인 use case, 상태 전이(사용 중지, 확정, 승격), 세션·토큰 발급, 잠금(`forUpdate`, `lock…()`, `claim…()`)을 더하거나 옮긴 변경.
- 경로·줄 규칙이 못 잡는 예:
  - `@Transactional`이 아닌 `TransactionTemplate`/`PlatformTransactionManager`를 직접 쓰는 클래스(예: `*Transactions.kt`, `CompanyProfilePhotoService`).
  - `@TransactionalEventListener` 안에서 다시 트랜잭션을 열거나 외부 호출을 하는 리스너(`application/service/**/event/`).
  - 잠금 호출은 그대로인데 그 앞뒤로 읽기·검사 순서만 바뀐 변경(diff에 `forUpdate`가 안 보임).
  - 서비스가 실패를 예외 대신 결과 값으로 돌려주도록 바뀐 변경(앞서 쓴 행이 commit됨).
- 고르지 않는다: 조회 전용 변경, 테스트만 바뀐 변경, 이름·주석만 바뀐 변경.

## 2차 점검

동시 요청 두 개(또는 요청 + 스케줄러)로 시나리오를 적고 확인한다.
- 잠그기 전에 읽은 값(시각, 역할·상태, 권한)으로 판단하거나 기록하지 않는가. 잠금을 잡은 뒤 다시 읽는가.
- 권한·존재 확인과 잠금의 순서: 권한 없는 사용자가 남의 행을 잠그거나 존재 여부를 알 수 없는가. 잠금 뒤에도 권한을 다시 확인하는가.
- 한 use case의 쓰기가 같은 트랜잭션에 있는가. 중간 실패를 결과 값으로 돌려줘 앞의 쓰기가 commit되지 않는가.
- 여러 행·여러 표를 잠글 때 모든 경로에서 같은 순서인가. `FOR UPDATE`와 `FOR KEY SHARE`(외래키 검사 포함)가 엇갈려 교착이 생기지 않는가.
- 계정·세션처럼 "한쪽이 일괄 종료, 다른 쪽이 새로 발급"하는 짝은 같은 행 잠금으로 순서가 정해지는가.
- DB 제약(CHECK, unique)과 코드의 시각·순서 가정이 동시 실행에서도 맞는가(예: 종료 시각 ≥ 생성 시각).
- 트랜잭션 안에서 외부 호출(HTTP, S3, 메일, BCrypt 같은 긴 계산)을 하지 않는가. `REQUIRES_NEW`는 독립 commit 이유와 실패 의미가 분명한가.
- 이벤트 발행은 commit 전후 의미와 유실·중복 처리가 적혀 있는가(03_layer_rules.md).
- 여러 worker가 같은 행을 처리하면 조건부 UPDATE·row lock·unique 같은 DB 보장을 쓰는가. 그 경합을 재현하는 통합 테스트가 있는가.

## 근거

- 지난 지적 concurrency 9건(고침 7, 사용자에게 물음 2): #167 G2·C2(세션 발급이 계정 행을 안 잠금), #168 G1(잠금 세기 엇갈림 교착),
  #174 G2·C2(설정을 잠금 없이 읽음, 사용자에게 물음), #189 G1·G5(잠금 대기 전 시각·역할 사용), #190 G1(잠금 전 쓰기 후 실패를 값으로 반환).
- 같은 흐름의 auth 지적: #166 G1·#180 G1(권한 확인과 잠금 순서).
- 규칙: .agents/rules/03_layer_rules.md(트랜잭션, Persistence Adapter), 05_infra.md(동시 실행).
- 코드: `TransactionTemplate`/`PlatformTransactionManager` 4개 파일, `@TransactionalEventListener` 10개 파일, `.forUpdate()` 123개 파일(origin/dev e2154275).
