package kr.co.mate.mate_api.application.port.out.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult

/**
 * 지역명 색인에서 특정 이름이 가리키는 지역 후보를 찾는 persistence port다.
 */
interface RegionNameLookupPort {
    /**
     * 정규화된 지역명과 정확히 일치하는 지역 후보를 조회한다.
     */
    fun findByNormalizedName(normalizedName: String): List<RegionNameLookupResult>
}
