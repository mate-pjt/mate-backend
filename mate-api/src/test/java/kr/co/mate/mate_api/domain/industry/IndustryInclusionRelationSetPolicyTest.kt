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

    @Test
    fun crossPageConflict_defersEveryPositionButPublishesIndependentPairWithoutAbsenceDeletion() {
        val first = observation("B")
        val second = observation("B").copy(sourcePayloadId = 2, pageNo = 2, includedName = "different")
        val repeated = first.copy(groupIndex = 2, sequenceNo = 9)
        val normal = observation("C").copy(groupIndex = 3)
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(first, second, repeated, normal),
                listOf(IndustryActiveRelation(99, "A", "MISSING", "old")),
                emptySet(),
                emptySet(),
            )
        assertThat(result.blocked).isFalse()
        assertThat(result.acceptedPairCount).isEqualTo(1)
        assertThat(result.added).containsExactly(normal)
        assertThat(result.deactivated).isEmpty()
        assertThat(result.deferredItems).containsExactlyInAnyOrder(IndustryRelationItemPosition(1, 0), IndustryRelationItemPosition(2, 0))
        assertThat(result.deferrals.map { it.observation }).containsExactly(first, repeated, second)
        assertThat(result.deferrals.map { it.reason }).containsOnly(IndustryRelationDeferralReason.RELATION_PAIR_NAME_CONFLICT)
    }

    @Test
    fun parserDeferredPair_cannotBeAcceptedElsewhereAndUnchangedAcceptedPairStillAllowsPartial() {
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(observation("B"), observation("C")),
                listOf(IndustryActiveRelation(1, "A", "C", "C"), IndustryActiveRelation(2, "A", "MISSING", "old")),
                emptySet(),
                emptySet(),
                setOf("A" to "B"),
                setOf(IndustryRelationItemPosition(9, 0)),
            )
        assertThat(result.blocked).isFalse()
        assertThat(result.acceptedPairCount).isEqualTo(1)
        assertThat(result.added).isEmpty()
        assertThat(result.updated).isEmpty()
        assertThat(result.deactivated).isEmpty()
        assertThat(result.deferrals.single().reason).isEqualTo(IndustryRelationDeferralReason.RELATION_PAIR_DEFERRED)
        assertThat(result.deferredItems).hasSize(2)
    }

    @Test
    fun emptyFullCanCleanAbsenceButUnknownPairFailureBlocksWithoutInventingAcceptedCount() {
        val active = listOf(IndustryActiveRelation(1, "A", "B", "B"))
        val full = IndustryInclusionRelationSetPolicy.compare(emptyList(), active, emptySet(), emptySet())
        assertThat(full.blocked).isFalse()
        assertThat(full.acceptedPairCount).isZero()
        assertThat(full.deactivated).isEqualTo(active)
        val blocked =
            IndustryInclusionRelationSetPolicy.compare(
                emptyList(),
                active,
                emptySet(),
                emptySet(),
                deferredItems = setOf(IndustryRelationItemPosition(1, 0)),
            )
        assertThat(blocked.blocked).isTrue()
        assertThat(blocked.acceptedPairCount).isZero()
        assertThat(blocked.deactivated).isEmpty()
        val invalid = IndustryInclusionRelationSetPolicy.compare(listOf(observation("B")), active + active, emptySet(), emptySet())
        assertThat(invalid.blocked).isTrue()
        assertThat(invalid.acceptedPairCount).isNull()
    }

    @Test
    fun unavailableAndUnverifiedPairs_preserveIndependentChanges() {
        val good = observation("C").copy(sourceCode = "D", sourceName = "D")
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(observation("B"), good, observation("E").copy(sourceCode = "F", sourceName = "F")),
                emptyList(),
                setOf("A"),
                setOf("F" to "E"),
            )
        assertThat(result.blocked).isFalse()
        assertThat(result.added).containsExactly(good)
        assertThat(result.acceptedPairCount).isEqualTo(1)
        assertThat(result.deferrals.map { it.reason }).containsExactly(
            IndustryRelationDeferralReason.SOURCE_INDUSTRY_UNAVAILABLE,
            IndustryRelationDeferralReason.UNVERIFIED_RELATION_DELETION,
        )
    }

    @Test
    fun compare_deferredForwardPair_preservesReverseDirectionAndCountsUniquePairs() {
        val reverse = IndustryRelationObservation("B", "B", "A", "A", 2, 2, 0, 1, 9)
        val result =
            IndustryInclusionRelationSetPolicy.compare(
                listOf(observation("B"), reverse.copy(groupIndex = 2, sequenceNo = 1), reverse),
                listOf(IndustryActiveRelation(7, "A", "B", "old forward")),
                emptySet(),
                emptySet(),
                deferredPairs = setOf("A" to "B"),
                deferredItems = setOf(IndustryRelationItemPosition(1, 0)),
            )

        assertThat(result.blocked).isFalse()
        assertThat(result.acceptedPairCount).isEqualTo(1)
        assertThat(result.added).containsExactly(reverse)
        assertThat(result.updated).isEmpty()
        assertThat(result.deactivated).isEmpty()
        assertThat(result.deferredItems).containsExactly(IndustryRelationItemPosition(1, 0))
        assertThat(result.deferrals.map { it.observation.pair }).containsExactly("A" to "B")
        assertThat(result.deferrals.single().reason).isEqualTo(IndustryRelationDeferralReason.RELATION_PAIR_DEFERRED)
    }

    private fun observation(included: String) = IndustryRelationObservation("A", "A", included, included, 1, 1, 0, 1, 1)
}
