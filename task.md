# Airflow 기반 나라장터 원본 수집 구현 태스크

## Task 1-A. 로컬 DB 구조 준비

## What to build

로컬 PostgreSQL 컨테이너를 운영 구조와 비슷하게 `mate_app`, `mate_airflow` 논리 DB로 나누고, Spring local profile이 `mate_app`을 바라보게 한다.

## Acceptance criteria

- [x] PostgreSQL 컨테이너 초기화 시 `mate_app` DB가 생성된다.
- [x] PostgreSQL 컨테이너 초기화 시 `mate_airflow` DB가 생성된다.
- [x] Spring local datasource가 `mate_app`으로 연결된다.
- [x] 기존 데이터 유실 가능성이 있는 경우 사용자가 인지할 수 있게 설명한다.

## Blocked by

None - can start immediately

## Task 1-B. 원본 JSON 저장 테이블 추가

## What to build

나라장터 API 원본 batch를 재처리 가능한 JSONB payload로 저장할 `bid_notice_source_payloads` 테이블과 JPA Entity/Repository를 추가한다.

## Acceptance criteria

- [ ] Flyway migration으로 `bid_notice_source_payloads`가 생성된다.
- [ ] `request_key`는 unique 제약을 가진다.
- [ ] `request_params`, `payload_json`은 PostgreSQL JSONB로 저장된다.
- [ ] Entity는 public setter 없이 비즈니스 메서드로 상태를 변경한다.

## Blocked by

- Task 1-A

## Task 1-C. JSONB 저장 검증 테스트

## What to build

`BidNoticeSourcePayloadRepository`가 JSONB 원본 payload를 저장하고, `request_key` 중복을 막는지 검증한다.

## Acceptance criteria

- [ ] JsonNode payload 저장/조회 테스트가 통과한다.
- [ ] 같은 `request_key` 저장 시 unique constraint가 동작한다.
- [ ] 관련 Gradle 테스트가 통과한다.

## Blocked by

- Task 1-B
