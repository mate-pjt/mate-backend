package kr.co.mate.mate_api.application.port.input.bid.notice.query

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import java.time.LocalDate

/**
 * 공고 목록 조회 use case 입력이다.
 *
 * Web request DTO에서 검증과 정규화를 거친 뒤 service로 전달되며, `view`가 없으면 기존 공고 단위 조회 계약을 유지한다.
 */
data class BidNoticeListQuery(
    val view: BidNoticeListView? = null,
    val keyword: String? = null,
    val bidTypes: Set<BidType> = emptySet(),
    val statuses: Set<BidNoticeStatus> = emptySet(),
    val progressStates: Set<BidNoticeProgressState> = emptySet(),
    val regionCodes: Set<String> = emptySet(),
    val industryCodes: Set<String> = emptySet(),
    val contractMethods: Set<ContractMethod> = emptySet(),
    val noticePublishedFrom: LocalDate? = null,
    val noticePublishedTo: LocalDate? = null,
    val bidCloseFrom: LocalDate? = null,
    val bidCloseTo: LocalDate? = null,
    val estimatedPriceMin: Long? = null,
    val estimatedPriceMax: Long? = null,
    val successfulBidAmountMin: Long? = null,
    val successfulBidAmountMax: Long? = null,
    val dateType: PersonalBidNoticeDateType? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val amountType: PersonalBidNoticeAmountType? = null,
    val amountMin: Long? = null,
    val amountMax: Long? = null,
    val regionOnly: Boolean = false,
    val jointContract: PersonalBidNoticeJointContract = PersonalBidNoticeJointContract.ALL,
    val page: Int = DEFAULT_PAGE,
    val size: Int = DEFAULT_SIZE,
    val sort: BidNoticeListSort = BidNoticeListSort.BID_CLOSE_ASC,
) {
    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}

/** 분류 행 기준으로 조회할 진행 중 공고 목록 종류다. */
enum class BidNoticeListView {
    ALL,
    CLOSING_SOON,
    RESULT,
}

/**
 * 목록 조회에서 지원하는 정렬 옵션이다.
 *
 * Q2는 투찰 마감일 오름차순만 열어 두고, 이후 정렬 옵션은 enum entry를 추가해 확장한다.
 */
enum class BidNoticeListSort(
    val parameterValue: String,
) {
    BID_CLOSE_ASC("bidCloseAt,asc"),
    NOTICE_PUBLISHED_DESC("noticePublishedAt,desc"),
    ESTIMATED_PRICE_ASC("estimatedPrice,asc"),
    ESTIMATED_PRICE_DESC("estimatedPrice,desc"),
    RESULT_OPEN_DESC("openAt,desc"),
}
