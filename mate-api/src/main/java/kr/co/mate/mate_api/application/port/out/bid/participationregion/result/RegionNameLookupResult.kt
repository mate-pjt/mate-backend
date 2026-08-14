package kr.co.mate.mate_api.application.port.out.bid.participationregion.result

import java.time.LocalDate

/**
 * region_names 색인과 regions를 함께 조회한 지역 후보 한 건이다.
 */
data class RegionNameLookupResult(
    val regionId: Long,
    val regionCode: String,
    val regionFullName: String,
    val regionActive: Boolean,
    val matchedName: String,
    val normalizedName: String,
    val nameType: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
)
