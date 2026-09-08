package kr.co.mate.mate_api.application.port.out.companymembership.membershipchange

/** 요청 row와 전체 snapshot을 읽는다. 반환값 자체는 사용자의 조회 권한을 보장하지 않는다. */
interface CompanyMembershipChangeRequestQueryPort {
    /**
     * @param requestId 읽을 변경 요청 ID
     * @return 고정 snapshot을 포함한 요청. 없으면 null
     */
    fun findById(requestId: Long): CompanyMembershipChangeRequestRecord?

    /**
     * @param targetMembershipId 원 소속 ID. 재가입한 새 소속과 구분한다
     * @return DB에 남은 PENDING 한 건. 적용 가능 상태 계산은 호출자가 담당하며, 없으면 null
     */
    fun findPendingByTarget(targetMembershipId: Long): CompanyMembershipChangeRequestRecord?
}

/** 회사 lock을 선행한 transaction에서 요청과 상태를 저장하는 경계다. */
interface CompanyMembershipChangeRequestTransactionPort {
    /**
     * @param requestId 회사 lock 다음으로 잠글 요청 ID
     * @return 잠근 요청. 없으면 null. 호출 transaction이 종료될 때까지 잠금을 유지한다
     */
    fun findByIdForUpdate(requestId: Long): CompanyMembershipChangeRequestRecord?

    /**
     * 요청과 BEFORE/PROPOSED/ISSUER 권한을 하나의 transaction에 저장한다.
     * @param command 현재 발행 자격을 검증한 전체 고정 제안과 Clock 기준 생성 시각
     * @return version 1인 새 PENDING 요청
     * @throws PendingCompanyMembershipChangeRequestConflictException 같은 원 소속에 PENDING이 이미 있는 경우
     */
    fun insert(command: CompanyMembershipChangeRequestInsertCommand): CompanyMembershipChangeRequestRecord

    /**
     * @param command 기대 version과 terminal 결과. INVALIDATED 실행자는 무효 확정자이며 승낙자가 아니다
     * @return PENDING과 version이 맞아 한 번 종료했으면 true. 없거나 이미 변경됐으면 false
     */
    fun complete(command: CompanyMembershipChangeRequestCompleteCommand): Boolean
}

/** 같은 adapter를 주입할 때 사용하는 요청 조회·저장 계약이다. */
interface CompanyMembershipChangeRequestPort :
    CompanyMembershipChangeRequestQueryPort,
    CompanyMembershipChangeRequestTransactionPort

/** DB 단일 pending 제약 위반을 application의 요청 상충으로 구분한다. */
class PendingCompanyMembershipChangeRequestConflictException : RuntimeException("대상 소속에 대기 요청이 이미 있습니다.")
