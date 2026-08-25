package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import java.time.OffsetDateTime
import java.util.UUID

fun interface CreateAccountBusinessConnectionUseCase {
    fun create(command: CreateAccountBusinessConnectionCommand): AccountBusinessConnectionResult
}

fun interface GetCurrentAccountBusinessConnectionUseCase {
    fun get(accountId: Long): AccountBusinessConnectionResult
}

fun interface ClearCurrentAccountBusinessConnectionUseCase {
    fun clear(accountId: Long)
}

/** transport의 원문은 service에서 정규화한 뒤에만 digest와 persistence 입력으로 사용한다. */
class CreateAccountBusinessConnectionCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val rawBusinessNumber: String,
) {
    init {
        require(accountId > 0L) { "Business connection account ID must be positive" }
    }

    override fun toString(): String =
        "CreateAccountBusinessConnectionCommand(accountId=$accountId, idempotencyKey=$idempotencyKey, request=[REDACTED])"
}

data class AccountBusinessConnectionResult(
    val connectionId: UUID,
    val businessNumber: String,
    val connectionStatus: AccountBusinessConnectionStatus,
    val verificationStatus: BusinessIdentityStatus,
    val enrichmentStatus: AccountBusinessConnectionEnrichmentStatus,
    val primaryIndustry: AccountBusinessConnectionPrimaryIndustryResult?,
    val companyProfile: SignupCompanyProfileResult,
    val enrichmentRun: CompanyProfileEnrichmentRunResult,
    val connectedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "AccountBusinessConnectionResult(connectionId=$connectionId, connectionStatus=$connectionStatus, " +
            "verificationStatus=$verificationStatus, enrichmentStatus=$enrichmentStatus, runId=${enrichmentRun.id}, values=[REDACTED])"
}

data class AccountBusinessConnectionPrimaryIndustryResult(
    val industryId: Long,
    val code: String,
    val name: String,
    val enrichedAt: OffsetDateTime,
)
