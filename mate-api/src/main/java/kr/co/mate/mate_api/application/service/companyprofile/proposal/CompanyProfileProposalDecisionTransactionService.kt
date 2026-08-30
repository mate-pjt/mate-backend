package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalStoredDecision
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryAcceptedChange
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryDecisionState
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecisionPolicy
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 모든 lock·prepare·교차 검증을 끝낸 뒤 family apply와 item/header 결정을 원자 적용한다. */
@Service
class CompanyProfileProposalDecisionTransactionService(
    private val authorization: CompanyAuthorizationUseCase,
    private val statePort: CompanyProfileProposalDecisionPersistencePort,
    private val aggregatePort: CompanyProfileProposalAggregatePersistencePort,
    private val capabilityPort: CompanyCapabilityProposalDecisionPort,
    private val certificationPort: CompanyCertificationProposalDecisionPort,
    private val membershipPort: CompanyIndustryMembershipProposalDecisionPort,
    private val representativePort: CompanyIndustryRepresentativeProposalDecisionPort,
    private val basicInformationPort: CompanyProfileBasicInformationProposalDecisionPort,
    private val clock: Clock,
) {
    @Transactional
    fun decide(
        accountId: Long,
        companyId: Long,
        proposalId: UUID,
        requests: List<CompanyProfileProposalItemDecisionCommand>,
    ): CompanyProfileProposalDecisionTransactionOutcome {
        if (!statePort.lockCompany(companyId)) notFound()
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW)
        validateRequests(requests)
        val proposal = statePort.lockProposal(companyId, proposalId) ?: notFound()
        val orderedRequests = requests.sortedBy(CompanyProfileProposalItemDecisionCommand::itemId)
        val items = statePort.lockItems(companyId, proposalId, orderedRequests.map { it.itemId })
        if (items.size != orderedRequests.size) notFound()
        validateItemTokens(items, orderedRequests)?.let { return CompanyProfileProposalDecisionTransactionOutcome.Conflict(it) }

        val accepts = orderedRequests.filter { it.decision == CompanyProfileProposalDecision.ACCEPT }
        val itemById = items.associateBy(LockedCompanyProfileProposalItem::id)
        val industryAccepts =
            accepts.map { required(itemById[it.itemId]) }.filter {
                it.fieldType ==
                    CompanyProfileProposalFieldType.INDUSTRY
            }
        val currentIndustryState =
            if (industryAccepts.isEmpty()) {
                null
            } else {
                val representative = representativePort.lockCurrent(companyId)
                CompanyProfileIndustryDecisionState(
                    activeIndustryIds = membershipPort.lockActiveIndustryIds(companyId),
                    representativeStatus = representative.status,
                    representativeIndustryId = representative.selectedIndustryId,
                ) to representative
            }

        val decisionTime = batchDecisionTime(proposal, items)
        val prepared =
            prepareAll(
                proposal,
                accepts.map { required(itemById[it.itemId]) },
                currentIndustryState?.second,
                decisionTime,
            )
        prepared.conflict?.let { return CompanyProfileProposalDecisionTransactionOutcome.Conflict(it) }
        if (currentIndustryState != null &&
            !CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(currentIndustryState.first, prepared.industryChanges())
        ) {
            return CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                CompanyProfileProposalConflictReason.INDUSTRY_FINAL_STATE_CONFLICT,
            )
        }

        prepared.basicInformation?.let { basicInformationPort.apply(it, decisionTime) }
        prepared.memberships.forEach { membershipPort.apply(it, accountId, decisionTime) }
        prepared.capabilities.forEach { capabilityPort.apply(it, accountId, decisionTime) }
        prepared.certifications.forEach { certificationPort.apply(it, accountId, decisionTime) }
        prepared.representatives.forEach { representativePort.apply(it, accountId, decisionTime) }
        statePort.applyDecisions(
            orderedRequests.map { CompanyProfileProposalStoredDecision(it.itemId, it.expectedVersion, it.decision) },
            accountId,
            decisionTime,
        )
        val counts = aggregatePort.findItemStatusCounts(setOf(proposalId))[proposalId] ?: persistenceError()
        statePort.updateAggregate(proposalId, CompanyProfileProposalPolicy.aggregateStatus(counts), decisionTime)
        return CompanyProfileProposalDecisionTransactionOutcome.Completed
    }

    private fun validateRequests(requests: List<CompanyProfileProposalItemDecisionCommand>) {
        if (requests.isEmpty() || requests.size > MAX_BATCH_ITEMS) invalidDecision()
        if (requests.distinctBy { it.itemId }.size != requests.size) invalidDecision()
        if (requests.any { it.expectedVersion <= 0L }) invalidDecision()
    }

    private fun invalidDecision(): Nothing = throw MateException(CompanyProfileProposalErrorCode.INVALID_DECISION)

    private fun validateItemTokens(
        items: List<LockedCompanyProfileProposalItem>,
        requests: List<CompanyProfileProposalItemDecisionCommand>,
    ): CompanyProfileProposalConflictReason? {
        val byId = items.associateBy(LockedCompanyProfileProposalItem::id)
        requests.forEach { request ->
            val item = required(byId[request.itemId])
            when (item.status) {
                CompanyProfileProposalItemStatus.ACCEPTED, CompanyProfileProposalItemStatus.REJECTED ->
                    return CompanyProfileProposalConflictReason.ITEM_ALREADY_DECIDED
                CompanyProfileProposalItemStatus.SUPERSEDED -> return CompanyProfileProposalConflictReason.ITEM_SUPERSEDED
                CompanyProfileProposalItemStatus.PENDING -> Unit
            }
            if (item.version != request.expectedVersion) return CompanyProfileProposalConflictReason.ITEM_VERSION_CONFLICT
        }
        return null
    }

    private fun prepareAll(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
        representativeCurrent: kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent?,
        decisionTime: OffsetDateTime,
    ): PreparedCompanyProfileProposalBatch {
        val batch = PreparedCompanyProfileProposalBatch()
        val basicItems = items.filter { item -> item.fieldType == CompanyProfileProposalFieldType.BASIC_INFORMATION }
        if (basicItems.isNotEmpty()) {
            when (val prepared = basicInformationPort.prepare(proposal, basicItems, decisionTime)) {
                is CompanyProfileBasicInformationProposalAcceptPreparation.Ready -> batch.basicInformation = prepared
                CompanyProfileBasicInformationProposalAcceptPreparation.TargetConflict ->
                    batch.conflict = CompanyProfileProposalConflictReason.TARGET_STALE
            }
        }
        items.filterNot { item -> item.fieldType == CompanyProfileProposalFieldType.BASIC_INFORMATION }.forEach { item ->
            when (item.fieldType) {
                CompanyProfileProposalFieldType.CAPABILITY_AMOUNT ->
                    when (val prepared = capabilityPort.prepare(proposal, item)) {
                        is CompanyCapabilityProposalAcceptPreparation.Ready -> batch.capabilities += prepared
                        CompanyCapabilityProposalAcceptPreparation.TargetConflict ->
                            batch.conflict =
                                CompanyProfileProposalConflictReason.TARGET_STALE
                    }
                CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION ->
                    when (val prepared = certificationPort.prepare(proposal, item)) {
                        is CompanyCertificationProposalAcceptPreparation.Ready -> batch.certifications += prepared
                        CompanyCertificationProposalAcceptPreparation.TargetConflict ->
                            batch.conflict =
                                CompanyProfileProposalConflictReason.TARGET_STALE
                    }
                CompanyProfileProposalFieldType.INDUSTRY -> prepareIndustry(batch, proposal, item, required(representativeCurrent))
                CompanyProfileProposalFieldType.BASIC_INFORMATION -> persistenceError()
            }
        }
        return batch
    }

    private fun prepareIndustry(
        batch: PreparedCompanyProfileProposalBatch,
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
        representativeCurrent: kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent,
    ) {
        when (item.industryItemType) {
            CompanyProfileIndustryProposalItemType.MEMBERSHIP ->
                when (val prepared = membershipPort.prepare(proposal, item)) {
                    is CompanyIndustryMembershipAcceptPreparation.Ready -> batch.memberships += prepared
                    CompanyIndustryMembershipAcceptPreparation.TargetConflict ->
                        batch.conflict =
                            CompanyProfileProposalConflictReason.TARGET_STALE
                }
            CompanyProfileIndustryProposalItemType.REPRESENTATIVE_STATE ->
                when (val prepared = representativePort.prepare(proposal, item, representativeCurrent)) {
                    is CompanyIndustryRepresentativeAcceptPreparation.Ready -> batch.representatives += prepared
                    CompanyIndustryRepresentativeAcceptPreparation.TargetConflict ->
                        batch.conflict =
                            CompanyProfileProposalConflictReason.TARGET_STALE
                }
            null -> persistenceError()
        }
    }

    private fun batchDecisionTime(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
    ): OffsetDateTime =
        maxOf(
            OffsetDateTime.now(clock),
            statePort.currentDatabaseTime(),
            proposal.lifecycleFloor,
            items.maxOf(LockedCompanyProfileProposalItem::lifecycleFloor),
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun notFound(): Nothing = throw MateException(CompanyProfileProposalErrorCode.NOT_FOUND)

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal 결정 상태가 올바르지 않습니다.")

    private companion object {
        const val MAX_BATCH_ITEMS = 100
    }
}

private data class PreparedCompanyProfileProposalBatch(
    val capabilities: MutableList<CompanyCapabilityProposalAcceptPreparation.Ready> = mutableListOf(),
    val certifications: MutableList<CompanyCertificationProposalAcceptPreparation.Ready> = mutableListOf(),
    val memberships: MutableList<CompanyIndustryMembershipAcceptPreparation.Ready> = mutableListOf(),
    val representatives: MutableList<CompanyIndustryRepresentativeAcceptPreparation.Ready> = mutableListOf(),
    var basicInformation: CompanyProfileBasicInformationProposalAcceptPreparation.Ready? = null,
    var conflict: CompanyProfileProposalConflictReason? = null,
) {
    fun industryChanges(): List<CompanyProfileIndustryAcceptedChange> =
        memberships.map { CompanyProfileIndustryAcceptedChange.Membership(it.itemId, it.action, it.industryId) } +
            representatives.map {
                CompanyProfileIndustryAcceptedChange.Representative(it.itemId, it.afterStatus, it.afterIndustryId)
            }
}

sealed interface CompanyProfileProposalDecisionTransactionOutcome {
    data object Completed : CompanyProfileProposalDecisionTransactionOutcome

    data class Conflict(
        val reason: CompanyProfileProposalConflictReason,
    ) : CompanyProfileProposalDecisionTransactionOutcome
}
