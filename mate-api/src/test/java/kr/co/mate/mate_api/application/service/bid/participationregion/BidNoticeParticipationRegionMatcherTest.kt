package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDate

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
    @DisplayName("동일한 공식 지역명이 과거와 현재 코드에 있으면 원문 기준일에 유효한 지역을 선택한다")
    fun match_sameOfficialNameAcrossHistory_selectsCandidateValidOnReferenceDate() {
        lookupPort.register(
            region(
                id = 481,
                code = "48110",
                fullName = "경상남도 창원시",
                active = false,
                validFrom = LocalDate.parse("1988-04-23"),
                validTo = LocalDate.parse("2010-07-01"),
            ),
        )
        lookupPort.register(
            region(
                id = 482,
                code = "48120",
                fullName = "경상남도 창원시",
                validFrom = LocalDate.parse("2010-07-01"),
            ),
        )

        val currentResult = matcher.match("경상남도 창원시", LocalDate.parse("2026-08-12"))
        val historicalResult = matcher.match("경상남도 창원시", LocalDate.parse("2009-12-31"))

        assertThat(currentResult.regionCode).isEqualTo("48120")
        assertThat(currentResult.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
        assertThat(historicalResult.regionCode).isEqualTo("48110")
        assertThat(historicalResult.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("지역 변경 경계일에는 종료일이 같은 과거 코드가 아니라 새 코드를 선택한다")
    fun match_onValidityBoundary_selectsNewRegion() {
        lookupPort.register(
            region(
                id = 481,
                code = "48110",
                fullName = "경상남도 창원시",
                active = false,
                validFrom = LocalDate.parse("1988-04-23"),
                validTo = LocalDate.parse("2010-07-01"),
            ),
        )
        lookupPort.register(
            region(
                id = 482,
                code = "48120",
                fullName = "경상남도 창원시",
                validFrom = LocalDate.parse("2010-07-01"),
            ),
        )

        val result = matcher.match("경상남도 창원시", LocalDate.parse("2010-07-01"))

        assertThat(result.regionCode).isEqualTo("48120")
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
        validFrom: LocalDate? = null,
        validTo: LocalDate? = null,
    ): RegionNameLookupResult =
        RegionNameLookupResult(
            regionId = id,
            regionCode = code,
            regionFullName = fullName,
            regionActive = active,
            matchedName = normalizedName,
            normalizedName = normalizedName,
            nameType = nameType,
            validFrom = validFrom,
            validTo = validTo,
        )
}
