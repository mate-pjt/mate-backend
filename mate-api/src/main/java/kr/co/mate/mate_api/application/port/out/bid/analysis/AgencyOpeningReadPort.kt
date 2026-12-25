package kr.co.mate.mate_api.application.port.out.bid.analysis

import java.math.BigDecimal
import java.time.OffsetDateTime

/** 계산해 둔 개찰을 발주기관별로 읽는다. 다시 계산할 수 없는 개찰은 모두 빠진다. */
interface AgencyOpeningReadPort {
    /**
     * 기간 안에 개찰이 있는 발주기관을 찾는다.
     *
     * @param filter 기간과 업무
     * @param keyword 기관명의 일부. null이면 모든 기관이다. 대소문자는 가리지 않는다.
     * @param limit 최대 기관 수
     * @return 개찰이 많은 기관부터
     */
    fun findAgencies(
        filter: BidOpeningFilter,
        keyword: String?,
        limit: Int,
    ): List<AgencyReadModel>

    /**
     * @param agencyId 발주기관 ID
     * @return 없는 ID면 null
     */
    fun findAgencyName(agencyId: Int): String?

    /**
     * 한 기관의 개찰을 오래된 것부터 읽는다.
     *
     * @param agencyId 발주기관 ID
     * @param filter 기간과 업무
     */
    fun findOpenings(
        agencyId: Int,
        filter: BidOpeningFilter,
    ): List<AgencyOpeningReadModel>

    /**
     * 한 기관의 개찰에 참여한 모든 업체의 투찰을 사정률 구간마다 센다.
     *
     * @param agencyId 발주기관 ID
     * @param filter 기간과 업무
     * @param edges 구간을 나누는 비율(%). 낮은 값부터다.
     * @return 낮은 구간부터 센 투찰 수. 크기는 edges보다 하나 크다.
     */
    fun countBidsByRateBand(
        agencyId: Int,
        filter: BidOpeningFilter,
        edges: List<BigDecimal>,
    ): List<Int>

    /**
     * 한 기관의 개찰에 참여한 업체를 모은다. 사업자번호를 모르는 업체는 같은 업체인지 알 수 없어 뺀다.
     *
     * @param agencyId 발주기관 ID
     * @param filter 기간과 업무
     * @param limit 자주 투찰한 업체를 최대 몇 곳까지 읽을지
     */
    fun findBidders(
        agencyId: Int,
        filter: BidOpeningFilter,
        limit: Int,
    ): AgencyBiddersReadModel
}

data class AgencyReadModel(
    val agencyId: Int,
    val agencyName: String,
    val openingCount: Int,
    val medianCompanyCount: Int,
    val averageRate: BigDecimal,
)

data class AgencyOpeningReadModel(
    val bidNoticeId: Long,
    val noticeName: String,
    val openedAt: OffsetDateTime,
    val companyCount: Int,
    val plannedPriceRate: BigDecimal,
    /** 예비가격 범위. ±2%면 2, ±3%면 3이고 알 수 없으면 null이다. */
    val reservePriceRange: Int?,
    /** 뽑힌 예비가격 번호 네 개. 모두 공개되지 않았으면 빈 목록이다. */
    val drawnNumbers: List<Int>,
    /** 1순위의 사정률. 1순위가 없던 개찰이면 null이다. */
    val firstPlaceRate: BigDecimal?,
)

data class AgencyBiddersReadModel(
    /** 서로 다른 업체 수 */
    val bidderCount: Int,
    /** 그 업체들이 넣은 투찰 수 */
    val bidCount: Int,
    /** 그 업체들이 1순위가 된 횟수. 공동 1순위는 업체마다 센다. */
    val firstPlaceCount: Int,
    /** 그중에서 두 번 이상 1순위가 된 업체의 횟수 */
    val repeatedFirstPlaceCount: Int,
    /** 많이 투찰한 업체부터 */
    val regulars: List<Regular>,
) {
    data class Regular(
        val bidderId: Int,
        val companyName: String,
        val bidCount: Int,
        val firstPlaceCount: Int,
        val expectedFirstPlaceCount: Double,
        val averageFirstPlaceCount: Double,
    )
}
