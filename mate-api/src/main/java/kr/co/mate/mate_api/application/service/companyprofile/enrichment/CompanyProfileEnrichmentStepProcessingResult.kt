package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import java.util.UUID

/** 유효 fence에서 상태를 반영했는지 또는 stale 결과를 폐기했는지 worker에 반환한다. */
sealed interface CompanyProfileEnrichmentStepCommitResult {
    /** step이 retry 또는 terminal 상태로 실제 반영된 결과다. */
    data class Applied(
        val status: CompanyProfileEnrichmentStepStatus,
    ) : CompanyProfileEnrichmentStepCommitResult

    /** 취소·만료·stale fence 때문에 source 결과를 반영하지 않은 결과다. */
    data object Discarded : CompanyProfileEnrichmentStepCommitResult
}

/** 만료 lease 한 건의 source와 attempt 및 실제 recovery 상태다. */
data class CompanyProfileEnrichmentStepRecoveryResult(
    val runId: UUID,
    val stepId: UUID,
    val stepType: CompanyProfileEnrichmentStepType,
    val attemptCount: Int,
    val status: CompanyProfileEnrichmentStepStatus,
)
