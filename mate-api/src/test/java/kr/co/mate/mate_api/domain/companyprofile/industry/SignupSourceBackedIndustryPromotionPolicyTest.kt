package kr.co.mate.mate_api.domain.companyprofile.industry

import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class SignupSourceBackedIndustryPromotionPolicyTest {
    @Test
    fun `명확한 대표 관측이 활성 업종이면 그 업종만 주력으로 계획한다`() {
        val plan =
            SignupSourceBackedIndustryPromotionPolicy.plan(
                listOf(observation(1L, 2, 22L, representative = false), observation(2L, 1, 11L, representative = true)),
                setOf(11L, 22L),
            )

        assertThat(plan.memberships.map { it.industryId to it.primary })
            .containsExactly(11L to true, 22L to false)
        assertThat(plan.representative.status).isEqualTo(CompanyIndustryRepresentativeStatus.SELECTED)
        assertThat(plan.representative.selectedIndustryId).isEqualTo(11L)
    }

    @Test
    fun `대표 표시가 없으면 활성 업종은 옮기되 임의 주력은 만들지 않는다`() {
        val plan =
            SignupSourceBackedIndustryPromotionPolicy.plan(
                listOf(observation(1L, 1, 11L, representative = false)),
                setOf(11L),
            )

        assertThat(plan.memberships).allMatch { !it.primary }
        assertThat(plan.representative.status).isEqualTo(CompanyIndustryRepresentativeStatus.NONE)
    }

    @Test
    fun `대표 관측이 여러 건이거나 비활성 대상이면 임의 주력을 만들지 않는다`() {
        val ambiguous =
            SignupSourceBackedIndustryPromotionPolicy.plan(
                listOf(observation(1L, 1, 11L, true), observation(2L, 2, 22L, true)),
                setOf(11L, 22L),
            )
        val inactive =
            SignupSourceBackedIndustryPromotionPolicy.plan(
                listOf(observation(3L, 1, 33L, true)),
                emptySet(),
            )

        assertThat(ambiguous.memberships).allMatch { !it.primary }
        assertThat(ambiguous.representative.status).isEqualTo(CompanyIndustryRepresentativeStatus.UNDETERMINED)
        assertThat(inactive.memberships).isEmpty()
        assertThat(inactive.representative.status).isEqualTo(CompanyIndustryRepresentativeStatus.UNDETERMINED)
    }

    private fun observation(
        id: Long,
        order: Int,
        industryId: Long,
        representative: Boolean,
    ): CompanyIndustryObservation =
        CompanyIndustryObservation(
            id = id,
            runId = RUN_ID,
            stepId = STEP_ID,
            candidate =
                CompanyIndustryObservationCandidate(
                    registrationOrder = order,
                    rawCode = order.toString().padStart(4, '0'),
                    rawName = "테스트 업종 $order",
                    representative = representative,
                    normalizedSourceName = "테스트업종$order",
                    resolutionStatus = CompanyIndustryResolutionStatus.RESOLVED,
                    resolutionKind = IndustryReferenceMatchMethod.CURRENT_CODE,
                    matchedIndustryId = industryId,
                    mappingId = null,
                ),
            observedAt = OffsetDateTime.parse("2026-08-26T00:00:00Z"),
        )

    private companion object {
        val RUN_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000147")
        val STEP_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000147")
    }
}
