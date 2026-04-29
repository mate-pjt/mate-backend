# 🏗️ 제1장. 프로젝트 메타 정보 & 제2장. 아키텍처

## 1. 프로젝트 메타 정보

| 항목 | 값 |
|---|---|
| Java | 25 (LTS) |
| Spring Boot | 4.0.x |
| Build Tool | Gradle (Kotlin DSL) |
| DB | PostgreSQL |
| Migration | Flyway |
| 동시성 모델 | Virtual Threads |
| 베이스 패키지 | `kr.co.mate.mate_api` |

---

## 2. 아키텍처 (Architecture)

### 2.1 계층 구조 (절대 규칙)
```
Controller → Service → Repository
     ↓           ↓
    DTO        Entity
```
- Controller는 Service만 의존한다. Repository를 직접 호출하면 **위반**.
- Service는 다른 Service를 직접 주입받을 수 있되, **순환 참조가 발생하면 즉시 Event 기반으로 분리**한다.
- Repository는 어떤 계층도 의존하지 않는다.

### 2.2 패키지 구조
```
kr.co.mate.mate_api/
├── global/
│   ├── config/           # 설정 클래스 (Security, Web, JPA, Scheduler 등)
│   ├── common/           # CommonResponse, BaseEntity, 페이지네이션 등
│   ├── exception/        # ErrorCode, MateException, GlobalExceptionHandler
│   ├── logging/          # AppLog
│   ├── auth/             # JWT 필터, TokenProvider, SecurityConfig
│   └── event/            # 공통 이벤트 인프라
├── domain/
│   ├── member/
│   │   ├── controller/
│   │   ├── service/
│   │   ├── repository/
│   │   ├── entity/
│   │   ├── dto/
│   │   ├── exception/    # MemberErrorCode
│   │   └── event/        # 도메인 이벤트
│   ├── bid/
│   ├── mate/
│   ├── proposal/
│   └── subscription/
```
- **도메인 패키지 안에는 반드시 위 7개 하위 패키지만 존재**한다. 임의로 `util/`, `helper/`, `mapper/` 등을 만들지 않는다.
- 도메인 간 공유가 필요한 유틸은 `global/common/`에 둔다.

### 2.3 의존 방향 (금지 사항)
| 출발 | → 도착 | 허용 여부 |
|---|---|---|
| Controller | Service | ✅ |
| Controller | Repository | ❌ **절대 금지** |
| Controller | Entity | ❌ **절대 금지** (DTO만) |
| Service | Repository | ✅ |
| Service | 다른 도메인 Service | ⚠️ 허용하되 순환 시 Event로 분리 |
| Repository | Service | ❌ **절대 금지** |
| Entity | DTO | ❌ **절대 금지** |
| DTO | Entity | ❌ (변환은 Service에서) |
