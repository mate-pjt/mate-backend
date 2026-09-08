package kr.co.mate.mate_api.application.port.out.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeProposal
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 원 소속 identity와 발행 당시 전체 제안을 persistence로 전달한다. */
data class CompanyMembershipChangeRequestInsertCommand(
    val companyId: Long,
    val targetMembershipId: Long,
    val targetAccountId: Long,
    val issuerMembershipId: Long,
    val issuerAccountId: Long,
    val expectedMembershipVersion: Long,
    val proposal: CompanyMembershipChangeProposal,
    val createdAt: OffsetDateTime,
)

/** PENDING에서 한 번 종료할 결과. INVALIDATED의 처리자는 무효 상태를 확정한 명령 실행자다. */
data class CompanyMembershipChangeRequestCompleteCommand(
    val requestId: Long,
    val expectedVersion: Long,
    val status: CompanyMembershipChangeRequestStatus,
    val processedAt: OffsetDateTime,
    val processedByAccountId: Long,
    val appliedMembershipVersion: Long? = null,
    val invalidationReason: CompanyMembershipChangeInvalidationReason? = null,
) {
    init {
        if (requestId <= 0 ||
            expectedVersion <= 0 ||
            processedByAccountId <= 0 ||
            status == CompanyMembershipChangeRequestStatus.PENDING ||
            (status == CompanyMembershipChangeRequestStatus.APPLIED) != (appliedMembershipVersion != null) ||
            (appliedMembershipVersion != null && appliedMembershipVersion <= 0) ||
            (status == CompanyMembershipChangeRequestStatus.INVALIDATED) != (invalidationReason != null)
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "변경 요청 종료 결과가 유효하지 않습니다.")
        }
    }
}

/** 표시 이름을 현재 값으로 덮어쓰지 않는 요청 저장 결과. status는 DB 상태이며 실효 상태는 별도 계산한다. */
data class CompanyMembershipChangeRequestRecord(
    val id: Long,
    val companyId: Long,
    val targetMembershipId: Long,
    val targetAccountId: Long,
    val issuerMembershipId: Long,
    val issuerAccountId: Long,
    val expectedMembershipVersion: Long,
    val proposal: CompanyMembershipChangeProposal,
    val status: CompanyMembershipChangeRequestStatus,
    val version: Long,
    val createdAt: OffsetDateTime,
    val processedAt: OffsetDateTime?,
    val processedByAccountId: Long?,
    val appliedMembershipVersion: Long?,
    val invalidationReason: CompanyMembershipChangeInvalidationReason?,
)
