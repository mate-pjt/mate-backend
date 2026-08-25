package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.util.UUID

/** 완료된 사업자번호 connection으로 미인증 회사와 최초 ADMIN을 만드는 입력 경계다. */
fun interface RegisterUnverifiedCompanyUseCase {
    fun register(command: RegisterUnverifiedCompanyCommand): RegisteredUnverifiedCompanyResult
}

/** 공개 회사값은 받지 않고 사용자가 정한 회사 소속 정보만 application에 전달한다. */
data class RegisterUnverifiedCompanyCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val connectionId: UUID,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val representative: Boolean,
    val positionName: String?,
) {
    init {
        require(accountId > 0L) { "Unverified company registration account ID must be positive" }
    }
}

data class RegisteredUnverifiedCompanyResult(
    val companyId: Long,
    val membershipId: Long,
    val role: CompanyRole,
    val verificationStatus: CompanyVerificationStatus,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
)
