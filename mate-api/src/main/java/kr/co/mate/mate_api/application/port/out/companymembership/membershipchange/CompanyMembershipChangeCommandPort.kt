package kr.co.mate.mate_api.application.port.out.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 명령의 key와 확정 결과 참조를 보존한다. operation이 달라도 같은 회사·계정의 key를 공유한다. */
interface CompanyMembershipChangeCommandPort {
    /**
     * @param companyId 요청 소유 회사 ID
     * @param actorAccountId 지금 명령을 실행하는 계정 ID
     * @param requestKey 클라이언트가 동일 명령 재시도에 사용하는 UUID
     * @return 과거 확정 결과와 fingerprint. 아직 소비하지 않은 key이면 null
     */
    fun find(
        companyId: Long,
        actorAccountId: Long,
        requestKey: UUID,
    ): CompanyMembershipChangeCommandRecord?

    /**
     * @param command 요청 생성 또는 terminal 저장과 같은 transaction에서 보존할 명령 결과
     * @throws CompanyMembershipChangeCommandKeyConflictException 같은 회사·계정의 key가 이미 저장된 경우
     */
    fun insert(command: CompanyMembershipChangeCommandRecord)
}

/** 원래 명령과 그 시점의 결과 참조다. 현재 요청 row가 변해도 이 기록은 덮어쓰지 않는다. */
data class CompanyMembershipChangeCommandRecord(
    val companyId: Long,
    val actorAccountId: Long,
    val operation: CompanyMembershipChangeOperation,
    val requestKey: UUID,
    val fingerprint: String,
    val requestId: Long,
    val resultStatus: CompanyMembershipChangeRequestStatus,
    val resultRequestVersion: Long,
    val appliedMembershipVersion: Long?,
    val processedAt: OffsetDateTime,
)

/** 같은 key의 동시 저장을 application의 명령 상충으로 구분한다. */
class CompanyMembershipChangeCommandKeyConflictException : RuntimeException("이미 사용한 변경 요청 key입니다.")
