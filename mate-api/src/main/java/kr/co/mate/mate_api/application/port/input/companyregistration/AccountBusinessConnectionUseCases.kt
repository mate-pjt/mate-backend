package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import java.time.OffsetDateTime
import java.util.UUID

fun interface CreateAccountBusinessConnectionUseCase {
    fun create(command: CreateAccountBusinessConnectionCommand): AccountBusinessConnectionResult
}

fun interface GetCurrentAccountBusinessConnectionUseCase {
    fun get(accountId: Long): AccountBusinessConnectionResult
}

/** 로그인한 계정의 사업자 연결을 해제한다. */
fun interface ClearCurrentAccountBusinessConnectionUseCase {
    /**
     * 활성 연결이 없으면 재요청도 성공한다. 계정이 비활성이면 해제를 거부한다.
     * 조회 후 새로 만든 연결을 보호하기 위해 지정한 ID가 현재 연결과 다르면 충돌 오류를 반환한다.
     *
     * @param accountId 인증된 계정의 ID
     * @param expectedConnectionId 화면에서 확인한 연결 ID. null이면 요청 처리 시점의 활성 연결을 해제한다.
     */
    fun clear(
        accountId: Long,
        expectedConnectionId: UUID?,
    )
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
    val businessStatus: NtsBusinessStatus? = null,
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
