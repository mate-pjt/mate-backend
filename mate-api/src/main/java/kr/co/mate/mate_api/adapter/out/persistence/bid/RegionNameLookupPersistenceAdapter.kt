package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGION_NAMES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository

/**
 * region_names 지역명 색인을 조회하는 jOOQ persistence adapter다.
 */
@Repository
class RegionNameLookupPersistenceAdapter(
    private val dsl: DSLContext,
) : RegionNameLookupPort {
    /**
     * 정규화된 지역명과 정확히 일치하는 살아있는 색인 row를 조회한다.
     *
     * regions는 과거/폐지 지역도 매칭 대상이므로 is_active로 필터하지 않는다.
     */
    override fun findByNormalizedName(normalizedName: String): List<RegionNameLookupResult> =
        dsl
            .select(
                REGIONS.ID,
                REGIONS.CODE,
                REGIONS.FULL_NAME,
                REGIONS.IS_ACTIVE,
                REGIONS.VALID_FROM,
                REGIONS.VALID_TO,
                REGION_NAMES.NAME,
                REGION_NAMES.NORMALIZED_NAME,
                REGION_NAMES.NAME_TYPE,
            ).from(REGION_NAMES)
            .join(REGIONS)
            .on(REGIONS.ID.eq(REGION_NAMES.REGION_ID))
            .where(REGION_NAMES.NORMALIZED_NAME.eq(normalizedName))
            .and(REGION_NAMES.DELETED_AT.isNull)
            .and(REGIONS.DELETED_AT.isNull)
            .orderBy(REGIONS.ID.asc())
            .fetch { row -> row.toLookupResult() }
}

private fun Record.toLookupResult(): RegionNameLookupResult =
    RegionNameLookupResult(
        regionId = required(get(REGIONS.ID), "지역명 색인의 region id가 없습니다."),
        regionCode = required(get(REGIONS.CODE), "지역명 색인의 region code가 없습니다."),
        regionFullName = required(get(REGIONS.FULL_NAME), "지역명 색인의 region full name이 없습니다."),
        regionActive = required(get(REGIONS.IS_ACTIVE), "지역명 색인의 region active 값이 없습니다."),
        matchedName = required(get(REGION_NAMES.NAME), "지역명 색인의 name이 없습니다."),
        normalizedName = required(get(REGION_NAMES.NORMALIZED_NAME), "지역명 색인의 normalized name이 없습니다."),
        nameType = required(get(REGION_NAMES.NAME_TYPE), "지역명 색인의 name type이 없습니다."),
        validFrom = get(REGIONS.VALID_FROM),
        validTo = get(REGIONS.VALID_TO),
    )

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
