package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.out.companyprofile.AddCompanyIndustryRepresentativeProvenanceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionLockResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProjectionStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryObservationsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryProposalCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveCompanyIndustryProjectionStateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveSignupCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileWritePort
import kr.co.mate.mate_api.application.service.companyprofile.projection.CompanyIndustryProposalPlanFactory
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryReconciliationPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** common lease fence 안에서 observation과 ADMIN proposal transaction을 짧게 적용한다. */
@Service
class ApplyNaraRegisteredIndustriesStepService(
    private val observationPort: CompanyIndustryObservationWritePort,
    private val projectionStatePort: CompanyIndustryProjectionStatePort,
    private val membershipPort: CompanyIndustryMembershipPersistencePort,
    private val representativePort: CompanyIndustryRepresentativePersistencePort,
    private val industryProposalPort: CompanyIndustryProposalPersistencePort,
    private val proposalAggregatePort: CompanyProfileProposalAggregatePersistencePort,
    private val proposalPlanFactory: CompanyIndustryProposalPlanFactory,
    private val signupProfileWritePort: SignupCompanyBasicProfileWritePort,
    private val clock: Clock,
) {
    /** SIGNUP은 관측만 동결하고 ADMIN은 company lock 아래 proposal/provenance/cursor까지 적용한다. */
    fun apply(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: NaraRegisteredIndustriesPreparation,
    ): CompanyProfileEnrichmentStepExecution {
        require(claim.type == CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES) {
            "NARA industry preparation requires the matching step type"
        }
        return when (claim.triggerType) {
            CompanyProfileEnrichmentTriggerType.SIGNUP -> applySignup(claim, preparation)
            CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH -> applyAdmin(claim, preparation)
        }
    }

    private fun applySignup(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: NaraRegisteredIndustriesPreparation,
    ): CompanyProfileEnrichmentStepExecution {
        val now = OffsetDateTime.now(clock)
        val profile = requireNotNull(preparation.signupProfile) { "SIGNUP NARA result requires company basic information" }

        // 업종 보강 결과와 무관하게 이미 확인된 회사 기본정보를 가입 connection에 남긴다.
        signupProfileWritePort.save(
            SaveSignupCompanyBasicProfileCommand(
                connectionId = requireNotNull(claim.accountBusinessConnectionId),
                lookupStatus = profile.lookupStatus,
                companyName = profile.companyName,
                representativeName = profile.representativeName,
                baseAddress = profile.baseAddress,
                detailAddress = profile.detailAddress,
                telephoneNumber = profile.telephoneNumber,
                observedAt = profile.observedAt,
                savedAt = now,
            ),
        )
        // 업종 조회까지 성공했다면 회사 기본정보와 같은 작업 안에서 원본 업종 관측도 저장한다.
        if (preparation.observations.isNotEmpty()) insertObservations(claim, preparation, now)
        return preparation.execution
    }

    private fun applyAdmin(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: NaraRegisteredIndustriesPreparation,
    ): CompanyProfileEnrichmentStepExecution {
        val companyId = requireNotNull(claim.companyId)
        val lock = projectionStatePort.lockCompanyAndFindState(companyId)
        if (lock is CompanyIndustryProjectionLockResult.CompanyNotFound) {
            return CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA)
        }
        val state = (lock as CompanyIndustryProjectionLockResult.Locked).state
        if (state?.runId == claim.runId || state.isNewerThan(preparation.observedAt)) {
            return SUCCESS
        }

        val pending = industryProposalPort.findPendingForUpdate(companyId)
        val currentMemberships = membershipPort.findActiveForUpdate(companyId)
        val now = OffsetDateTime.now(clock)
        val currentRepresentative = representativePort.lockOrCreate(companyId, now)
        val observations = insertObservations(claim, preparation, now)
        val plan =
            CompanyIndustryReconciliationPolicy.plan(
                currentMemberships = currentMemberships,
                currentRepresentative = currentRepresentative,
                observations = observations,
            )

        industryProposalPort.supersedeByRun(pending, claim.runId, now)
        proposalAggregatePort
            .findItemStatusCounts(pending.map { it.proposalId }.toSet())
            .forEach { (proposalId, statusCounts) ->
                proposalAggregatePort.updateStatus(proposalId, CompanyProfileProposalPolicy.aggregateStatus(statusCounts), now)
            }

        membershipPort.addProvenances(companyId, plan.membershipProvenances, now)
        plan.representativeProvenance?.let { candidate ->
            representativePort.addProvenance(
                AddCompanyIndustryRepresentativeProvenanceCommand(
                    companyId = companyId,
                    runId = claim.runId,
                    stepId = claim.stepId,
                    candidate = candidate,
                    observedAt = preparation.observedAt,
                    now = now,
                ),
            )
        }

        val items = proposalPlanFactory.create(plan)
        if (items.isNotEmpty()) {
            industryProposalPort.insert(
                InsertCompanyIndustryProposalCommand(
                    id = UUID.randomUUID(),
                    companyId = companyId,
                    sourceRunId = claim.runId,
                    sourceStepId = claim.stepId,
                    baselineRunId = state?.runId,
                    items = items,
                    now = now,
                ),
            )
        }
        projectionStatePort.save(
            SaveCompanyIndustryProjectionStateCommand(
                companyId = companyId,
                runId = claim.runId,
                stepId = claim.stepId,
                observedAt = preparation.observedAt,
                expectedVersion = state?.version,
                now = now,
            ),
        )
        return SUCCESS
    }

    private fun insertObservations(
        claim: CompanyProfileEnrichmentStepClaim,
        preparation: NaraRegisteredIndustriesPreparation,
        now: OffsetDateTime,
    ) = observationPort.insertAll(
        InsertCompanyIndustryObservationsCommand(
            runId = claim.runId,
            stepId = claim.stepId,
            observedAt = preparation.observedAt,
            createdAt = now,
            observations = preparation.observations,
        ),
    )

    private fun CompanyIndustryProjectionState?.isNewerThan(observedAt: OffsetDateTime): Boolean {
        if (this == null) return false
        return this.observedAt > observedAt
    }

    private companion object {
        val SUCCESS = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS)
    }
}
