package kr.co.mate.mate_api.application.port.input.companymerge

import java.util.UUID

interface CompanyMergeContactUseCase {
    fun appeal(command: SubmitCompanyMergeContactCommand): CompanyMergeCaseResult

    fun inquire(command: SubmitCompanyMergeContactCommand): CompanyMergeCaseResult
}

data class SubmitCompanyMergeContactCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val idempotencyKey: UUID,
    val message: String,
)
