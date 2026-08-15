package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityCurrentIndustry
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferenceData
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.domain.companyprofile.IndustryLegalRegime
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BidNoticeConstructionCapabilityIndustryResolverTest {
    @Test
    @DisplayName("current exact code는 이름과 successor보다 먼저 확정한다")
    fun resolve_exactCurrentCode_hasHighestPriority() {
        val port =
            FakeReferencePort(
                currentIndustries =
                    listOf(
                        current(target(1, "0045", "토목공사업"), "토목공사업"),
                        current(target(2, "0046", "포장공사업"), "포장공사업"),
                    ),
            )

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("0045", "포장 공사업")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE)
        assertThat(result.matchedIndustry?.id).isEqualTo(1L)
    }

    @Test
    @DisplayName("current normalized name은 separator 차이를 제거해 확정한다")
    fun resolve_currentNormalizedName_returnsCurrentName() {
        val port = FakeReferencePort(currentIndustries = listOf(current(target(2, "0046", "포장공사업"), "포장공사업")))

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD", "포장ㆍ 공사업")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_NAME)
    }

    @Test
    @DisplayName("G2B_NOTICE old code exact successor는 같은 scope generic name보다 먼저 적용된다")
    fun resolve_noticeExactCodeSuccessor_precedesGenericName() {
        val exact =
            mapping(
                21,
                IndustryReferenceSourceSystem.G2B_NOTICE,
                target(3, "4989", "지반조성업"),
                "토공사",
                normalizedSourceName = "토공사업",
                sourceCode = "OLD-0045",
            )
        val generic =
            mapping(22, IndustryReferenceSourceSystem.G2B_NOTICE, target(4, "4991", "금속창호업"), "토공사", "토공사업")
        val port = FakeReferencePort(mappings = listOf(exact, generic))

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD-0045", "토공사업")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR)
        assertThat(result.matchedIndustry?.id).isEqualTo(3L)
        assertThat(result.industryReferenceMappingId).isEqualTo(21L)
    }

    @Test
    @DisplayName("G2B_NOTICE generic successor는 COMMON code exact보다 source scope 우선이다")
    fun resolve_noticeGeneric_precedesCommonExact() {
        val noticeGeneric =
            mapping(31, IndustryReferenceSourceSystem.G2B_NOTICE, target(3, "4989", "지반조성업"), "토공사", "토공사업")
        val commonExact =
            mapping(
                32,
                IndustryReferenceSourceSystem.COMMON,
                target(4, "4991", "금속창호업"),
                "토공사",
                normalizedSourceName = "토공사업",
                sourceCode = "OLD-0045",
            )
        val port =
            FakeReferencePort(mappings = listOf(noticeGeneric, commonExact))

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD-0045", "토공사업")

        assertThat(result.industryReferenceMappingId).isEqualTo(31L)
    }

    @Test
    @DisplayName("G2B_NOTICE official successor가 COMMON보다 먼저 적용된다")
    fun resolve_noticeSuccessor_precedesCommon() {
        val notice =
            mapping(11, IndustryReferenceSourceSystem.G2B_NOTICE, target(3, "4989", "지반조성ㆍ포장공사업"), "토공사", "토공사업")
        val common =
            mapping(12, IndustryReferenceSourceSystem.COMMON, target(4, "4991", "금속창호업"), "토공사", "토공사업")
        val port = FakeReferencePort(mappings = listOf(notice, common))

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD", "토공사업")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR)
        assertThat(result.matchedIndustry?.id).isEqualTo(3L)
        assertThat(result.industryReferenceMappingId).isEqualTo(11L)
    }

    @Test
    @DisplayName("notice scope에 후보가 없으면 COMMON exact official successor로 fallback한다")
    fun resolve_commonSuccessor_isSecondScope() {
        val common =
            mapping(12, IndustryReferenceSourceSystem.COMMON, target(3, "4989", "지반조성ㆍ포장공사업"), "토공사", "토공사업")
        val port = FakeReferencePort(mappings = listOf(common))

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD", "토공사업")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR)
    }

    @Test
    @DisplayName("같은 target이라도 successor 세부 의미가 둘이면 ambiguous로 보존한다")
    fun resolve_sameTargetDifferentMeaning_returnsAmbiguous() {
        val target = target(3, "4989", "지반조성ㆍ포장공사업")
        val port =
            FakeReferencePort(
                mappings =
                    listOf(
                        mapping(11, IndustryReferenceSourceSystem.G2B_NOTICE, target, "토공사"),
                        mapping(12, IndustryReferenceSourceSystem.G2B_NOTICE, target, "포장공사"),
                    ),
            )

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD", "구업종")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.AMBIGUOUS)
        assertThat(result.matchedIndustry).isNull()
        assertThat(result.industryReferenceMappingId).isNull()
    }

    @Test
    @DisplayName("old code exact 단계에서 서로 다른 semantic successor가 나오면 generic fallback 없이 ambiguous다")
    fun resolve_exactCodeDifferentMeanings_returnsAmbiguousWithoutFallback() {
        val exactCandidates =
            listOf(
                mapping(
                    41,
                    IndustryReferenceSourceSystem.G2B_NOTICE,
                    target(3, "4989", "지반조성업"),
                    "토공사",
                    sourceCode = "OLD-0045",
                ),
                mapping(
                    42,
                    IndustryReferenceSourceSystem.G2B_NOTICE,
                    target(4, "4991", "금속창호업"),
                    "창호공사",
                    sourceCode = "OLD-0045",
                ),
            )
        val port = FakeReferencePort(mappings = exactCandidates)

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("OLD-0045", "구업종")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.AMBIGUOUS)
    }

    @Test
    @DisplayName("NAME_ALIAS query를 호출하지 않고 근거가 없으면 unmapped로 남긴다")
    fun resolve_withoutOfficialEvidence_returnsUnmappedWithoutAliasQuery() {
        val port = FakeReferencePort()

        val result = BidNoticeConstructionCapabilityIndustryResolver(port).resolve("9999", "미확인업종")

        assertThat(result.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.UNMAPPED)
    }

    @Test
    @DisplayName("서로 다른 lookup 100개도 reference snapshot은 한 번만 읽는다")
    fun resolveAll_oneHundredLookups_loadsReferenceOnce() {
        val port = FakeReferencePort()

        val results =
            BidNoticeConstructionCapabilityIndustryResolver(port).resolveAll(
                (1..100).map { index -> BidNoticeConstructionCapabilityIndustryLookup("OLD-$index", "미확인업종$index") },
            )

        assertThat(results).hasSize(100)
        assertThat(results).allMatch { it.mappingStatus == BidNoticeConstructionCapabilityLimitMappingStatus.UNMAPPED }
        assertThat(port.loadCount).isEqualTo(1)
    }

    private class FakeReferencePort(
        private val currentIndustries: List<BidNoticeConstructionCapabilityCurrentIndustry> = emptyList(),
        private val mappings: List<IndustryReferenceMappingReadModel> = emptyList(),
    ) : BidNoticeConstructionCapabilityIndustryReferencePort {
        var loadCount = 0

        override fun load(): BidNoticeConstructionCapabilityIndustryReferenceData {
            loadCount += 1
            return BidNoticeConstructionCapabilityIndustryReferenceData(currentIndustries, mappings)
        }
    }

    private fun current(
        target: IndustryReferenceTargetReadModel,
        normalizedName: String,
    ) = BidNoticeConstructionCapabilityCurrentIndustry(normalizedName, target)

    private fun target(
        id: Long,
        code: String,
        name: String,
    ) = IndustryReferenceTargetReadModel(id, code, name)

    private fun mapping(
        id: Long,
        source: IndustryReferenceSourceSystem,
        target: IndustryReferenceTargetReadModel,
        subcategory: String,
        normalizedSourceName: String = "구업종",
        sourceCode: String? = null,
    ) = IndustryReferenceMappingReadModel(
        id = id,
        legalRegime = IndustryLegalRegime.CONSTRUCTION,
        sourceSystem = source,
        sourceCode = sourceCode,
        normalizedSourceName = normalizedSourceName,
        kind = IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
        target = target,
        displaySubcategoryName = subcategory,
        authorityName = "공식 근거",
        authorityUrl = "https://example.test/official",
        effectiveFrom = LocalDate.of(2022, 1, 1),
        mappingVersion = "TEST-V1",
    )
}
