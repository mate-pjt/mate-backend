package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 나라장터 원문 지역명을 regions/region_names 기준으로 매칭하는 application service다.
 *
 * 원문을 그대로 찾고, 실패했을 때만 안전한 행정구역 명칭 보정을 적용한다.
 * 한 이름이 여러 지역 후보에 걸리면 임의로 고르지 않고 검토 필요 상태로 남긴다.
 */
@Service
@Transactional(readOnly = true)
class BidNoticeParticipationRegionMatcher(
    private val regionNameLookupPort: RegionNameLookupPort,
) {
    /**
     * 원문 지역명을 기준일에 유효한 내부 지역 마스터 후보와 연결한다.
     */
    fun match(
        rawRegionName: String,
        referenceDate: LocalDate? = null,
    ): BidNoticeParticipationRegionMatchResult {
        val cleanedName = rawRegionName.cleanRegionName()
        if (cleanedName.isBlank()) {
            return cleanedName.toUnmatchedResult()
        }

        val exactMatch =
            regionNameLookupPort
                .findByNormalizedName(cleanedName)
                .toMatchResult(cleanedName, cleanedName, referenceDate)
        if (exactMatch != null) {
            return exactMatch
        }

        val normalizedName = cleanedName.normalizeAdministrativeRegionName()
        if (normalizedName == cleanedName) {
            return cleanedName.toUnmatchedResult()
        }

        return regionNameLookupPort
            .findByNormalizedName(normalizedName)
            .toMatchResult(
                cleanedName,
                normalizedName,
                referenceDate,
                BidNoticeParticipationRegionMappingStatus.MATCHED_BY_NORMALIZATION,
            )
            ?: BidNoticeParticipationRegionMatchResult(
                rawRegionName = cleanedName,
                normalizedRegionName = normalizedName,
                regionId = null,
                regionCode = null,
                regionFullName = null,
                mappingStatus = BidNoticeParticipationRegionMappingStatus.UNMATCHED,
            )
    }

    private fun List<RegionNameLookupResult>.toMatchResult(
        rawRegionName: String,
        normalizedName: String,
        referenceDate: LocalDate?,
        matchedStatus: BidNoticeParticipationRegionMappingStatus = BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT,
    ): BidNoticeParticipationRegionMatchResult? {
        if (isEmpty()) return null

        val effectiveCandidates =
            if (referenceDate == null) {
                this
            } else {
                filter { candidate -> candidate.isValidOn(referenceDate) }
            }
        if (effectiveCandidates.isEmpty()) {
            return rawRegionName.toNeedsReviewResult(normalizedName)
        }

        val candidatesByRegion = effectiveCandidates.groupBy { it.regionId }

        return when (candidatesByRegion.size) {
            0 -> null
            1 -> {
                val candidate = candidatesByRegion.values.single().minBy { it.nameType.matchPriority() }
                candidate.toResult(rawRegionName, normalizedName, matchedStatus.toNameTypeAwareStatus(candidate.nameType))
            }
            else -> rawRegionName.toNeedsReviewResult(normalizedName)
        }
    }

    private fun RegionNameLookupResult.toResult(
        rawRegionName: String,
        normalizedName: String,
        mappingStatus: BidNoticeParticipationRegionMappingStatus,
    ): BidNoticeParticipationRegionMatchResult =
        BidNoticeParticipationRegionMatchResult(
            rawRegionName = rawRegionName,
            normalizedRegionName = normalizedName,
            regionId = regionId,
            regionCode = regionCode,
            regionFullName = regionFullName,
            mappingStatus = mappingStatus,
        )

    private fun BidNoticeParticipationRegionMappingStatus.toNameTypeAwareStatus(
        nameType: String,
    ): BidNoticeParticipationRegionMappingStatus =
        if (this == BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT && nameType in ALIAS_NAME_TYPES) {
            BidNoticeParticipationRegionMappingStatus.MATCHED_BY_ALIAS
        } else {
            this
        }

    private fun String.matchPriority(): Int = if (this in OFFICIAL_NAME_TYPES) 0 else 1

    /** 지역 마스터의 유효기간은 시작일 포함, 종료일 미포함 구간으로 해석한다. */
    private fun RegionNameLookupResult.isValidOn(referenceDate: LocalDate): Boolean =
        (validFrom == null || !referenceDate.isBefore(validFrom)) &&
            (validTo == null || referenceDate.isBefore(validTo))

    private fun String.toNeedsReviewResult(normalizedName: String): BidNoticeParticipationRegionMatchResult =
        BidNoticeParticipationRegionMatchResult(
            rawRegionName = this,
            normalizedRegionName = normalizedName,
            regionId = null,
            regionCode = null,
            regionFullName = null,
            mappingStatus = BidNoticeParticipationRegionMappingStatus.NEEDS_REVIEW,
        )

    private fun String.toUnmatchedResult(): BidNoticeParticipationRegionMatchResult =
        BidNoticeParticipationRegionMatchResult(
            rawRegionName = this,
            normalizedRegionName = this,
            regionId = null,
            regionCode = null,
            regionFullName = null,
            mappingStatus = BidNoticeParticipationRegionMappingStatus.UNMATCHED,
        )

    private companion object {
        private val OFFICIAL_NAME_TYPES = setOf("OFFICIAL_FULL_NAME", "OFFICIAL_NAME")
        private val ALIAS_NAME_TYPES = setOf("OLD_NAME", "ALIAS", "ABBREVIATION")
    }
}

private val DUPLICATE_SPACES = Regex("\\s+")

/**
 * 원문 지역명 비교 전에 앞뒤 공백과 중복 공백만 제거한다.
 */
fun String.cleanRegionName(): String = trim().replace(DUPLICATE_SPACES, " ")

/**
 * 법령 변경으로 명칭이 바뀐 광역 지자체 이름을 현재 공식 명칭으로 보정한다.
 */
fun String.normalizeAdministrativeRegionName(): String =
    when {
        this == "전라북도" -> "전북특별자치도"
        startsWith("전라북도 ") -> replacePrefix("전라북도", "전북특별자치도")
        this == "전북" -> "전북특별자치도"
        startsWith("전북 ") -> replacePrefix("전북", "전북특별자치도")
        this == "강원도" -> "강원특별자치도"
        startsWith("강원도 ") -> replacePrefix("강원도", "강원특별자치도")
        this == "강원" -> "강원특별자치도"
        startsWith("강원 ") -> replacePrefix("강원", "강원특별자치도")
        else -> this
    }

private fun String.replacePrefix(
    oldPrefix: String,
    newPrefix: String,
): String = newPrefix + removePrefix(oldPrefix)
