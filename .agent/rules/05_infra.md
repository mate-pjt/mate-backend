# ⚙️ 제10장. 가상 스레드 & 제11장. 데이터베이스/Flyway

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
