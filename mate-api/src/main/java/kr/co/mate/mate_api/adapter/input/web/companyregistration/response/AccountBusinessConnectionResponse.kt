package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionResult
import java.time.OffsetDateTime
import java.util.UUID

/** 회사나 다른 Account 정보를 포함하지 않는 번호-only connection 응답이다. */
class AccountBusinessConnectionResponse(
    val connectionId: UUID,
    val businessNumber: String,
    val connectionStatus: String,
    val verificationStatus: String,
    val enrichmentStatus: String,
    val primaryIndustry: AccountBusinessConnectionPrimaryIndustryResponse?,
    val connectedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "AccountBusinessConnectionResponse(connectionId=$connectionId, connectionStatus=$connectionStatus, " +
            "verificationStatus=$verificationStatus, enrichmentStatus=$enrichmentStatus, values=[REDACTED])"
}

data class AccountBusinessConnectionPrimaryIndustryResponse(
    val industryId: Long,
    val code: String,
    val name: String,
    val enrichedAt: OffsetDateTime,
)

fun AccountBusinessConnectionResult.toResponse(): AccountBusinessConnectionResponse =
    AccountBusinessConnectionResponse(
        connectionId = connectionId,
        businessNumber = businessNumber,
        connectionStatus = connectionStatus.name,
        verificationStatus = verificationStatus.name,
        enrichmentStatus = enrichmentStatus.name,
        primaryIndustry =
            primaryIndustry?.let {
                AccountBusinessConnectionPrimaryIndustryResponse(it.industryId, it.code, it.name, it.enrichedAt)
            },
        connectedAt = connectedAt,
    )
