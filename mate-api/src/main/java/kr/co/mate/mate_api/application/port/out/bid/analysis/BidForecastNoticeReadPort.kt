package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastListSort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import java.time.OffsetDateTime

/** AI 투찰가 목록에 올릴 공고를 고른다. */
fun interface BidForecastNoticeReadPort {
    /**
     * 사용자에게 공개됐고 아직 마감하지 않았으며 믿을 만한 예측이 있는 공고를 한 쪽 읽는다.
     *
     * @param query 고를 조건, 순서, 쪽
     * @return 마지막 쪽을 넘으면 공고 없이 전체 건수만 담긴다.
     */
    fun findPage(query: BidForecastNoticePageQuery): BidForecastNoticePageReadModel
}

data class BidForecastNoticePageQuery(
    /** 투찰이 끝났는지 가르는 시각 */
    val now: OffsetDateTime,
    /** null이면 모든 업무 */
    val bidType: BidType?,
    /** null이면 모든 공고에서 찾는다. */
    val keyword: String?,
    /** 공고 목록과 같은 뜻의 조건. 비어 있으면 모든 공고를 본다. */
    val filter: PersonalBidNoticeFilter,
    val sort: BidForecastListSort,
    /** 0부터 센다. */
    val page: Int,
    val size: Int,
)

data class BidForecastNoticePageReadModel(
    val notices: List<Notice>,
    val totalElements: Int,
) {
    data class Notice(
        val bidNoticeId: Long,
        val noticeName: String,
        val bidType: BidType,
        /** 수요기관. 수요기관을 모르면 공고기관이고, 둘 다 모르면 null이다. */
        val agencyName: String?,
        val closesAt: OffsetDateTime,
    )
}
