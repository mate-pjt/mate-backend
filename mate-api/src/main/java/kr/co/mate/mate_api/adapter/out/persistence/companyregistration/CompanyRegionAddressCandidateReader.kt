package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGION_NAMES
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.LocalDate

private val SUPPORTED_NAME_TYPES = setOf("OFFICIAL_FULL_NAME", "OFFICIAL_NAME", "OLD_NAME", "ALIAS", "ABBREVIATION")

/** 주어진 transaction context에서 주소 prefix와 일치하는 현재 지역명 후보만 읽는다. */
@Component
class CompanyRegionAddressCandidateReader {
    /** caller의 DB snapshot을 유지하면서 지원하는 공식명·별칭 후보를 지역별 한 건으로 반환한다. */
    fun find(
        dsl: DSLContext,
        normalizedAddress: String,
        referenceDate: LocalDate,
    ): List<CompanyAddressRegionCandidate> {
        val address = DSL.`val`(normalizedAddress)
        val nameWithBoundary = REGION_NAMES.NORMALIZED_NAME.concat(" ")
        return dsl
            .selectDistinct(REGIONS.ID, REGIONS.DEPTH, REGION_NAMES.NORMALIZED_NAME)
            .from(REGION_NAMES)
            .join(REGIONS)
            .on(REGIONS.ID.eq(REGION_NAMES.REGION_ID))
            .where(REGIONS.IS_ACTIVE.isTrue)
            .and(REGIONS.DELETED_AT.isNull)
            .and(REGION_NAMES.DELETED_AT.isNull)
            .and(REGION_NAMES.NAME_TYPE.`in`(SUPPORTED_NAME_TYPES))
            .and(REGION_NAMES.VALID_FROM.isNull.or(REGION_NAMES.VALID_FROM.le(referenceDate)))
            .and(REGION_NAMES.VALID_TO.isNull.or(REGION_NAMES.VALID_TO.gt(referenceDate)))
            .and(address.eq(REGION_NAMES.NORMALIZED_NAME).or(address.startsWith(nameWithBoundary)))
            .fetch { record ->
                CompanyAddressRegionCandidate(
                    regionId = requireNotNull(record[REGIONS.ID]),
                    depth = requireNotNull(record[REGIONS.DEPTH]),
                    matchedName = requireNotNull(record[REGION_NAMES.NORMALIZED_NAME]),
                )
            }
    }
}
