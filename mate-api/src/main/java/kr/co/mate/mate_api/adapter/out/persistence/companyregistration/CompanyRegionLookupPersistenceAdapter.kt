package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGION_NAMES
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.LocalDate

/** 현재 지역 마스터와 검증된 지역명 색인에서 회사 주소의 시작 부분과 일치하는 후보를 찾는다. */
@Repository
class CompanyRegionLookupPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyRegionLookupPort {
    /** 주소 중간의 우연한 문자열은 제외하고 전체 주소가 지역명과 같거나 `지역명 + 공백`으로 시작할 때만 반환한다. */
    override fun findAddressPrefixCandidates(
        normalizedAddress: String,
        referenceDate: LocalDate,
    ): List<CompanyAddressRegionCandidate> {
        val address = DSL.`val`(normalizedAddress)
        val nameWithBoundary = REGION_NAMES.NORMALIZED_NAME.concat(" ")
        return dsl
            .selectDistinct(
                REGIONS.ID,
                REGIONS.DEPTH,
                REGION_NAMES.NORMALIZED_NAME,
            ).from(REGION_NAMES)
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

    private companion object {
        val SUPPORTED_NAME_TYPES = setOf("OFFICIAL_FULL_NAME", "OFFICIAL_NAME", "OLD_NAME", "ALIAS", "ABBREVIATION")
    }
}
