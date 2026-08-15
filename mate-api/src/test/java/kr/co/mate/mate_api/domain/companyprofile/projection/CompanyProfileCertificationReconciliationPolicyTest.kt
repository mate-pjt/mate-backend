package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class CompanyProfileCertificationReconciliationPolicyTest {
    @Test
    fun `빈 certification family는 YES NO UNKNOWN을 typed initial로 보존한다`() {
        val candidates =
            listOf(
                candidate(ProcurementCompanyCertificationType.WOMEN_OWNED, CompanyProfileCertificationStatus.YES),
                candidate(ProcurementCompanyCertificationType.DISABLED_OWNED, CompanyProfileCertificationStatus.NO),
                candidate(ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE, CompanyProfileCertificationStatus.UNKNOWN),
            )

        val plan = CompanyProfileCertificationReconciliationPolicy.reconcile(emptyList(), candidates)

        assertThat(plan.initialValues).containsExactlyElementsOf(candidates)
    }

    @Test
    fun `같은 값은 provenance이고 manual 포함 변경과 사라짐은 UPDATE REMOVE proposal 후보다`() {
        val women = current(ProcurementCompanyCertificationType.WOMEN_OWNED, CompanyProfileCertificationStatus.YES)
        val disabled =
            current(
                ProcurementCompanyCertificationType.DISABLED_OWNED,
                CompanyProfileCertificationStatus.NO,
                CompanyProfileValueSource.ADMIN_MANUAL,
            )
        val plan =
            CompanyProfileCertificationReconciliationPolicy.reconcile(
                listOf(women, disabled),
                listOf(
                    candidate(ProcurementCompanyCertificationType.WOMEN_OWNED, CompanyProfileCertificationStatus.YES),
                    candidate(ProcurementCompanyCertificationType.DISABLED_OWNED, CompanyProfileCertificationStatus.UNKNOWN),
                ),
            )

        assertThat(plan.provenanceMatches).hasSize(1)
        assertThat(plan.changes.single().action).isEqualTo(CompanyProfileChangeAction.UPDATE)

        val removed = CompanyProfileCertificationReconciliationPolicy.reconcile(listOf(women), emptyList())
        assertThat(removed.changes.single().action).isEqualTo(CompanyProfileChangeAction.REMOVE)
    }

    @Test
    fun `inactive certification aggregate는 최초 반영하지 않고 prior version의 ADD proposal을 만든다`() {
        val inactive =
            current(ProcurementCompanyCertificationType.WOMEN_OWNED, CompanyProfileCertificationStatus.YES)
                .copy(version = 3, isActive = false)

        val plan =
            CompanyProfileCertificationReconciliationPolicy.reconcile(
                listOf(inactive),
                listOf(candidate(ProcurementCompanyCertificationType.WOMEN_OWNED, CompanyProfileCertificationStatus.YES)),
            )

        assertThat(plan.initialValues).isEmpty()
        assertThat(plan.changes.single().action).isEqualTo(CompanyProfileChangeAction.ADD)
        assertThat(plan.changes.single().expectedTargetVersion).isEqualTo(3)
    }

    private fun candidate(
        type: ProcurementCompanyCertificationType,
        status: CompanyProfileCertificationStatus,
    ) = CompanyProfileCertificationCandidate(
        type = type,
        status = status,
        snapshotId = UUID.randomUUID(),
        observationId = nextId++,
        snapshotDate = LocalDate.of(2026, 1, 1),
    )

    private fun current(
        type: ProcurementCompanyCertificationType,
        status: CompanyProfileCertificationStatus,
        source: CompanyProfileValueSource = CompanyProfileValueSource.AUTO_INITIAL,
    ) = CompanyProfileCertificationCurrent(UUID.randomUUID(), type, status, source, 1, nextId++)

    private companion object {
        var nextId = 1L
    }
}
