package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.groups.Tuple.tuple
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class NaraIndustryInclusionRelationParserTest {
    private val parser = NaraIndustryInclusionRelationParser()

    @Test
    @DisplayName("공개 실패 결과 factory는 정상 빈 관계와 실패 보류를 구분한다")
    fun publicFailureFactory_keepsFailedEmptyObservationDistinctFromSuccessfulEmpty() {
        // 현재 production 호출자가 없는 공개 factory 계약이며 실제 parser 오류 위치 검증을 대신하지 않는다.
        val reason = "관계 문법 검증 실패"
        val failed = NaraIndustryInclusionRelationParseResult.failure(reason)
        val successfulEmpty = parser.parse(null, SOURCE_CODE)

        assertThat(failed.relations).isEmpty()
        assertThat(successfulEmpty.relations).isEmpty()
        assertThat(failed.isSuccess).isFalse()
        assertThat(failed.errorMessage).isEqualTo(reason)
        assertThat(successfulEmpty.isSuccess).isTrue()
        assertThat(successfulEmpty.errorMessage).isNull()
    }

    @Test
    @DisplayName("null 또는 blank 원문은 관계가 없는 정상 결과다")
    fun parse_nullOrBlank_returnsEmptyRelations() {
        listOf<String?>(null, "", "   ").forEach { value ->
            val result = parser.parse(value, SOURCE_CODE)

            assertThat(result.isSuccess).isTrue()
            assertThat(result.relations).isEmpty()
            assertThat(result.errorMessage).isNull()
        }
    }

    @Test
    @DisplayName("공식 bracket group은 순서와 업종 의미를 보존한다")
    fun parse_validGroups_returnsNormalizedRelations() {
        val result =
            parser.parse(
                "[1^5246^식품판매업^4013^축산물판매업], [2^5246^식품판매업^5211^식품소분업]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isTrue()
        assertThat(result.relations)
            .extracting(
                NaraIndustryInclusionRelation::sequenceNo,
                NaraIndustryInclusionRelation::includedIndustryCode,
                NaraIndustryInclusionRelation::includedIndustryName,
            ).containsExactly(
                tuple(1, "4013", "축산물판매업"),
                tuple(2, "5211", "식품소분업"),
            )
    }

    @Test
    @DisplayName("완전히 동일한 전체 관계가 다른 순번으로 반복되면 한 건으로 정규화한다")
    fun parse_sameRelationWithDifferentSequence_deduplicatesByPairMeaning() {
        val result =
            parser.parse(
                "[9^5246^식품판매업^4013^축산물판매업],[1^5246^식품판매업^4013^축산물판매업]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isTrue()
        assertThat(result.errorMessage).isNull()
        assertThat(result.relations).containsExactly(
            NaraIndustryInclusionRelation(
                sequenceNo = 9,
                sourceIndustryCode = SOURCE_CODE,
                sourceIndustryName = "식품판매업",
                includedIndustryCode = "4013",
                includedIndustryName = "축산물판매업",
            ),
        )
    }

    @Test
    @DisplayName("같은 허용 관계라도 다른 순번의 기준 업종명이 충돌하면 실패한다")
    fun parse_sameRelationWithDifferentSequenceAndSourceName_returnsFailure() {
        val result =
            parser.parse(
                "[1^5246^식품판매업^4013^축산물판매업],[2^5246^다른기준업종명^4013^축산물판매업]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isFalse()
        assertThat(result.relations).isEmpty()
        assertThat(result.errorMessage).contains("제한·허용 쌍")
    }

    @Test
    @DisplayName("같은 관계라도 같은 순번이 반복되면 순번 유일성 위반으로 실패한다")
    fun parse_sameSequenceWithSameRelation_returnsFailure() {
        val result =
            parser.parse(
                "[1^5246^식품판매업^4013^축산물판매업],[1^5246^식품판매업^4013^축산물판매업]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isFalse()
        assertThat(result.relations).isEmpty()
        assertThat(result.errorMessage).contains("순번")
    }

    @Test
    @DisplayName("같은 제한·허용 쌍가 다른 이름으로 반복되면 원천 모순으로 실패한다")
    fun parse_sameCodeWithDifferentName_returnsFailure() {
        val result =
            parser.parse(
                "[1^5246^식품판매업^4013^축산물판매업],[2^5246^식품판매업^4013^다른업종명]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isFalse()
        assertThat(result.relations).isEmpty()
        assertThat(result.errorMessage).contains("제한·허용 쌍")
    }

    @Test
    @DisplayName("같은 순번이 다른 관계에 사용되면 원천 모순으로 실패한다")
    fun parse_sameSequenceWithDifferentRelation_returnsFailure() {
        val result =
            parser.parse(
                "[1^5246^식품판매업^4013^축산물판매업],[1^5246^식품판매업^5211^식품소분업]",
                SOURCE_CODE,
            )

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorMessage).contains("순번")
    }

    @Test
    @DisplayName("group 기준 업종 코드가 현재 item과 다르면 실패한다")
    fun parse_mismatchedSourceIndustryCode_returnsFailure() {
        val result = parser.parse("[1^9999^다른기준업종^4013^축산물판매업]", SOURCE_CODE)

        assertThat(result.isSuccess).isFalse()
        assertThat(result.errorMessage).contains("현재 item과 다릅니다")
    }

    @Test
    @DisplayName("불완전한 bracket 또는 token 구조는 부분 저장 없이 실패한다")
    fun parse_malformedGroups_returnsFailure() {
        listOf(
            "1^4013^축산물판매업^5246^식품판매업",
            "[1^4013^축산물판매업^5246^식품판매업",
            "[1^4013^축산물판매업^5246]",
            "[0^5246^식품판매업^4013^축산물판매업]",
            "[1^5246^식품판매업^^축산물판매업]",
            "[1^5246^식품판매업^4013^축산물판매업],",
        ).forEach { value ->
            val result = parser.parse(value, SOURCE_CODE)

            assertThat(result.isSuccess).describedAs(value).isFalse()
            assertThat(result.relations).describedAs(value).isEmpty()
            assertThat(result.errorMessage).describedAs(value).isNotBlank()
        }
    }

    @Test
    fun parse_officialExample_keepsDirectionAtEitherEndpoint() {
        listOf("0001", "0003").forEach { outer ->
            val result = parser.parse("[1^0001^토목공사업^0003^토목건축공사업]", outer)
            assertThat(result.isSuccess).isTrue()
            assertThat(result.relations).containsExactly(
                NaraIndustryInclusionRelation(1, "0001", "토목공사업", "0003", "토목건축공사업"),
            )
        }
    }

    @Test
    fun parse_manySourcesToOneIncluded_preservesAllFourPairs() {
        val result =
            parser.parse(
                "[1^5529^업종A^7477^업종B],[2^5530^업종C^5529^업종A]," +
                    "[3^5532^업종D^5529^업종A],[4^7468^업종E^5529^업종A]",
                "5529",
            )
        assertThat(result.isSuccess).isTrue()
        assertThat(result.relations.map { it.sourceIndustryCode to it.includedIndustryCode })
            .containsExactly("5529" to "7477", "5530" to "5529", "5532" to "5529", "7468" to "5529")
    }

    @Test
    fun parse_selfRelationAndEmptyNames_rejectsWholeInput() {
        listOf("[1^0001^업종A^0001^업종A]", "[1^0001^^0003^업종B]", "[1^0001^업종A^0003^]")
            .forEach { raw ->
                val result = parser.parse(raw, "0001")
                assertThat(result.isSuccess).isFalse()
                assertThat(result.relations).isEmpty()
            }
    }

    @Test
    fun missingNames_useOnlySameRunBasicNamesAndCountEveryToken() {
        val text = "[1^0001^^0003^],[2^0001^^0003^]"
        val deferred = parser.parse(text, "0001")
        assertThat(deferred.failures).hasSize(4)
        assertThat(deferred.failures.map { it.groupIndex }).containsExactly(1, 1, 2, 2)
        val resolved = parser.parse(text, "0001", mapOf("0001" to "업종A", "0003" to "업종B"))
        assertThat(resolved.isSuccess).isTrue()
        assertThat(resolved.resolvedNameCount).isEqualTo(4)
        assertThat(resolved.relations).hasSize(1)
        assertThat(resolved.relations.single().includedIndustryName).isEqualTo("업종B")
        val partiallyResolved = parser.parse(text, "0001", mapOf("0001" to "업종A"))
        assertThat(partiallyResolved.isSuccess).isFalse()
        assertThat(partiallyResolved.resolvedNameCount).isEqualTo(2)
        val laterMalformed = parser.parse("[1^0001^^0003^],[bad]", "0001", mapOf("0001" to "업종A", "0003" to "업종B"))
        assertThat(laterMalformed.isSuccess).isFalse()
        assertThat(laterMalformed.resolvedNameCount).isEqualTo(2)
    }

    @Test
    fun explicitNames_areNotReplacedAndErrorsDoNotLeakCodes() {
        val result = parser.parse("[1^0001^명시A^0003^명시B]", "0001", mapOf("0001" to "새A", "0003" to "새B"))
        assertThat(result.relations.single().includedIndustryName).isEqualTo("명시B")
        assertThat(result.resolvedNameCount).isZero()
        assertThat(parser.parse("[1^SECRET^A^PRIVATE^B]", "0001").errorMessage).doesNotContain("SECRET", "PRIVATE")
    }

    @Test
    fun malformedGroup_preservesValidNeighborsAtEveryPosition() {
        for (badIndex in 0..2) {
            val groups = mutableListOf("[1^A^A^B^B]", "[2^A^A^C^C]", "[3^A^A^D^D]")
            groups[badIndex] = "[bad]"
            val parsed = parser.parse(groups.joinToString(","), "A")
            assertThat(parsed.relations).hasSize(2)
            assertThat(parsed.observations.map { it.groupIndex }).containsExactlyElementsOf((1..3).filter { it != badIndex + 1 })
            assertThat(parsed.failures.single().groupIndex).isEqualTo(badIndex + 1)
            assertThat(parsed.failures.single().pair).isNull()
        }
    }

    @Test
    fun damagedBoundary_defersWholeItemWithoutGuessingAnyGroup() {
        val parsed = parser.parse("[1^A^A^B^B],broken,[3^A^A^D^D]", "A")
        assertThat(parsed.relations).isEmpty()
        assertThat(parsed.observations).isEmpty()
        assertThat(parsed.failures.single().groupIndex).isNull()
    }

    @Test
    fun duplicateSequence_defersEverySharedSequenceAndPreservesOtherGroups() {
        val parsed = parser.parse("[1^A^A^B^B],[1^A^A^C^C],[2^A^A^D^D]", "A")
        assertThat(parsed.relations.single().includedIndustryCode).isEqualTo("D")
        assertThat(parsed.failures.map { it.groupIndex }).containsExactly(1, 2)
        assertThat(parsed.failures.map { it.code }).containsOnly(NaraIndustryMasterParseErrorCode.DUPLICATE_RELATION_SEQUENCE)
    }

    @Test
    fun knownFailedPair_cannotBeRecoveredByNormalDuplicateAndKeepsTrueReason() {
        val parsed = parser.parse("[1^A^A^B^],[2^A^A^B^B],[3^A^A^C^C]", "A")
        assertThat(parsed.relations.single().includedIndustryCode).isEqualTo("C")
        assertThat(parsed.failures.map { it.groupIndex to it.code }).containsExactly(
            1 to NaraIndustryMasterParseErrorCode.MISSING_RELATION_NAME,
            2 to NaraIndustryMasterParseErrorCode.RELATION_PAIR_DEFERRED,
        )
        assertThat(parsed.failures.map { it.pair }).containsOnly("A" to "B")
    }

    @Test
    fun pairConflict_keepsAllLocationsAndUnrelatedNormalPair() {
        val parsed = parser.parse("[9^A^A^B^B],[1^A^A^B^other],[3^A^A^C^C]", "A")
        assertThat(parsed.relations.single().includedIndustryCode).isEqualTo("C")
        assertThat(parsed.failures.map { it.groupIndex }).containsExactly(1, 2)
        val repeated = parser.parse("[9^A^A^B^B],[1^A^A^B^B]", "A")
        assertThat(repeated.relations.single().sequenceNo).isEqualTo(9)
        assertThat(repeated.observations.map { it.groupIndex to it.relation.sequenceNo }).containsExactly(1 to 9, 2 to 1)
    }

    @Test
    fun nameResolution_countsTokensEvenWhenAnotherRuleDefersGroup() {
        val parsed = parser.parse("[0^A^^B^],[1^A^A^C^C]", "A", mapOf("A" to "A", "B" to "B"))
        assertThat(parsed.resolvedNameCount).isEqualTo(2)
        assertThat(parsed.relations.single().includedIndustryCode).isEqualTo("C")
        assertThat(parsed.failures.single().pair).isEqualTo("A" to "B")
    }

    private companion object {
        private const val SOURCE_CODE = "5246"
    }
}
