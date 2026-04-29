# 🔄 제5장. Controller & 제6장. Service & 제7장. Repository

## 5. Controller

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

## 6. Service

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
- **트랜잭션 안에서 외부 API 호출(RestClient 등) 절대 금지.** 트랜잭션 밖에서 호출하고 결과를 받아서 트랜잭션 안에서 저장. 외부 API 대기 시간 동안 DB 커넥션 고갈(롱 트랜잭션)을 방지하기 위함이다.
- **롱 트랜잭션 방지 (Chunk 단위 처리):** 다량의 외부 API 데이터를 루프나 페이징으로 동기화할 때는 서비스 메서드의 `@Transactional`을 제거하고, 외부 호출 완료 후 순수 DB 연산 구간에만 `TransactionTemplate`을 사용하여 **페이지/청크 단위로 트랜잭션을 매우 짧게 끊어서** 커넥션 점유 시간을 최소화한다.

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

## 7. Repository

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
- **조회 N+1 발생 시 즉시 `@EntityGraph`, `fetch join` 또는 `IN` 쿼리로 해결.** (특히 for 루프 내부에서 단건 조회를 반복하는 행위 절대 금지. 루프 진입 전 `findBy...In()`으로 미리 벌크 조회하여 Map으로 변환 후 매핑할 것)

### 7.3 대용량 데이터 처리 (Bulk Processing)
- **벌크 인서트 (Bulk Insert):** 엔티티의 PK 생성 전략이 `GenerationType.IDENTITY`인 경우, Hibernate 특성상 Spring Data JPA의 `saveAll()`은 배치 처리가 불가능하고 하나씩 개별 INSERT 쿼리를 발생시킨다. 대량 데이터 삽입 시에는 **반드시 `NamedParameterJdbcTemplate`의 `batchUpdate()`를 활용한 전용 BulkRepository를 직접 구현**해야 한다.
- **벌크 업데이트 (Bulk Update):** JPA의 Dirty Checking은 변경된 엔티티마다 개별 UPDATE 쿼리를 날리므로, 수천/수만 건 변경 시 성능 병목이 발생한다. 대규모 변경 시에는 `@Modifying` 쿼리나 JdbcTemplate 배치 업데이트를 사용한다.
