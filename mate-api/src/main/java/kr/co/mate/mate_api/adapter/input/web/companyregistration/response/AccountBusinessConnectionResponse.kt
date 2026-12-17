package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyregistration.AccountBusinessConnectionResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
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
    val companyProfile: SignupCompanyProfileResponse,
    @field:Schema(description = "가입 화면 polling용 3-step 프로필 보강 진행률")
    val enrichmentRun: AccountBusinessConnectionEnrichmentRunResponse,
    val connectedAt: OffsetDateTime,
    @field:Schema(
        description = "국세청 사업자 상태. 폐업(CLOSED)은 등록할 수 없습니다. 조회 전이거나 확인할 수 없으면 null입니다.",
        allowableValues = ["ACTIVE", "SUSPENDED", "CLOSED"],
        nullable = true,
    )
    val businessStatus: String?,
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

/** 가입 화면 1초 polling에 필요한 run 진행률만 노출한다. */
data class AccountBusinessConnectionEnrichmentRunResponse(
    @field:Schema(description = "SIGNUP 프로필 보강 run ID")
    val runId: UUID,
    @field:Schema(description = "run 상태", example = "RUNNING")
    val status: String,
    @field:Schema(description = "고정 전체 step 수", example = "3")
    val totalSteps: Int,
    @field:Schema(description = "terminal 상태인 step 수", example = "1")
    val completedSteps: Int,
    @field:Schema(description = "정책 순서 NARA, G2B report, 공공조달 공사실적 step")
    val steps: List<AccountBusinessConnectionEnrichmentStepResponse>,
)

/** 원문 실패 분류를 제외한 source step 상태다. */
data class AccountBusinessConnectionEnrichmentStepResponse(
    @field:Schema(description = "보강 source step type", example = "NARA_REGISTERED_INDUSTRIES")
    val type: String,
    @field:Schema(description = "step 실행 상태", example = "SUCCESS")
    val status: String,
    @field:Schema(description = "현재까지 실행 attempt 수", example = "1", minimum = "0", maximum = "4")
    val attemptCount: Int,
    @field:Schema(description = "다음 retry 예정 시각. retry 대기가 아니면 null", nullable = true)
    val nextAttemptAt: OffsetDateTime?,
    @field:Schema(description = "terminal 완료 시각. 미완료면 null", nullable = true)
    val completedAt: OffsetDateTime?,
)

fun AccountBusinessConnectionResult.toResponse(): AccountBusinessConnectionResponse =
    AccountBusinessConnectionResponse(
        connectionId = connectionId,
        businessNumber = businessNumber,
        connectionStatus = connectionStatus.name,
        verificationStatus = verificationStatus.name,
        businessStatus = businessStatus?.name,
        enrichmentStatus = enrichmentStatus.name,
        primaryIndustry =
            primaryIndustry?.let {
                AccountBusinessConnectionPrimaryIndustryResponse(it.industryId, it.code, it.name, it.enrichedAt)
            },
        companyProfile = companyProfile.toResponse(),
        enrichmentRun =
            AccountBusinessConnectionEnrichmentRunResponse(
                runId = enrichmentRun.id,
                status = enrichmentRun.status.name,
                totalSteps = enrichmentRun.totalSteps,
                completedSteps = enrichmentRun.completedSteps,
                steps =
                    enrichmentRun.steps
                        .sortedBy { CompanyProfileEnrichmentPolicy.STEP_ORDER.indexOf(it.type) }
                        .map {
                            AccountBusinessConnectionEnrichmentStepResponse(
                                type = it.type.name,
                                status = it.status.name,
                                attemptCount = it.attemptCount,
                                nextAttemptAt = it.nextAttemptAt,
                                completedAt = it.completedAt,
                            )
                        },
            ),
        connectedAt = connectedAt,
    )
