package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityReconciliationPlan
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityReconciliationPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationReconciliationPlan
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationReconciliationPolicy
import org.springframework.stereotype.Component

/** capability와 certification 순수 정책을 호출해 하나의 회사 projection plan으로 묶는다. */
@Component
class CompanyProfileReconciliationPlanner {
    /** 두 field family의 initial·provenance·proposal 후보를 계산한다. */
    fun plan(
        currentCapabilities: List<CompanyProfileCapabilityCurrent>,
        capabilityCandidates: List<CompanyProfileCapabilityCandidate>,
        currentCertifications: List<CompanyProfileCertificationCurrent>,
        certificationCandidates: List<CompanyProfileCertificationCandidate>,
    ): CompanyProfileReconciliationPlan =
        CompanyProfileReconciliationPlan(
            capabilities =
                CompanyProfileCapabilityReconciliationPolicy.reconcile(
                    currentCapabilities,
                    capabilityCandidates,
                ),
            certifications =
                CompanyProfileCertificationReconciliationPolicy.reconcile(
                    currentCertifications,
                    certificationCandidates,
                ),
        )
}

/** 한 회사 transaction에 적용할 capability·certification reconciliation 결과다. */
data class CompanyProfileReconciliationPlan(
    val capabilities: CompanyProfileCapabilityReconciliationPlan,
    val certifications: CompanyProfileCertificationReconciliationPlan,
)
