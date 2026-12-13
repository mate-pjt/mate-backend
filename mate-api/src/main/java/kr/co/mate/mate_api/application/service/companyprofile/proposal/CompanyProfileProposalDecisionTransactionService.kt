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
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalStoredDecision
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyCapabilityProposalField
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
    private val clock: Clock,
) {
    /**
     * 회사와 제안 항목을 잠그고 전체 요청의 원본과 현재 버전을 검증한 뒤 한 번에 반영한다.
     *
     * @param accountId 변경 제안을 검토할 계정
     * @param companyId 검토 권한과 제안 소유권을 확인할 회사
     * @param proposalId 결정할 항목이 속한 제안
     * @param requests 서로 다른 항목 1~100개의 결정과 조회한 버전
     * @return 모든 선택이 반영된 결과 또는 어떠한 변경도 적용하지 않은 충돌 사유
     * @throws MateException 권한, 대상, 입력이나 원본 근거가 유효하지 않은 경우
     */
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
        val selections =
            buildMap {
                for (request in orderedRequests) {
                    val field = request.acceptedCapabilityField ?: continue
                    if (request.decision != CompanyProfileProposalDecision.ACCEPT ||
                        !canSelectCapabilityFields(required(itemById[request.itemId]))
                    ) {
                        invalidDecision()
                    }
                    put(request.itemId, field)
                }
            }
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

        val prepared = prepareAll(proposal, accepts.map { required(itemById[it.itemId]) }, currentIndustryState?.second)
        prepared.conflict?.let { return CompanyProfileProposalDecisionTransactionOutcome.Conflict(it) }
        if (currentIndustryState != null &&
            !CompanyProfileProposalDecisionPolicy.validateIndustryFinalState(currentIndustryState.first, prepared.industryChanges())
        ) {
            return CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                CompanyProfileProposalConflictReason.INDUSTRY_FINAL_STATE_CONFLICT,
            )
        }

        // 근거 검증은 보고서의 두 값 모두에 필요하므로 준비가 끝난 뒤에만 이번 수락 범위를 제한한다.
        val partial =
            selections.mapValues { (id, field) ->
                val original = required(prepared.capabilities[id])
                when (field) {
                    CompanyCapabilityProposalField.AMOUNT_KRW ->
                        original.copy(afterRepresentativeLicense = original.beforeRepresentativeLicense)
                    CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE ->
                        original.copy(afterAmountKrw = original.beforeAmountKrw, amountDeferred = true)
                }
            }
        val decisionTime = batchDecisionTime(proposal, items)
        prepared.memberships.forEach { membershipPort.apply(it, accountId, decisionTime) }
        prepared.capabilities.forEach { (id, value) -> capabilityPort.apply(partial[id] ?: value, accountId, decisionTime) }
        prepared.certifications.forEach { certificationPort.apply(it, accountId, decisionTime) }
        prepared.representatives.forEach { representativePort.apply(it, accountId, decisionTime) }
        statePort.applyDecisions(
            orderedRequests.map { CompanyProfileProposalStoredDecision(it.itemId, it.expectedVersion, it.decision, partial[it.itemId]) },
            accountId,
            decisionTime,
        )
        val counts = aggregatePort.findItemStatusCounts(setOf(proposalId))[proposalId] ?: persistenceError()
        statePort.updateAggregate(proposalId, CompanyProfileProposalPolicy.aggregateStatus(counts), decisionTime)
        return CompanyProfileProposalDecisionTransactionOutcome.Completed
    }

    /** 조회 후 다른 요청으로 상태가 바뀔 수 있어 잠근 항목으로 선택 가능 여부를 다시 판단한다. */
    private fun canSelectCapabilityFields(item: LockedCompanyProfileProposalItem): Boolean =
        CompanyProfileProposalDecisionPolicy.canSelectCapabilityFields(
            item.fieldType,
            item.action,
            item.status,
            item.beforeAmountKrw,
            item.afterAmountKrw,
            item.beforeRepresentativeLicense,
            item.afterRepresentativeLicense,
        )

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
                CompanyProfileProposalItemStatus.INVALIDATED -> return CompanyProfileProposalConflictReason.ITEM_INVALIDATED
                CompanyProfileProposalItemStatus.PENDING -> Unit
            }
            if (item.version != request.expectedVersion) return CompanyProfileProposalConflictReason.ITEM_VERSION_CONFLICT
        }
        return null
    }

    private fun prepareAll(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
        representativeCurrent: CompanyIndustryRepresentativeCurrent?,
    ): PreparedCompanyProfileProposalBatch {
        val batch = PreparedCompanyProfileProposalBatch()
        items.forEach { item ->
            when (item.fieldType) {
                CompanyProfileProposalFieldType.CAPABILITY_AMOUNT ->
                    when (val prepared = capabilityPort.prepare(proposal, item)) {
                        is CompanyCapabilityProposalAcceptPreparation.Ready -> batch.capabilities[item.id] = prepared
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
            }
        }
        return batch
    }

    private fun prepareIndustry(
        batch: PreparedCompanyProfileProposalBatch,
        proposal: LockedCompanyProfileProposal,
        item: LockedCompanyProfileProposalItem,
        representativeCurrent: CompanyIndustryRepresentativeCurrent,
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
    val capabilities: MutableMap<UUID, CompanyCapabilityProposalAcceptPreparation.Ready> = linkedMapOf(),
    val certifications: MutableList<CompanyCertificationProposalAcceptPreparation.Ready> = mutableListOf(),
    val memberships: MutableList<CompanyIndustryMembershipAcceptPreparation.Ready> = mutableListOf(),
    val representatives: MutableList<CompanyIndustryRepresentativeAcceptPreparation.Ready> = mutableListOf(),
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
