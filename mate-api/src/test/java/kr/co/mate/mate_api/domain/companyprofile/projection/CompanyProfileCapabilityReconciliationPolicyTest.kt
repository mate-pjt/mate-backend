package kr.co.mate.mate_api.domain.companyprofile.projection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

class CompanyProfileCapabilityReconciliationPolicyTest {
    @Test
    fun `빈 family는 null amount가 제거된 0과 양수 후보를 source key별 AUTO_INITIAL 대상으로 유지한다`() {
        val candidates = listOf(candidate("토공사업", "0", true), candidate("포장공사업", "100", false))

        val plan = CompanyProfileCapabilityReconciliationPolicy.reconcile(emptyList(), candidates)

        assertThat(plan.initialValues).containsExactlyElementsOf(candidates)
        assertThat(plan.changes).isEmpty()
    }

    @Test
    fun `같은 current industry의 legacy source는 합산하지 않고 별도 key로 ADD한다`() {
        val current = current("토공사업", "30", true)
        val candidate = candidate("포장공사업", "20", false)

        val plan = CompanyProfileCapabilityReconciliationPolicy.reconcile(listOf(current), listOf(candidate))

        assertThat(plan.changes.map { it.action })
            .containsExactly(CompanyProfileChangeAction.REMOVE, CompanyProfileChangeAction.ADD)
        assertThat(plan.changes.map { it.current?.amountKrw ?: it.candidate?.amountKrw })
            .containsExactly(BigDecimal("30"), BigDecimal("20"))
    }

    @Test
    fun `amount scale과 표시명 차이는 같고 representative 차이만 UPDATE이며 manual year는 비교하지 않는다`() {
        val same = current("토공사업", "100.0", true, subject = "기존 표시", year = 2025)
        val sameCandidate = candidate("토공사업", "100", true, subject = "새 표시")
        val samePlan = CompanyProfileCapabilityReconciliationPolicy.reconcile(listOf(same), listOf(sameCandidate))

        assertThat(samePlan.provenanceMatches).hasSize(1)
        assertThat(samePlan.changes).isEmpty()

        val changedPlan =
            CompanyProfileCapabilityReconciliationPolicy.reconcile(
                listOf(same.copy(valueSource = CompanyProfileValueSource.ADMIN_MANUAL)),
                listOf(sameCandidate.copy(representativeLicense = false)),
            )
        assertThat(changedPlan.changes.single().action).isEqualTo(CompanyProfileChangeAction.UPDATE)
        assertThat(
            changedPlan.changes
                .single()
                .current
                ?.assessmentYear,
        ).isEqualTo(2025)
    }

    @Test
    fun `inactive aggregate가 있으면 최초 반영하지 않고 prior version의 ADD proposal을 만든다`() {
        val inactive = current("토공사업", "100", true).copy(version = 2, isActive = false)

        val plan =
            CompanyProfileCapabilityReconciliationPolicy.reconcile(
                listOf(inactive),
                listOf(candidate("토공사업", "100", true)),
            )

        assertThat(plan.initialValues).isEmpty()
        assertThat(plan.changes.single().action).isEqualTo(CompanyProfileChangeAction.ADD)
        assertThat(plan.changes.single().expectedTargetVersion).isEqualTo(2)
    }

    @Test
    fun `capability candidate와 key toString은 source name과 amount를 노출하지 않는다`() {
        val candidate = candidate("민감원문업종", "987654321", true)

        assertThat(candidate.toString())
            .doesNotContain("민감원문업종", "987654321")
            .contains("[REDACTED]")
    }

    private fun candidate(
        sourceName: String,
        amount: String,
        representative: Boolean?,
        subject: String = sourceName,
    ) = CompanyProfileCapabilityCandidate(
        key = CompanyProfileCapabilityKey(4989, sourceName),
        assessmentSubjectName = subject,
        amountKrw = BigDecimal(amount),
        representativeLicense = representative,
        snapshotId = UUID.randomUUID(),
        observationId = nextObservationId++,
        snapshotDate = LocalDate.of(2026, 1, 1),
    )

    private fun current(
        sourceName: String,
        amount: String,
        representative: Boolean?,
        subject: String = sourceName,
        year: Int? = null,
    ) = CompanyProfileCapabilityCurrent(
        id = UUID.randomUUID(),
        key = CompanyProfileCapabilityKey(4989, sourceName),
        assessmentSubjectName = subject,
        amountKrw = BigDecimal(amount),
        assessmentYear = year,
        representativeLicense = representative,
        valueSource = CompanyProfileValueSource.AUTO_INITIAL,
        version = 1,
        openHistoryId = nextObservationId++,
    )

    private companion object {
        var nextObservationId = 1L
    }
}
