package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeParticipationRegionMatcherTest {
    private val lookupPort = FakeRegionNameLookupPort()
    private val matcher = BidNoticeParticipationRegionMatcher(lookupPort)

    @Test
    @DisplayName("원문 지역명이 공식 전체 이름과 같으면 exact 매칭한다")
    fun match_exactName() {
        lookupPort.register(region(id = 1, code = "29", fullName = "광주광역시", active = false))

        val result = matcher.match("광주광역시")

        assertThat(result.regionId).isEqualTo(1)
        assertThat(result.regionCode).isEqualTo("29")
        assertThat(result.regionFullName).isEqualTo("광주광역시")
        assertThat(result.normalizedRegionName).isEqualTo("광주광역시")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("같은 지역을 가리키는 이름 색인이 여러 건이어도 하나의 지역으로 exact 매칭한다")
    fun match_multipleNamesForSameRegion_matchesSingleRegion() {
        lookupPort.register(region(id = 1, code = "30", fullName = "대전광역시", nameType = "ALIAS"))
        lookupPort.register(region(id = 1, code = "30", fullName = "대전광역시", nameType = "OFFICIAL_FULL_NAME"))

        val result = matcher.match("대전광역시")

        assertThat(result.regionId).isEqualTo(1)
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("승인된 별칭으로 지역을 찾으면 별칭 매칭 상태를 반환한다")
    fun match_aliasName_returnsAliasStatus() {
        lookupPort.register(
            region(
                id = 2,
                code = "52140",
                fullName = "전북특별자치도 익산시",
                normalizedName = "전북 익산시",
                nameType = "ALIAS",
            ),
        )

        val result = matcher.match("전북 익산시")

        assertThat(result.regionId).isEqualTo(2)
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_BY_ALIAS)
    }

    @Test
    @DisplayName("과거 공식 지역명은 현재 지역으로 덮어쓰지 않고 과거 지역에 exact 매칭한다")
    fun match_historicalOfficialName_matchesHistoricalRegionExactly() {
        lookupPort.register(region(id = 2, code = "45140", fullName = "전라북도 익산시", active = false))
        lookupPort.register(region(id = 3, code = "52140", fullName = "전북특별자치도 익산시"))

        val result = matcher.match("전라북도 익산시")

        assertThat(result.regionId).isEqualTo(2)
        assertThat(result.regionCode).isEqualTo("45140")
        assertThat(result.regionFullName).isEqualTo("전라북도 익산시")
        assertThat(result.rawRegionName).isEqualTo("전라북도 익산시")
        assertThat(result.normalizedRegionName).isEqualTo("전라북도 익산시")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("공백을 정리한 과거 공식 지역명도 과거 지역에 exact 매칭한다")
    fun match_cleanedHistoricalOfficialName_matchesHistoricalRegionExactly() {
        lookupPort.register(region(id = 4, code = "42110", fullName = "강원도 춘천시", active = false))
        lookupPort.register(region(id = 5, code = "51110", fullName = "강원특별자치도 춘천시"))

        val result = matcher.match("  강원도   춘천시 ")

        assertThat(result.regionId).isEqualTo(4)
        assertThat(result.regionCode).isEqualTo("42110")
        assertThat(result.normalizedRegionName).isEqualTo("강원도 춘천시")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("공식 전체 이름과 일치하지 않는 축약명은 현재 공식 이름으로 보정한다")
    fun match_abbreviatedName_normalizesToCurrentOfficialRegion() {
        lookupPort.register(region(id = 6, code = "52140", fullName = "전북특별자치도 익산시"))

        val result = matcher.match("전북 익산시")

        assertThat(result.regionId).isEqualTo(6)
        assertThat(result.normalizedRegionName).isEqualTo("전북특별자치도 익산시")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_BY_NORMALIZATION)
    }

    @Test
    @DisplayName("같은 이름으로 여러 지역 후보가 있으면 임의 선택하지 않고 검토 필요로 남긴다")
    fun match_ambiguousName() {
        lookupPort.register(region(id = 4, code = "11110", fullName = "서울특별시 동구", normalizedName = "동구"))
        lookupPort.register(region(id = 5, code = "26170", fullName = "부산광역시 동구", normalizedName = "동구"))

        val result = matcher.match("동구")

        assertThat(result.regionId).isNull()
        assertThat(result.normalizedRegionName).isEqualTo("동구")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.NEEDS_REVIEW)
    }

    @Test
    @DisplayName("지역명으로 볼 수 없는 값은 원문만 보존하고 미매칭 처리한다")
    fun match_unmatchedName() {
        val result = matcher.match("공고서 참조")

        assertThat(result.regionId).isNull()
        assertThat(result.rawRegionName).isEqualTo("공고서 참조")
        assertThat(result.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.UNMATCHED)
    }

    private class FakeRegionNameLookupPort : RegionNameLookupPort {
        private val resultsByNormalizedName = mutableMapOf<String, MutableList<RegionNameLookupResult>>()

        fun register(result: RegionNameLookupResult) {
            resultsByNormalizedName.getOrPut(result.normalizedName) { mutableListOf() }.add(result)
        }

        override fun findByNormalizedName(normalizedName: String): List<RegionNameLookupResult> =
            resultsByNormalizedName[normalizedName].orEmpty()
    }

    private fun region(
        id: Long,
        code: String,
        fullName: String,
        active: Boolean = true,
        normalizedName: String = fullName,
        nameType: String = "OFFICIAL_FULL_NAME",
    ): RegionNameLookupResult =
        RegionNameLookupResult(
            regionId = id,
            regionCode = code,
            regionFullName = fullName,
            regionActive = active,
            matchedName = normalizedName,
            normalizedName = normalizedName,
            nameType = nameType,
        )
}
