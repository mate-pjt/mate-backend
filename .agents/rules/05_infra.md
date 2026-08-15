# Infrastructure, Time, And Database

## 시간

- 현재 시각에 따라 결과가 달라지는 코드는 주입된 `Clock`을 사용한다.
- 테스트는 `Clock.fixed(...)`로 경계 시각과 재시도 시각을 재현한다.
- DB 타입과 Kotlin 타입의 시간대 의미를 migration과 mapper에서 명시한다.
- 시간대 변환은 현재 jOOQ/JDBC mapper의 실제 동작으로 검증한다.

## 동시 실행

- executor가 플랫폼 스레드인지 가상 스레드인지, 동시 실행 수와 대기열 한도를 설정에서 확인한다.
- 메모리 대기열은 실행 속도를 조절하고 영구 저장소는 작업 복구 상태를 보존한다.
- 여러 서버에서 하나의 작업을 처리할 수 있으면 DB claim, 처리 token, ShedLock 등 각 장치의 책임을 구분한다.
- lock과 트랜잭션은 짧은 원자적 구간에서 보유한다.
- `synchronized`, `ThreadLocal`, lock은 실제 executor, scope, 보유 시간을 기준으로 선택한다.

## PostgreSQL과 Flyway

- table/column은 snake_case, 기존 constraint/index 이름 규칙을 따른다.
- 공유 환경의 다음 schema 변경은 새 migration에 기록한다.
- 새 constraint는 기존 데이터가 통과하는지 먼저 확인한다.
- unique constraint와 nullable 컬럼 조합은 PostgreSQL의 NULL 의미를 확인한다.
- index는 실제 조회 조건, 정렬, cardinality를 근거로 추가하고 write 비용도 함께 본다.
- migration seed는 기대 건수와 참조 무결성을 검증해 누락 row를 명시적으로 드러낸다.
