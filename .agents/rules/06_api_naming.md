# 🌐 제12장. API 설계 & 제13장. 네이밍 컨벤션

## 12. API 설계 규칙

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

## 13. 네이밍 컨벤션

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
