package kr.co.mate.mate_api.domain.industry

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IndustryInclusionRelationSetPolicyTest {
    @Test
    fun fullSet_preservesUnchangedAndSeparatesChangedFromMissing() {
        val active =
            listOf(
                IndustryActiveRelation(1, "A", "B", "B"),
                IndustryActiveRelation(2, "A", "C", "C"),
                IndustryActiveRelation(3, "A", "E", "old"),
            )
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(observation("B"), observation("D"), observation("E")),
                active,
                emptySet(),
                emptySet(),
            )
        assertThat(result.blocked).isFalse()
        assertThat(result.added.map { it.includedCode }).containsExactly("D")
        assertThat(result.updated.map { it.includedCode }).containsExactly("E")
        assertThat(result.deactivated.map { it.id }).containsExactly(2)
    }

    @Test
    fun conflictingPairAndUnavailableSource_blockEveryChange() {
        assertThat(
            IndustryInclusionRelationSetPolicy
                .compare(
                    listOf(observation("B"), observation("B").copy(includedName = "other")),
                    emptyList(),
                    emptySet(),
                    emptySet(),
                ).blocked,
        ).isTrue()
        assertThat(
            IndustryInclusionRelationSetPolicy.compare(listOf(observation("B")), emptyList(), setOf("A"), emptySet()).added,
        ).isEmpty()
    }

    @Test
    fun deletedOnlyUnknownHistory_cannotResurrect() {
        val result = IndustryInclusionRelationSetPolicy.compare(listOf(observation("B")), emptyList(), emptySet(), setOf("A" to "B"))
        assertThat(result.blocked).isTrue()
        assertThat(result.added).isEmpty()
    }

    @Test
    fun repeatedPair_selectsEarliestActualPagePosition() {
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(observation("B").copy(pageNo = 2, sourcePayloadId = 2), observation("B")),
                emptyList(),
                emptySet(),
                emptySet(),
            )
        assertThat(result.added.single().sourcePayloadId).isEqualTo(1)
    }

    private fun observation(included: String) = IndustryRelationObservation("A", "A", included, included, 1, 1, 0, 1, 1)
}
