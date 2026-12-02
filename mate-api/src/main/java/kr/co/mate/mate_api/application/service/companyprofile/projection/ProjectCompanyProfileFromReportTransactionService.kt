package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCapabilityEffectivePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCertificationEffectivePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionLockResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyProfileProposalCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveCompanyProfileReportProjectionStateCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 lock 안에서 supersession·initial/history/provenance·cursor를 원자 반영하는 transaction owner다. */
@Service
class ProjectCompanyProfileFromReportTransactionService(
    private val statePort: CompanyProfileReportProjectionStatePort,
    private val capabilityPort: CompanyProfileCapabilityEffectivePersistencePort,
    private val certificationPort: CompanyProfileCertificationEffectivePersistencePort,
    private val reportProposalPort: CompanyProfileReportProposalPersistencePort,
    private val proposalAggregatePort: CompanyProfileProposalAggregatePersistencePort,
    private val planner: CompanyProfileReconciliationPlanner,
    private val proposalPlanFactory: CompanyProfileProposalPlanFactory,
    private val clock: Clock,
) {
    /** immutable source 후보를 current와 비교해 짧은 회사 transaction으로 반영한다. */
    @Transactional
    fun project(
        companyId: Long,
        source: ProcurementCompanyReportProjectionSourceResult.Authoritative,
    ): ProjectCompanyProfileFromReportResult {
        val lock = statePort.lockCompanyAndFindState(companyId)
        if (lock is CompanyProfileReportProjectionLockResult.CompanyNotFound) {
            return result(CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND)
        }
        val state = (lock as CompanyProfileReportProjectionLockResult.Locked).state
        projectionOutcome(state, source)?.let { return result(it) }

        val pendingItems = reportProposalPort.findPendingForUpdate(companyId)
        val plan =
            planner.plan(
                currentCapabilities = capabilityPort.findAll(companyId),
                capabilityCandidates = source.capabilities,
                currentCertifications = certificationPort.findAll(companyId),
                certificationCandidates = source.certifications,
            )
        val now = OffsetDateTime.now(clock)

        reportProposalPort.supersedeBySnapshot(pendingItems, source.snapshotId, now)
        proposalAggregatePort
            .findItemStatusCounts(pendingItems.map { it.proposalId }.toSet())
            .forEach { (proposalId, statusCounts) ->
                proposalAggregatePort.updateStatus(proposalId, CompanyProfileProposalPolicy.aggregateStatus(statusCounts), now)
            }

        val proposalItems = proposalPlanFactory.create(plan)
        val proposalItemCount = proposalItems.size
        if (proposalItemCount > 0) {
            reportProposalPort.insert(
                InsertCompanyProfileProposalCommand(
                    id = UUID.randomUUID(),
                    companyId = companyId,
                    sourceSnapshotId = source.snapshotId,
                    baselineSnapshotId = state?.snapshotId,
                    items = proposalItems,
                    now = now,
                ),
            )
        }

        plan.capabilities.initialValues.forEach { capabilityPort.insertInitial(companyId, it, now) }
        plan.certifications.initialValues.forEach { certificationPort.insertInitial(companyId, it, now) }
        plan.capabilities.provenanceMatches.forEach { capabilityPort.addProvenance(it.current, it.candidate, now) }
        plan.certifications.provenanceMatches.forEach { certificationPort.addProvenance(it.current, it.candidate, now) }
        statePort.save(
            SaveCompanyProfileReportProjectionStateCommand(
                companyId = companyId,
                snapshotId = source.snapshotId,
                snapshotDate = source.snapshotDate,
                processedAt = source.processedAt,
                expectedVersion = state?.version,
                now = now,
            ),
        )

        return ProjectCompanyProfileFromReportResult(
            outcome = CompanyProfileReportProjectionOutcome.PROJECTED,
            initialValueCount = plan.capabilities.initialValues.size + plan.certifications.initialValues.size,
            provenanceCount = plan.capabilities.provenanceMatches.size + plan.certifications.provenanceMatches.size,
            proposalItemCount = proposalItemCount,
        )
    }

    private fun projectionOutcome(
        state: CompanyProfileReportProjectionState?,
        source: ProcurementCompanyReportProjectionSourceResult.Authoritative,
    ): CompanyProfileReportProjectionOutcome? {
        if (state == null) {
            return null
        }
        if (state.snapshotId == source.snapshotId) {
            return CompanyProfileReportProjectionOutcome.REPLAYED
        }
        val sourceOrder = Triple(source.snapshotDate, source.processedAt, source.snapshotId.toString())
        val stateOrder = Triple(state.snapshotDate, state.processedAt, state.snapshotId.toString())
        return if (compareSourceOrder(sourceOrder, stateOrder) <= 0) CompanyProfileReportProjectionOutcome.STALE else null
    }

    private fun compareSourceOrder(
        left: Triple<LocalDate, OffsetDateTime, String>,
        right: Triple<LocalDate, OffsetDateTime, String>,
    ): Int = compareValuesBy(left, right, { it.first }, { it.second }, { it.third })

    private fun result(outcome: CompanyProfileReportProjectionOutcome) = ProjectCompanyProfileFromReportResult(outcome, 0, 0, 0)
}
