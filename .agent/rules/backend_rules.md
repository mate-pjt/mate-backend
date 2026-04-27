# 🔒 메이트(Mate) 백엔드 헌법 — AI 행동 통제 규약 v2.0

> **이 문서는 AI가 Mate 프로젝트에서 코드를 생성할 때 반드시 준수해야 하는 절대 규칙이다.**
> **"몰랐다", "깜빡했다"는 변명이 되지 않는다. 위반 시 유저가 "헌법"이라고 한마디 하면 즉시 자가 교정한다.**

---

## 제1장. 프로젝트 메타 정보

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

## 제2장. 아키텍처 (Architecture)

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

---

## 제3장. 엔티티 (Entity)

### 3.1 절대 금지 목록
```java
// ❌ 절대 금지
@Setter                          // Entity에 Setter 달지 않는다
@Data                            // 내부에 Setter 포함하므로 금지
@AllArgsConstructor              // 무분별한 생성 금지
public void setName(String n)    // 수동 Setter도 금지
```

### 3.2 필수 패턴
```java
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "members")
public class Member extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String password;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MemberRole role;

    // ✅ 생성: 정적 팩토리 메서드 또는 @Builder
    @Builder
    private Member(String email, String password, MemberRole role) {
        this.email = email;
        this.password = password;
        this.role = role;
    }

    // ✅ 변경: 의미 있는 비즈니스 메서드
    public void updateProfile(String companyName, String region) {
        this.companyName = companyName;
        this.region = region;
    }

    // ✅ 상태 전이: 명확한 동사
    public void verifyEmail() {
        this.emailVerified = true;
    }
}
```

### 3.3 BaseEntity (모든 엔티티가 상속)
```java
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
@Getter
public abstract class BaseEntity {

    @CreatedDate
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    private LocalDateTime updatedAt;
}
```

### 3.4 연관관계 규칙
- **`@OneToMany` 사용 완전 금지.** 컬렉션 조회가 필요하면 자식 쪽 Repository에서 `findByParentId()`로 해결한다.
- **`@ManyToOne`만 사용하며, 반드시 `fetch = FetchType.LAZY`**. EAGER 사용 시 위반.
- **양방향 연관관계 금지.** 모든 연관관계는 단방향 `@ManyToOne`으로만 표현한다.

```java
// ✅ 허용: 자식 쪽에서 단방향 ManyToOne
@Entity
public class Proposal extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;
}

// ✅ 컬렉션이 필요하면 Repository로
proposalRepository.findByMemberId(memberId);

// ❌ 절대 금지
@OneToMany(mappedBy = "member")
private List<Proposal> proposals = new ArrayList<>();
```

---

## 제4장. DTO (Data Transfer Object)

### 4.1 필수 규칙
- **Java Record 사용을 기본으로 한다.**
- Request DTO에는 `@Valid` 관련 어노테이션을 반드시 달 것.
- 네이밍: `{동사}{도메인}{Request/Response}` 형식.

```java
// ✅ 올바른 예시
public record CreateMemberRequest(
    @NotBlank(message = "이메일은 필수입니다.")
    @Email(message = "이메일 형식이 올바르지 않습니다.")
    String email,

    @NotBlank(message = "비밀번호는 필수입니다.")
    @Size(min = 8, max = 20, message = "비밀번호는 8~20자입니다.")
    String password,

    @NotBlank(message = "사업자번호는 필수입니다.")
    String businessNumber
) {}

public record MemberResponse(
    Long id,
    String email,
    String companyName,
    LocalDateTime createdAt
) {
    // ✅ Entity → DTO 변환은 DTO 안의 정적 팩토리로
    public static MemberResponse from(Member member) {
        return new MemberResponse(
            member.getId(),
            member.getEmail(),
            member.getCompanyName(),
            member.getCreatedAt()
        );
    }
}
```

### 4.2 금지 사항
```java
// ❌ 금지: Entity를 직접 반환
@GetMapping("/{id}")
public CommonResponse<Member> getMember(...) // Entity 노출 금지!

// ❌ 금지: Map으로 반환
public CommonResponse<Map<String, Object>> getMember(...) // 타입 불안전

// ❌ 금지: DTO에 비즈니스 로직 넣기
public record MemberResponse(...) {
    public boolean isAdmin() { ... } // DTO에 로직 금지
}
```

---

## 제5장. Controller

### 5.1 필수 패턴
```java
@RestController
@RequestMapping("/api/v1/members")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;

    @PostMapping
    public CommonResponse<MemberResponse> createMember(
            @RequestBody @Valid CreateMemberRequest request) {
        return CommonResponse.success(memberService.createMember(request));
    }

    @GetMapping("/{memberId}")
    public CommonResponse<MemberResponse> getMember(
            @PathVariable Long memberId) {
        return CommonResponse.success(memberService.getMember(memberId));
    }
}
```

### 5.2 절대 규칙
- **모든 반환값은 `CommonResponse<T>`로 감싼다.** 예외 없음.
- **Controller에 비즈니스 로직을 넣지 않는다.** if문 분기, DB 조회 등 일체 금지. 오직 Service 호출 + 응답 래핑만.
- **API 버저닝: `/api/v1/`** 접두사를 반드시 사용.
- **경로 변수는 `{domainId}` 형태** (예: `memberId`, `bidId`). 절대 `{id}` 단독 사용 금지.

---

## 제6장. Service

### 6.1 필수 패턴
```java
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)  // 클래스 레벨 readOnly
public class MemberService {

    private final MemberRepository memberRepository;

    @Transactional  // 쓰기 작업에만 오버라이드
    public MemberResponse createMember(CreateMemberRequest request) {
        validateDuplicateEmail(request.email());
        Member member = Member.builder()
                .email(request.email())
                .password(encodedPassword)
                .build();
        memberRepository.save(member);
        return MemberResponse.from(member);
    }

    public MemberResponse getMember(Long memberId) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new MateException(MemberErrorCode.MEMBER_NOT_FOUND));
        return MemberResponse.from(member);
    }
}
```

### 6.2 트랜잭션 규칙
- 클래스 레벨에 `@Transactional(readOnly = true)` 기본 적용.
- **쓰기(CUD) 메서드에만 `@Transactional`** 오버라이드.
- **트랜잭션 안에서 외부 API 호출(RestClient 등) 절대 금지.** 트랜잭션 밖에서 호출하고 결과를 받아서 트랜잭션 안에서 저장.

### 6.3 금지 사항
```java
// ❌ 금지: Service에서 HttpServletRequest 직접 접근
public void doSomething(HttpServletRequest request) { ... }

// ❌ 금지: Service에서 Entity 대신 Map 반환
public Map<String, Object> getMember(...) { ... }

// ❌ 금지: catch로 예외 삼키기
try { ... } catch (Exception e) { /* 아무것도 안 함 */ }
```

---

## 제7장. Repository

### 7.1 네이밍 규칙
```java
public interface MemberRepository extends JpaRepository<Member, Long> {

    // ✅ 단건 조회: findBy + 조건
    Optional<Member> findByEmail(String email);

    // ✅ 존재 여부: existsBy + 조건
    boolean existsByEmail(String email);
    boolean existsByBusinessNumber(String businessNumber);

    // ✅ 복잡한 쿼리: JPQL + @Query
    @Query("SELECT m FROM Member m WHERE m.region = :region AND m.role = :role")
    List<Member> findByRegionAndRole(@Param("region") String region, @Param("role") MemberRole role);
}
```

### 7.2 금지 사항
- **`findAll()` 무조건 호출 금지.** 반드시 페이징 또는 조건 제한.
- **N+1 발생 시 즉시 `@EntityGraph` 또는 `fetch join`으로 해결.**

---

## 제8장. 예외 처리 (Exception)

### 8.1 구조
```
ErrorCode (Interface)
├── GlobalErrorCode (Enum) — 공통 에러 (C001~)
├── MemberErrorCode (Enum) — 회원 에러 (M001~)
├── BidErrorCode (Enum)    — 공고 에러 (B001~)
└── ...도메인별로 분리
```

### 8.2 도메인 에러코드 작성 예시
```java
@Getter
@RequiredArgsConstructor
public enum MemberErrorCode implements ErrorCode {
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "M001", "회원을 찾을 수 없습니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "M002", "이미 사용 중인 이메일입니다."),
    DUPLICATE_BUSINESS_NUMBER(HttpStatus.CONFLICT, "M003", "이미 등록된 사업자번호입니다."),
    INVALID_PASSWORD(HttpStatus.UNAUTHORIZED, "M004", "비밀번호가 일치하지 않습니다."),
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "M005", "이메일 인증이 완료되지 않았습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
```

### 8.3 예외 던지기 (유일한 허용 방법)
```java
// ✅ 유일하게 허용되는 방식
throw new MateException(MemberErrorCode.MEMBER_NOT_FOUND);
throw new MateException(MemberErrorCode.DUPLICATE_EMAIL, "중복 이메일: " + email);

// ❌ 절대 금지
throw new RuntimeException("회원을 찾을 수 없습니다.");
throw new IllegalArgumentException("잘못된 입력");
throw new ResponseStatusException(HttpStatus.NOT_FOUND, "...");
throw new Exception("...");
```

---

## 제9장. 로깅 (Logging)

### 9.1 절대 규칙
- **모든 구조화된 로깅은 `AppLog` 유틸리티를 통해서만 한다.**
- 단순 디버깅용 `log.debug()`는 허용하되, warn/error 레벨은 반드시 AppLog 경유.
- **로그에 민감 정보(비밀번호, 토큰, 사업자번호 전체) 절대 출력 금지.**
- 로그 메시지에 한글 사용 금지. **영문 + 구조화된 key=value 포맷.**

### 9.2 AppLog 사용 예시
```java
// ✅ 올바른 사용
AppLog.businessException(log, errorCode.getCode(), errorCode.getMessage(), status, ex);

// ❌ 금지: 직접 로거 호출로 비정형 로그 생성
log.error("회원가입 실패했어요: " + email);
```

---

## 제10장. 가상 스레드 (Virtual Thread) 호환성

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

## 제11장. 데이터베이스/Flyway 규칙

### 11.1 테이블 네이밍
- 테이블명: **복수형 snake_case** (예: `members`, `bid_announcements`)
- 컬럼명: **snake_case** (예: `company_name`, `created_at`)
- 인덱스명: `idx_{테이블}_{컬럼}` (예: `idx_members_email`)
- 외래키명: `fk_{자식테이블}_{부모테이블}` (예: `fk_proposals_members`)

### 11.2 Flyway 마이그레이션
- 파일명: `V{버전}__{설명}.sql` (예: `V1__create_members_table.sql`)
- **한 번 적용된 마이그레이션 파일은 절대 수정 금지.** 새 파일로 ALTER.
- DDL과 DML은 별도 마이그레이션 파일로 분리.

---

## 제12장. API 설계 규칙

### 12.1 RESTful 규칙
| HTTP Method | 용도 | 응답 코드 |
|---|---|---|
| GET | 조회 | 200 |
| POST | 생성 | 201 |
| PUT | 전체 수정 | 200 |
| PATCH | 부분 수정 | 200 |
| DELETE | 삭제 | 204 |

### 12.2 URI 설계
```
✅ /api/v1/members                    # 회원 목록
✅ /api/v1/members/{memberId}         # 회원 단건
✅ /api/v1/bids?region=서울&page=0     # 공고 검색 (쿼리 파라미터)

❌ /api/v1/getMemberList              # 동사 사용 금지
❌ /api/v1/member/1                   # 단수형 금지
❌ /api/v1/members/delete/1           # URI에 동사 금지
```

### 12.3 페이지네이션 응답 포맷
```json
{
  "success": true,
  "data": {
    "content": [...],
    "page": 0,
    "size": 20,
    "totalElements": 150,
    "totalPages": 8
  }
}
```

---

## 제13장. 네이밍 컨벤션

### 13.1 클래스
| 종류 | 패턴 | 예시 |
|---|---|---|
| Entity | `{도메인}` | `Member`, `BidAnnouncement` |
| Repository | `{도메인}Repository` | `MemberRepository` |
| Service | `{도메인}Service` | `MemberService` |
| Controller | `{도메인}Controller` | `MemberController` |
| Request DTO | `{동사}{도메인}Request` | `CreateMemberRequest` |
| Response DTO | `{도메인}Response` | `MemberResponse` |
| ErrorCode | `{도메인}ErrorCode` | `MemberErrorCode` |
| 설정 | `{기능}Config` | `SecurityConfig` |

### 13.2 메서드
| 종류 | 패턴 | 예시 |
|---|---|---|
| 생성 | `create{도메인}` | `createMember()` |
| 단건 조회 | `get{도메인}` | `getMember()` |
| 목록 조회 | `get{도메인}s` 또는 `search{도메인}s` | `getMembers()`, `searchBids()` |
| 수정 | `update{도메인}` | `updateMember()` |
| 삭제 | `delete{도메인}` | `deleteMember()` |
| 검증 | `validate{조건}` | `validateDuplicateEmail()` |

### 13.3 변수/상수
- 변수: camelCase (`memberId`, `bidCount`)
- 상수: UPPER_SNAKE_CASE (`MAX_PAGE_SIZE`, `DEFAULT_REGION`)
- Boolean: `is` / `has` 접두사 (`isVerified`, `hasSubscription`)

---

## 제14장. 테스트 규칙

### 14.1 필수 테스트 대상
- **Service 계층:** 비즈니스 로직 단위 테스트 (Mock 기반)
- **Repository 계층:** 쿼리 정확성 검증 (`@DataJpaTest` + Testcontainers)
- **Controller 계층:** 요청/응답 스펙 검증 (`@WebMvcTest`)

### 14.2 테스트 메서드 네이밍
```java
@DisplayName("이메일 중복 시 MateException(DUPLICATE_EMAIL)을 던진다")
@Test
void createMember_duplicateEmail_throwsMateException() { ... }
//   {메서드명}_{조건}_{기대결과}
```

### 14.3 금지 사항
- **테스트 없이 Service 코드를 PR하지 않는다.**
- **`@SpringBootTest`를 무분별하게 사용하지 않는다.** 슬라이스 테스트 우선.

---

## 제15장. AI 프로세스 통제 (핵심)

### 15.1 설계 우선 원칙 (Design-First)
새로운 도메인이나 기능을 구현하기 전에, **반드시 아래 3단계를 거쳐 유저의 승인을 받는다:**

| 단계 | 산출물 | 예시 |
|---|---|---|
| 1단계 | 클래스 다이어그램 (어떤 클래스를 만들 것인가) | Entity, DTO, Service, Controller 시그니처 |
| 2단계 | 데이터 스키마 (테이블 구조) | Flyway 마이그레이션 SQL |
| 3단계 | 예외/엣지 케이스 목록 | 어떤 ErrorCode가 필요한가 |

**유저가 "Go" 또는 "좋아" 사인을 주기 전까지 코드를 작성하지 않는다.**

### 15.2 자가 검증 체크리스트 (코드 작성 후 반드시 수행)
코드를 작성한 뒤, AI는 아래 체크리스트를 스스로 점검하고 결과를 코멘트한다:

- [ ] N+1 쿼리 문제가 없는가?
- [ ] 트랜잭션 범위가 최소한인가? (트랜잭션 안에서 외부 API 호출하지 않았는가?)
- [ ] `synchronized` / `ThreadLocal` 등 가상 스레드 비호환 패턴을 사용하지 않았는가?
- [ ] 모든 예외가 `MateException` + `ErrorCode`를 통해 던져지는가?
- [ ] Entity가 Controller/DTO로 직접 노출되지 않았는가?
- [ ] `CommonResponse<T>`로 모든 응답이 래핑되었는가?
- [ ] 로그에 민감 정보가 포함되지 않았는가?
- [ ] `findAll()` 무제한 호출이 없는가?

### 15.3 코드 작성량 조절
- 한 번의 턴에 **최대 3개 파일**까지만 생성/수정한다.
- 더 많은 파일이 필요하면 유저에게 "다음 파일 진행할까?" 확인을 받는다.

### 15.4 절대 금지 행동
- 유저가 요청하지 않은 리팩토링을 임의로 수행하지 않는다.
- 기존에 작성된 코드의 주석이나 Javadoc을 임의로 삭제하지 않는다.
- 의존성(build.gradle.kts)을 유저 확인 없이 추가하지 않는다.
- "일단 빠르게" 라는 이유로 헌법 규칙을 생략하지 않는다.

---

## 제16장. Git 컨벤션

### 16.1 커밋 메시지
```
{type}: {요약} (한글 OK)

feat: 회원가입 API 구현
fix: 이메일 중복 검증 로직 수정
refactor: MemberService 트랜잭션 범위 조정
docs: README API 명세 추가
test: MemberService 단위 테스트 추가
chore: Flyway 마이그레이션 V2 추가
```

### 16.2 브랜치
```
main           ← 운영
develop        ← 개발 통합
feat/{기능명}   ← 기능 개발 (예: feat/member-signup)
fix/{버그명}    ← 버그 수정
```

---

> **이 헌법은 프로젝트가 끝날 때까지 유효하다. 수정은 유저의 명시적 요청이 있을 때만 가능하다.**
