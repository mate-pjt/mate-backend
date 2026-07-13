# Infrastructure, Time, And Database

## 시간

- 현재 시각에 따라 결과가 달라지는 코드는 주입된 `Clock`을 사용한다.
- 테스트는 `Clock.fixed(...)`로 경계 시각과 재시도 시각을 재현한다.
- DB 타입과 Kotlin 타입의 시간대 의미를 migration과 mapper에서 명시한다.
- ORM의 자동 시간대 변환을 전제로 설명하지 않는다. 현재 jOOQ/JDBC 변환을 기준으로 검증한다.

## 동시 실행

- executor가 플랫폼 스레드인지 가상 스레드인지, 동시 실행 수와 대기열 한도를 설정에서 확인한다.
- 메모리 대기열은 실행 속도 조절용이며 작업의 영구 보존소로 보지 않는다.
- 여러 서버에서 하나의 작업을 처리할 수 있으면 DB claim, 처리 token, ShedLock 등 각 장치의 책임을 구분한다.
- lock이나 트랜잭션을 외부 I/O 동안 오래 보유하지 않는다.
- `synchronized`, `ThreadLocal`, lock은 무조건 금지하지 않고 실제 executor와 보유 시간을 기준으로 위험을 판단한다.

## PostgreSQL과 Flyway

- table/column은 snake_case, 기존 constraint/index 이름 규칙을 따른다.
- 이미 공유 환경에 적용된 migration은 수정하지 않고 새 migration으로 변경한다.
- 새 constraint는 기존 데이터가 통과하는지 먼저 확인한다.
- unique constraint와 nullable 컬럼 조합은 PostgreSQL의 NULL 의미를 확인한다.
- index는 실제 조회 조건, 정렬, cardinality를 근거로 추가하고 write 비용도 함께 본다.
- migration seed는 누락 row가 있어도 조용히 성공하지 않도록 기대 건수나 참조 무결성을 검증한다.
