---
# 렌즈 형식 v1. 앞머리 형식과 본문 절은 transaction-concurrency.md 머리 주석과 같다.
name: DB 마이그레이션
version: 1
category: migration
triggers:
  paths: ["mate-api/src/main/resources/db/migration/**"]
  added_lines: ["ALTER TABLE", "CREATE (UNIQUE )?INDEX", "DROP ", "ADD CONSTRAINT", "NOT NULL", "UPDATE \w+ SET",
                "DELETE FROM", "CREATE (OR REPLACE )?TRIGGER", "CHECK \("]
---
## 고르는 기준

`db/migration/` 아래 SQL이 더해지거나 바뀌면 고른다(이 경우 위험도도 이미 High다).
- 규칙이 못 잡는 예: 마이그레이션 파일은 그대로인데 그 표를 읽는 jOOQ 조회·도메인 검증만 바뀌어 DB 제약과 코드 규칙이 어긋나는 변경,
  `migrationTest`(`*MigrationTest`) 없이 기존 데이터를 바꾸는 seed·backfill.
- 고르지 않는다: 테스트 fixture SQL만 바뀐 변경.

## 2차 점검

- 번호: 이 PR의 새 버전이 **base 브랜치의 최대 버전보다 큰가**. 같거나 낮으면 운영(`application-prod.yml`, out-of-order 꺼짐)에서 서버가 뜨지 않는다.
  번호 사이 빈칸은 지적하지 않는다(사용자 결정 2026-12-07: 만들 때 정한 번호 유지, 겹칠 때만 바꿈).
- 기존 행: 새 NOT NULL·CHECK·unique를 기존 데이터가 통과하는가. 기존 행 전체 UPDATE나 표 전체를 훑는 제약 추가가 배포 중 잠금을 길게 잡지 않는가.
- 제약과 코드: DB 제약(CHECK, unique, nullable)이 도메인·조회 코드의 규칙과 같은 불변식을 표현하는가(03_layer_rules.md "트랜잭션" 마지막 줄).
  unique와 nullable 조합은 PostgreSQL의 NULL 의미를 확인했는가(05_infra.md).
- trigger·함수를 다시 만들면 이전 정의와 동작이 같은가(알림 변경 신호 등).
- seed는 기대 건수와 참조 무결성을 검증하는가(05_infra.md).
- 되돌리기: 실패하면 어떻게 되돌리는지(다음 마이그레이션으로 되돌림) PR 본문 "조심할 점"에 있는가.
- 이 변경을 재현하는 `*MigrationTest`가 있는가(`SharedPostgresTestServers.migration.resetMigrationDatabase(version)`로 시작, 07_testing.md).

## 근거

- 지난 지적 migration 13건(고침 1, 반박 받아들임 5, 사용자에게 물음 7).
  - 받아들여진 반박 5건은 모두 번호 빈칸(#175 C1, #181 G1·C1, #185 C1, #189 G2) → "지적하지 않는다".
  - 실제 위험: #187 G1(base에 V148이 있는데 V147 추가 → 운영 기동 실패), #174 G1·C1(전체 행 UPDATE + NOT NULL + trigger 재생성),
    #184 C1(운영 로그인 표에 CHECK 추가 시 표 잠금), #171 G2(CHECK가 코드 규칙과 다름, 고침).
- 규칙: .agents/rules/05_infra.md "PostgreSQL과 Flyway", 07_testing.md "Testcontainers PostgreSQL 수명".
