package kr.co.mate.mate_api.domain.companyprofile.industry

import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class CompanyIndustryReconciliationPolicyTest {
    @Test
    fun `unresolved row 하나라도 있으면 remove를 모두 막고 resolved add와 provenance는 유지한다`() {
        val existing = membership(10, 100, true)
        val potentiallyUnmappedExisting = membership(11, 200, false)
        val observations =
            listOf(
                observation(1, "1000", 100, false),
                observation(2, "3000", 300, false),
                observation(3, "9999", null, false, CompanyIndustryResolutionStatus.UNMAPPED),
            )

        val plan =
            CompanyIndustryReconciliationPolicy.plan(
                listOf(existing, potentiallyUnmappedExisting),
                representative(CompanyIndustryRepresentativeStatus.UNDETERMINED),
                observations,
            )

        assertThat(plan.completeMapping).isFalse()
        val add = plan.membershipChanges.single()
        assertThat(add.action).isEqualTo(CompanyProfileChangeAction.ADD)
        assertThat(add.industryId).isEqualTo(300)
        assertThat(plan.membershipChanges).noneMatch { it.action == CompanyProfileChangeAction.REMOVE }
        assertThat(plan.membershipProvenances.map { it.membership.id }).containsExactly(10)
    }

    @Test
    fun `완전한 Found set만 사라진 membership remove를 만든다`() {
        val plan =
            CompanyIndustryReconciliationPolicy.plan(
                listOf(membership(10, 100, true), membership(11, 200, false)),
                representative(CompanyIndustryRepresentativeStatus.SELECTED, 10, 100),
                listOf(observation(1, "1000", 100, true)),
            )

        assertThat(plan.completeMapping).isTrue()
        val remove = plan.membershipChanges.single()
        assertThat(remove.action).isEqualTo(CompanyProfileChangeAction.REMOVE)
        assertThat(remove.industryId).isEqualTo(200)
        assertThat(plan.representativeChange).isNull()
    }

    @Test
    fun `같은 code의 null non-null name은 한 대표로 계산하고 복수 code의 같은 target 대표는 undetermined다`() {
        val selected =
            CompanyIndustryRepresentativePolicy.derive(
                listOf(
                    observation(1, "1000", 100, true, rawName = null),
                    observation(2, "1000", 100, true, rawName = "현재업종"),
                ),
            )
        val ambiguous =
            CompanyIndustryRepresentativePolicy.derive(
                listOf(observation(1, "1000", 100, true), observation(2, "2000", 100, true)),
            )

        assertThat(selected.status).isEqualTo(CompanyIndustryRepresentativeStatus.SELECTED)
        assertThat(selected.selectedIndustryId).isEqualTo(100)
        assertThat(ambiguous.status).isEqualTo(CompanyIndustryRepresentativeStatus.UNDETERMINED)
    }

    @Test
    fun `membership과 representative target key는 서로 충돌하지 않는다`() {
        assertThat(CompanyProfileProposalPolicy.industryMembershipTargetKey(100))
            .isNotEqualTo(CompanyProfileProposalPolicy.industryRepresentativeTargetKey())
    }

    private fun membership(
        id: Long,
        industryId: Long,
        primary: Boolean,
    ) = CompanyIndustryMembershipCurrent(id, industryId, primary, CompanyIndustryValueSource.USER_CONFIRMED, 1)

    private fun representative(
        status: CompanyIndustryRepresentativeStatus,
        membershipId: Long? = null,
        industryId: Long? = null,
    ) = CompanyIndustryRepresentativeCurrent(status, membershipId, industryId, 1)

    private fun observation(
        id: Long,
        code: String,
        industryId: Long?,
        representative: Boolean,
        status: CompanyIndustryResolutionStatus = CompanyIndustryResolutionStatus.RESOLVED,
        rawName: String? = "업종$id",
    ) = CompanyIndustryObservation(
        id = id,
        runId = RUN_ID,
        stepId = STEP_ID,
        candidate =
            CompanyIndustryObservationCandidate(
                registrationOrder = id.toInt(),
                rawCode = code,
                rawName = rawName,
                representative = representative,
                normalizedSourceName = rawName,
                resolutionStatus = status,
                resolutionKind =
                    IndustryReferenceMatchMethod.CURRENT_CODE.takeIf {
                        status == CompanyIndustryResolutionStatus.RESOLVED
                    },
                matchedIndustryId = industryId,
                mappingId = null,
            ),
        observedAt = OffsetDateTime.parse("2026-08-15T00:00:00Z"),
    )

    private companion object {
        val RUN_ID: UUID = UUID.randomUUID()
        val STEP_ID: UUID = UUID.randomUUID()
    }
}
