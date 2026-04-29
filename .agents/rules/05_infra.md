# ⚙️ 제10장. 가상 스레드 & 제11장. 데이터베이스/Flyway & 시간 관리

## 9.5 시간 관리 (Time Management)

### 9.5.1 절대 규칙
- **`LocalDateTime.now()`, `Instant.now()`, `Year.now()` 등 파라미터 없이 직접 호출 금지.**
- 반드시 `Clock`을 주입받아 `LocalDateTime.now(clock)`, `Year.now(clock)` 형태로 사용한다.
- `TimeConfig`에서 제공하는 `Clock` Bean(`Asia/Seoul`)을 사용한다.

### 9.5.2 시간대 정책
- **DB**: `TIMESTAMPTZ` (TIMESTAMP WITH TIME ZONE) 사용 → PostgreSQL이 UTC로 저장
- **Hibernate**: `hibernate.jdbc.time_zone=Asia/Seoul` 설정 → 자동 KST↔UTC 변환
- **Java**: `Clock.system(ZoneId.of("Asia/Seoul"))` → 코드에서는 항상 KST로 작업

### 9.5.3 테스트
- 테스트에서는 `Clock.fixed(...)` 를 사용하여 시간을 고정한다.
- 시간 의존 로직은 반드시 **다른 연도의 Clock**으로도 검증한다.

## 10. 가상 스레드 (Virtual Thread) 호환성

### 10.1 절대 금지 패턴
```java
// ❌ synchronized 블록 — 가상 스레드를 OS 스레드에 pin 시킴
synchronized (this) { ... }

// ❌ ReentrantLock 장기 보유
lock.lock();
try { /* 오래 걸리는 I/O */ } finally { lock.unlock(); }

// ❌ ThreadLocal 남용 — 가상 스레드에서 메모리 누수 위험
private static final ThreadLocal<User> currentUser = new ThreadLocal<>();
```

### 10.2 허용 패턴
```java
// ✅ MDC (Micrometer Tracing이 자동 관리)
MDC.get("traceId");

// ✅ DB 커넥션은 HikariCP가 관리 → 가상 스레드와 자연스럽게 동작

// ✅ RestClient (blocking) — 가상 스레드에서 효율적
restClient.get().uri("...").retrieve().body(String.class);
```

---

## 11. 데이터베이스/Flyway 규칙

### 11.1 테이블 네이밍
- 테이블명: **복수형 snake_case** (예: `members`, `bid_announcements`)
- 컬럼명: **snake_case** (예: `company_name`, `created_at`)
- 인덱스명: `idx_{테이블}_{컬럼}` (예: `idx_members_email`)
- 외래키명: `fk_{자식테이블}_{부모테이블}` (예: `fk_proposals_members`)

### 11.2 Flyway 마이그레이션
- 파일명: `V{버전}__{설명}.sql` (예: `V1__create_members_table.sql`)
- **한 번 적용된 마이그레이션 파일은 절대 수정 금지.** 새 파일로 ALTER.
- DDL과 DML은 별도 마이그레이션 파일로 분리.
