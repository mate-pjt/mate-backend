package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import java.time.OffsetDateTime
import java.util.UUID

/** source별 준비 작업과 fenced DB apply를 coordinator 분기 밖으로 분리하는 strategy다. */
interface CompanyProfileEnrichmentStepExecutor {
    val type: CompanyProfileEnrichmentStepType

    /** 외부/file 작업이 있다면 transaction 밖에서 수행하고 typed 결과만 반환한다. */
    fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation

    /** lease fence 확인 뒤 필요한 짧은 DB apply를 수행하며 기본 구현은 결과를 그대로 사용한다. */
    fun applyWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: CompanyProfileEnrichmentStepPreparation,
    ): CompanyProfileEnrichmentStepExecution = preparation.requireExecution()

    /** attempt 4 lease expiry에서 source cursor만으로 terminal 결과를 복구할 수 있으면 반환한다. */
    fun recoverExpiredWithinFence(
        claim: CompanyProfileEnrichmentStepClaim,
        expiredAt: OffsetDateTime,
    ): ExpiredCompanyProfileEnrichmentStepRecoveryResult? = null
}

/** source별 attempt 4 cursor 복구가 common EXPIRED terminal 전이에 전달하는 작은 결과다. */
data class ExpiredCompanyProfileEnrichmentStepRecoveryResult(
    val execution: CompanyProfileEnrichmentStepExecution,
) {
    init {
        require(execution.status.terminal) { "Expired enrichment recovery must produce a terminal result" }
    }
}

/** transaction 밖에서 준비한 source별 결과를 fenced apply까지 전달하는 marker다. */
interface CompanyProfileEnrichmentStepPreparation

/** executor가 원문 없이 terminal/retry 상태와 안전한 실패 분류만 전달하는 결과다. */
data class CompanyProfileEnrichmentStepExecution(
    val status: CompanyProfileEnrichmentStepStatus,
    val reportSnapshotId: UUID? = null,
    val failureCategory: String? = null,
) : CompanyProfileEnrichmentStepPreparation {
    init {
        require(status != CompanyProfileEnrichmentStepStatus.PENDING && status != CompanyProfileEnrichmentStepStatus.PROCESSING) {
            "Prepared enrichment execution must be a completion or retry outcome"
        }
        require(reportSnapshotId == null || status == CompanyProfileEnrichmentStepStatus.SUCCESS) {
            "Only a successful execution may retain a report snapshot"
        }
        require(
            (status in FAILURE_STATUSES) == (failureCategory != null),
        ) { "Failure execution must have only a safe failure category" }
    }

    private companion object {
        val FAILURE_STATUSES =
            setOf(
                CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
                CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            )
    }
}

/** payload가 필요 없는 executor 결과만 허용하고 잘못 연결된 strategy를 안전하게 거부한다. */
fun CompanyProfileEnrichmentStepPreparation.requireExecution(): CompanyProfileEnrichmentStepExecution =
    this as? CompanyProfileEnrichmentStepExecution
        ?: throw IllegalArgumentException("Enrichment step preparation type does not match executor")
