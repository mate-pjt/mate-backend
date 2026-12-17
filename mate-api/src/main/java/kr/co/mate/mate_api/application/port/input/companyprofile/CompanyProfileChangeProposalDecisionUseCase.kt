package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyCapabilityProposalField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import java.util.UUID

/** active company ADMIN이 proposal item batch를 원자적으로 결정하는 경계다. */
fun interface DecideCompanyProfileChangeProposalUseCase {
    /** 한 proposal의 item 결정을 단일 batch로 적용한다. */
    fun decide(command: DecideCompanyProfileChangeProposalCommand): CompanyProfileProposalDecisionOutcome
}

/** ADMIN 주체와 company/proposal scope 및 결정 item을 전달한다. */
data class DecideCompanyProfileChangeProposalCommand(
    val accountId: Long,
    val companyId: Long,
    val proposalId: UUID,
    val items: List<CompanyProfileProposalItemDecisionCommand>,
)

/** expectedVersion은 item optimistic token이며 target expected version과 구분된다. */
data class CompanyProfileProposalItemDecisionCommand(
    val itemId: UUID,
    val decision: CompanyProfileProposalDecision,
    val expectedVersion: Long,
    /** null이면 항목 전체를 결정한다. */
    val acceptedCapabilityField: CompanyCapabilityProposalField? = null,
)

/** 성공 또는 typed conflict와 결정 직후 최신 proposal 상태를 함께 반환한다. */
sealed interface CompanyProfileProposalDecisionOutcome {
    val latest: CompanyProfileChangeProposalResult

    /** batch 전체가 원자적으로 반영된 결과다. */
    data class Completed(
        override val latest: CompanyProfileChangeProposalResult,
    ) : CompanyProfileProposalDecisionOutcome

    /** write 없이 거부된 이유와 최신 상태를 제공하는 결과다. */
    data class Conflict(
        val reason: CompanyProfileProposalConflictReason,
        override val latest: CompanyProfileChangeProposalResult,
    ) : CompanyProfileProposalDecisionOutcome
}

/** item optimistic token·terminal first writer·target stale를 구분하는 409 사유다. */
enum class CompanyProfileProposalConflictReason {
    ITEM_VERSION_CONFLICT,
    ITEM_ALREADY_DECIDED,
    ITEM_SUPERSEDED,
    ITEM_INVALIDATED,
    TARGET_STALE,
    INDUSTRY_FINAL_STATE_CONFLICT,
}
