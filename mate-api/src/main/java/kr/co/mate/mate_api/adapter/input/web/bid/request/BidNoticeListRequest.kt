package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

/**
 * `GET /api/v1/bid-notices`의 query parameter 묶음이다.
 *
 * 기존 공고 단위 목록과 분류별 공개 목록이 같은 주소를 사용하며, `view`에 맞지 않는 조건·정렬 조합은 `toQuery()`에서 거절한다.
 * 단일 필드 범위는 Bean Validation으로 먼저 확인한다.
 */
@Schema(description = "입찰공고 목록 조회 조건")
data class BidNoticeListRequest(
    @field:Schema(description = "분류 행으로 조회할 목록 종류. 생략하면 기존 공고 단위 목록을 반환한다.")
    val view: BidNoticeListView? = null,
    @field:Size(max = 100)
    @field:Schema(
        description =
            "공고명, 공고기관, 수요기관, 공고번호 부분 검색어. view=ALL에서 검색하면 아직 마감되지 않은 취소 공고도 " +
                "함께 나오며 status와 progressState가 CANCELLED입니다.",
        example = "환경개선공사",
    )
    val keyword: String? = null,
    val bidTypes: Set<BidType> = emptySet(),
    val statuses: Set<BidNoticeStatus> = emptySet(),
    val progressStates: Set<BidNoticeProgressState> = emptySet(),
    val regionCodes: Set<String> = emptySet(),
    val industryCodes: Set<String> = emptySet(),
    val contractMethods: Set<ContractMethod> = emptySet(),
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val noticePublishedFrom: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val noticePublishedTo: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "투찰 마감일 시작일. KST 날짜 기준", example = "2026-07-01", type = "string", format = "date")
    val bidCloseFrom: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "투찰 마감일 종료일. KST 날짜 기준", example = "2026-07-31", type = "string", format = "date")
    val bidCloseTo: LocalDate? = null,
    @field:Min(0)
    val estimatedPriceMin: Long? = null,
    @field:Min(0)
    val estimatedPriceMax: Long? = null,
    @field:Min(0)
    @field:Schema(description = "RESULT 최종 낙찰금액 하한. 경계 포함")
    val successfulBidAmountMin: Long? = null,
    @field:Min(0)
    @field:Schema(description = "RESULT 최종 낙찰금액 상한. 경계 포함")
    val successfulBidAmountMax: Long? = null,
    val dateType: PersonalBidNoticeDateType? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val dateFrom: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val dateTo: LocalDate? = null,
    val amountType: PersonalBidNoticeAmountType? = null,
    @field:Min(0)
    val amountMin: Long? = null,
    @field:Min(0)
    val amountMax: Long? = null,
    val regionOnly: Boolean = false,
    val jointContract: PersonalBidNoticeJointContract = PersonalBidNoticeJointContract.ALL,
    @field:Min(0)
    @field:Schema(description = "0부터 시작하는 page 번호", example = "0", defaultValue = "0", minimum = "0")
    val page: Int = BidNoticeListQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(100)
    @field:Schema(description = "page 크기. 최대 100", example = "20", defaultValue = "20", minimum = "1", maximum = "100")
    val size: Int = BidNoticeListQuery.DEFAULT_SIZE,
    @field:Schema(
        description =
            "ALL 기본은 나라장터 공고 게시일 최신순(noticePublishedAt,desc)이며 bidCloseAt,asc도 지원합니다. " +
                "CLOSING_SOON은 bidCloseAt,asc, RESULT는 openAt,desc만 지원합니다.",
        example = "noticePublishedAt,desc",
        allowableValues = ["bidCloseAt,asc", "noticePublishedAt,desc", "estimatedPrice,asc", "estimatedPrice,desc", "openAt,desc"],
    )
    val sort: String? = null,
)

/**
 * Web request DTO를 목록 조회 use case query로 바꾼다.
 *
 * Controller가 use case를 호출하기 직전에 사용하며, blank keyword는 검색 조건 없음으로 정규화한다.
 *
 * @return 검증과 정규화를 마친 목록 조회 조건
 * @throws MateException 지원하지 않는 view·조건 조합 또는 잘못된 범위인 경우
 */
fun BidNoticeListRequest.toQuery(): BidNoticeListQuery {
    validate()

    return BidNoticeListQuery(
        view = view,
        keyword = keyword?.trim()?.takeIf { it.isNotEmpty() },
        bidTypes = bidTypes,
        statuses = statuses,
        progressStates = progressStates,
        regionCodes = regionCodes,
        industryCodes = industryCodes,
        contractMethods = contractMethods,
        noticePublishedFrom = noticePublishedFrom,
        noticePublishedTo = noticePublishedTo,
        bidCloseFrom = bidCloseFrom,
        bidCloseTo = bidCloseTo,
        estimatedPriceMin = estimatedPriceMin,
        estimatedPriceMax = estimatedPriceMax,
        successfulBidAmountMin = successfulBidAmountMin,
        successfulBidAmountMax = successfulBidAmountMax,
        dateType = dateType,
        dateFrom = dateFrom,
        dateTo = dateTo,
        amountType = amountType,
        amountMin = amountMin,
        amountMax = amountMax,
        regionOnly = regionOnly,
        jointContract = jointContract,
        page = page,
        size = size,
        sort = parseSort(),
    )
}

/** 목록 종류에 맞는 조건과 날짜·금액 범위를 확인한다. */
private fun BidNoticeListRequest.validate() {
    if (keyword != null && keyword.length > MAX_KEYWORD_LENGTH) {
        invalidInput("keyword는 ${MAX_KEYWORD_LENGTH}자 이하여야 합니다.")
    }
    if (page < 0) {
        invalidInput("page는 0 이상이어야 합니다.")
    }
    if (size !in 1..BidNoticeListQuery.MAX_SIZE) {
        invalidInput("size는 1 이상 ${BidNoticeListQuery.MAX_SIZE} 이하여야 합니다.")
    }
    if (bidCloseFrom != null && bidCloseTo != null && bidCloseFrom.isAfter(bidCloseTo)) {
        invalidInput("bidCloseFrom은 bidCloseTo보다 늦을 수 없습니다.")
    }
    if (noticePublishedFrom != null && noticePublishedTo != null && noticePublishedFrom.isAfter(noticePublishedTo)) {
        invalidInput("noticePublishedFrom은 noticePublishedTo보다 늦을 수 없습니다.")
    }
    if (estimatedPriceMin != null && estimatedPriceMax != null && estimatedPriceMin > estimatedPriceMax) {
        invalidInput("estimatedPriceMin은 estimatedPriceMax보다 클 수 없습니다.")
    }
    if (successfulBidAmountMin != null || successfulBidAmountMax != null) {
        if (view != BidNoticeListView.RESULT) invalidInput("낙찰금액 조건은 RESULT에서만 사용할 수 있습니다.")
        if ((successfulBidAmountMin ?: 0) < 0 || (successfulBidAmountMax ?: 0) < 0) invalidInput("낙찰금액은 0 이상이어야 합니다.")
        if (successfulBidAmountMin != null && successfulBidAmountMax != null && successfulBidAmountMin > successfulBidAmountMax) {
            invalidInput("successfulBidAmountMin은 successfulBidAmountMax보다 클 수 없습니다.")
        }
    }
    if (view == BidNoticeListView.RESULT) {
        if (dateType != null) invalidInput("결과 목록의 기간은 개찰일 기준이므로 dateType을 함께 사용할 수 없습니다.")
    } else if ((dateFrom != null || dateTo != null) && dateType == null) {
        invalidInput("기간을 지정할 때 dateType이 필요합니다.")
    }
    if (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo)) {
        invalidInput("dateFrom은 dateTo보다 늦을 수 없습니다.")
    }
    if (amountMin != null || amountMax != null) {
        if (amountType == null) invalidInput("금액을 지정할 때 amountType이 필요합니다.")
    }
    if (amountMin != null && amountMax != null && amountMin > amountMax) {
        invalidInput("amountMin은 amountMax보다 클 수 없습니다.")
    }
    if (regionOnly && regionCodes.isEmpty()) {
        invalidInput("지역 업체만 선택하려면 지역이 필요합니다.")
    }
    validateViewContract()
    validateCodes("regionCodes", regionCodes, MAX_REGION_CODES)
    validateCodes("industryCodes", industryCodes, MAX_INDUSTRY_CODES)
    if (page.toLong() * size.toLong() > Int.MAX_VALUE) {
        invalidInput("page와 size 조합이 너무 큽니다.")
    }
}

/** 기존 공고 단위와 새 분류 행 단위의 조건을 섞어 의미가 달라지는 요청을 거절한다. */
private fun BidNoticeListRequest.validateViewContract() {
    val hasRowOnlyCondition =
        dateType != null ||
            dateFrom != null ||
            dateTo != null ||
            amountType != null ||
            amountMin != null ||
            amountMax != null ||
            regionOnly ||
            jointContract != PersonalBidNoticeJointContract.ALL
    if (view == null) {
        if (hasRowOnlyCondition) invalidInput("분류 행 조건을 사용하려면 view가 필요합니다.")
        if (parseSort() == BidNoticeListSort.RESULT_OPEN_DESC) {
            invalidInput("openAt,desc 정렬은 RESULT 목록에서만 사용할 수 있습니다.")
        }
        return
    }

    val hasLegacyPolicyCondition =
        statuses.isNotEmpty() ||
            progressStates.isNotEmpty() ||
            noticePublishedFrom != null ||
            noticePublishedTo != null ||
            bidCloseFrom != null ||
            bidCloseTo != null ||
            estimatedPriceMin != null ||
            estimatedPriceMax != null
    if (hasLegacyPolicyCondition) {
        invalidInput("view와 기존 상태·기간·금액 조건을 함께 사용할 수 없습니다.")
    }
    val effectiveSort = parseSort()
    if (view == BidNoticeListView.RESULT && effectiveSort != BidNoticeListSort.RESULT_OPEN_DESC) {
        invalidInput("RESULT는 openAt,desc 정렬만 지원합니다.")
    }
    if (view == BidNoticeListView.ALL &&
        effectiveSort !in setOf(BidNoticeListSort.NOTICE_PUBLISHED_DESC, BidNoticeListSort.BID_CLOSE_ASC)
    ) {
        invalidInput("ALL은 noticePublishedAt,desc 또는 bidCloseAt,asc 정렬만 지원합니다.")
    }
    if (view == BidNoticeListView.CLOSING_SOON && effectiveSort != BidNoticeListSort.BID_CLOSE_ASC) {
        invalidInput("CLOSING_SOON은 bidCloseAt,asc 정렬만 지원합니다.")
    }
}

private fun validateCodes(
    field: String,
    values: Set<String>,
    maxCount: Int,
) {
    if (values.size > maxCount ||
        values.any { value -> value.isBlank() || value.length > MAX_CODE_LENGTH || !value.matches(CODE_PATTERN) }
    ) {
        invalidInput("$field 값이 허용 범위를 벗어났습니다.")
    }
}

private fun BidNoticeListRequest.parseSort(): BidNoticeListSort =
    sort?.let { requestedSort ->
        BidNoticeListSort.entries.firstOrNull { it.parameterValue == requestedSort }
            ?: invalidInput("지원하지 않는 sort입니다. sort=$requestedSort")
    } ?: when (view) {
        BidNoticeListView.ALL -> BidNoticeListSort.NOTICE_PUBLISHED_DESC
        BidNoticeListView.RESULT -> BidNoticeListSort.RESULT_OPEN_DESC
        BidNoticeListView.CLOSING_SOON, null -> BidNoticeListSort.BID_CLOSE_ASC
    }

private fun invalidInput(message: String): Nothing =
    throw MateException(
        GlobalErrorCode.INVALID_INPUT_VALUE,
        message,
    )

private const val MAX_REGION_CODES = 50
private const val MAX_INDUSTRY_CODES = 100
private const val MAX_KEYWORD_LENGTH = 100
private const val MAX_CODE_LENGTH = 20
private val CODE_PATTERN = Regex("[A-Za-z0-9_-]+")
