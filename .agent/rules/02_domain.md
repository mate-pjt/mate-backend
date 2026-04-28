# 📦 제3장. 엔티티 (Entity) & 제4장. DTO

## 3. 엔티티 (Entity)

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

## 4. DTO (Data Transfer Object)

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
