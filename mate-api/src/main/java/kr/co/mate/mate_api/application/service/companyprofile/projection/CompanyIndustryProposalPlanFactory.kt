package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalItemCreateCommand
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryReconciliationPlan
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import org.springframework.stereotype.Component
import java.util.UUID

/** 업종 domain diff를 서로 충돌하지 않는 target key와 typed persistence command로 변환한다. */
@Component
class CompanyIndustryProposalPlanFactory {
    /** membership과 대표 상태가 충돌하지 않는 typed proposal item 목록을 만든다. */
    fun create(plan: CompanyIndustryReconciliationPlan): List<CompanyIndustryProposalItemCreateCommand> =
        plan.membershipChanges.map { change ->
            CompanyIndustryMembershipProposalItemCreateCommand(
                id = UUID.randomUUID(),
                targetKey = CompanyProfileProposalPolicy.industryMembershipTargetKey(change.industryId),
                expectedTargetVersion = change.expectedVersion,
                action = change.action,
                industryId = change.industryId,
                sourceObservationId = change.sourceObservation?.id,
            )
        } +
            listOfNotNull(
                plan.representativeChange?.let { change ->
                    CompanyIndustryRepresentativeProposalItemCreateCommand(
                        id = UUID.randomUUID(),
                        targetKey = CompanyProfileProposalPolicy.industryRepresentativeTargetKey(),
                        expectedTargetVersion = change.expectedVersion,
                        beforeStatus = change.before.status,
                        beforeIndustryId = change.before.selectedIndustryId,
                        afterStatus = change.after.status,
                        afterIndustryId = change.after.selectedIndustryId,
                        sourceObservationId = change.after.sourceObservation?.id,
                    )
                },
            )
}
