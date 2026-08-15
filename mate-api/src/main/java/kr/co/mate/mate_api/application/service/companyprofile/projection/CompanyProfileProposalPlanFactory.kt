package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCapabilityProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCertificationProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalItemCreateCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import org.springframework.stereotype.Component
import java.util.UUID

/** domain diff를 target key·expected version이 고정된 typed persistence command로 변환한다. */
@Component
class CompanyProfileProposalPlanFactory {
    /** capability와 certification change를 동일 snapshot의 latest pending item commands로 만든다. */
    fun create(plan: CompanyProfileReconciliationPlan): List<CompanyProfileProposalItemCreateCommand> =
        plan.capabilities.changes.map { change ->
            val key = change.current?.key ?: requireNotNull(change.candidate).key
            CompanyProfileCapabilityProposalItemCreateCommand(
                id = UUID.randomUUID(),
                action = change.action,
                targetKey = CompanyProfileProposalPolicy.capabilityTargetKey(key),
                expectedTargetVersion = change.expectedTargetVersion,
                current = change.current,
                candidate = change.candidate,
            )
        } +
            plan.certifications.changes.map { change ->
                val type = change.current?.type ?: requireNotNull(change.candidate).type
                CompanyProfileCertificationProposalItemCreateCommand(
                    id = UUID.randomUUID(),
                    action = change.action,
                    targetKey = CompanyProfileProposalPolicy.certificationTargetKey(type.name),
                    expectedTargetVersion = change.expectedTargetVersion,
                    current = change.current,
                    candidate = change.candidate,
                )
            }
}
