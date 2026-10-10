package kr.co.mate.mate_api.domain.industry

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IndustryMasterSyncCompletenessPolicyTest {
    @Test
    fun exactPagesAndUniqueCodes_areReady() {
        assertThat(
            IndustryMasterSyncCompletenessPolicy.evaluate(3, 2, listOf(page(1, listOf("A", "B")), page(2, listOf("C")))).status,
        ).isEqualTo("READY")
    }

    @Test
    fun missingOrPendingPage_isIncomplete() {
        assertThat(IndustryMasterSyncCompletenessPolicy.evaluate(3, 2, listOf(page(1, listOf("A", "B")))).status).isEqualTo("INCOMPLETE")
        val pending = listOf(page(1, listOf("A", "B")), page(2, listOf("C")).copy(pending = true))
        assertThat(IndustryMasterSyncCompletenessPolicy.evaluate(3, 2, pending).unresolvedItemCount).isNull()
    }

    @Test
    fun zeroTotal_isBlockedEvenWithExplicitEmptyPage() {
        val empty = IndustrySyncPageEvidence(1, 2, 0, 0, emptyList())
        assertThat(IndustryMasterSyncCompletenessPolicy.evaluate(0, 2, listOf(empty)).status).isEqualTo("BLOCKED")
        assertThat(
            IndustryMasterSyncCompletenessPolicy
                .evaluate(
                    0,
                    2,
                    listOf(empty.copy(itemCount = 1, codes = listOf("A"), codeItemIndexes = listOf(0))),
                ).unresolvedItemCount,
        ).isEqualTo(1)
    }

    @Test fun overlappingStructuralAndBasicFailuresCountOneActualPosition() {
        val malformed = IndustrySyncPageEvidence(1, 2, 2, 1, emptyList(), basicFailureIndexes = setOf(0))
        assertThat(IndustryMasterSyncCompletenessPolicy.evaluate(2, 2, listOf(malformed)).unresolvedItemCount).isEqualTo(1)
    }

    @Test
    fun duplicateCodesAndShortMiddlePage_areBlocked() {
        assertThat(
            IndustryMasterSyncCompletenessPolicy
                .evaluate(
                    3,
                    2,
                    listOf(page(1, listOf("A", "B")), page(2, listOf("A"))),
                ).unresolvedItemCount,
        ).isEqualTo(2)
        assertThat(
            IndustryMasterSyncCompletenessPolicy.evaluate(3, 2, listOf(page(1, listOf("A")), page(2, listOf("C", "D")))).status,
        ).isEqualTo("BLOCKED")
    }

    private fun page(
        number: Int,
        codes: List<String>,
    ) = IndustrySyncPageEvidence(number, 2, 3, codes.size, codes)
}
