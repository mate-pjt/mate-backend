package kr.co.mate.mate_api.domain.companyprofile.projection

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class CompanyProfileRepresentativeAndProposalPolicyTest {
    @Test
    fun `representative TRUE가 정확히 하나일 때만 해당 entry를 선택한다`() {
        val selected = current(true)

        val display = CompanyProfileRepresentativeDisplayPolicy.derive(listOf(current(false), selected))

        assertThat(display.status).isEqualTo(CompanyProfileRepresentativeDisplayStatus.SELECTED)
        assertThat(display.selectedEntryId).isEqualTo(selected.id)
    }

    @Test
    fun `representative가 모두 false면 NONE이고 null 또는 복수 true면 UNDETERMINED다`() {
        assertThat(CompanyProfileRepresentativeDisplayPolicy.derive(emptyList()).status)
            .isEqualTo(CompanyProfileRepresentativeDisplayStatus.NONE)
        assertThat(CompanyProfileRepresentativeDisplayPolicy.derive(listOf(current(false))).status)
            .isEqualTo(CompanyProfileRepresentativeDisplayStatus.NONE)
        assertThat(CompanyProfileRepresentativeDisplayPolicy.derive(listOf(current(null))).status)
            .isEqualTo(CompanyProfileRepresentativeDisplayStatus.UNDETERMINED)
        assertThat(CompanyProfileRepresentativeDisplayPolicy.derive(listOf(current(true), current(true))).status)
            .isEqualTo(CompanyProfileRepresentativeDisplayStatus.UNDETERMINED)
        assertThat(CompanyProfileRepresentativeDisplayPolicy.derive(listOf(current(true).copy(isActive = false))).status)
            .isEqualTo(CompanyProfileRepresentativeDisplayStatus.NONE)
    }

    @Test
    fun `조회 최소 입력도 기존 aggregate와 동일한 representative 결과를 만든다`() {
        val selectedId = UUID.randomUUID()
        val values =
            listOf(
                CompanyProfileRepresentativeValue(UUID.randomUUID(), false, true),
                CompanyProfileRepresentativeValue(selectedId, true, true),
            )

        val display = CompanyProfileRepresentativeDisplayPolicy.deriveValues(values)

        assertThat(display.status).isEqualTo(CompanyProfileRepresentativeDisplayStatus.SELECTED)
        assertThat(display.selectedEntryId).isEqualTo(selectedId)
    }

    @Test
    fun `제안 묶음은 미결 우선과 완료 상태 조합 규칙을 따른다`() {
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.SUPERSEDED, CompanyProfileProposalItemStatus.SUPERSEDED),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.SUPERSEDED)
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.ACCEPTED, CompanyProfileProposalItemStatus.SUPERSEDED),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.DECIDED)
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.ACCEPTED, CompanyProfileProposalItemStatus.PENDING),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.PENDING)
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.INVALIDATED, CompanyProfileProposalItemStatus.INVALIDATED),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.INVALIDATED)
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.INVALIDATED, CompanyProfileProposalItemStatus.SUPERSEDED),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.DECIDED)
        assertThat(
            CompanyProfileProposalPolicy.aggregateStatus(
                listOf(CompanyProfileProposalItemStatus.ACCEPTED, CompanyProfileProposalItemStatus.INVALIDATED),
            ),
        ).isEqualTo(CompanyProfileProposalStatus.DECIDED)
    }

    private fun current(representative: Boolean?) =
        CompanyProfileCapabilityCurrent(
            id = UUID.randomUUID(),
            key = CompanyProfileCapabilityKey(4989, UUID.randomUUID().toString()),
            assessmentSubjectName = "테스트공사",
            amountKrw = BigDecimal.TEN,
            assessmentYear = null,
            representativeLicense = representative,
            valueSource = CompanyProfileValueSource.AUTO_INITIAL,
            version = 1,
            openHistoryId = 1,
        )
}
