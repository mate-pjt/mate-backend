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
- **N+1 발생 시 즉시 `@EntityGraph` 또는 `fetch join`으로 해결.**
