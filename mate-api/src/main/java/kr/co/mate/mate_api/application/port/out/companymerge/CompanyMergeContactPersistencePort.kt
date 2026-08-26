package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import java.time.OffsetDateTime
import java.util.UUID

fun interface CompanyMergeContactPersistencePort {
    fun submit(command: SubmitCompanyMergeContactPersistenceCommand): CompanyMergeContactPersistenceOutcome
}

data class SubmitCompanyMergeContactPersistenceCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val type: CompanyMergeContactType,
    val idempotencyKey: UUID,
    val requestHash: String,
    val message: String,
    val now: OffsetDateTime,
)

sealed interface CompanyMergeContactPersistenceOutcome {
    data class Success(
        val caseId: Long,
        val revision: Long,
    ) : CompanyMergeContactPersistenceOutcome

    data object NotFound : CompanyMergeContactPersistenceOutcome

    data object Forbidden : CompanyMergeContactPersistenceOutcome

    data object RevisionConflict : CompanyMergeContactPersistenceOutcome

    data object StateConflict : CompanyMergeContactPersistenceOutcome

    data object RequestConflict : CompanyMergeContactPersistenceOutcome
}
