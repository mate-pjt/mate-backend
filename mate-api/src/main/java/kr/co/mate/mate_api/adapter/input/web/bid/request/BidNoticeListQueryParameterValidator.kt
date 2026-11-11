package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 목록 API가 알지 못하는 query parameter를 조용히 무시하지 않도록 Web 경계에서 검증한다. */
@Component
class BidNoticeListQueryParameterValidator {
    fun validate(parameterNames: Set<String>) {
        val unsupported = parameterNames - ALLOWED_BID_NOTICE_LIST_PARAMETERS
        if (unsupported.isNotEmpty()) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "지원하지 않는 공고 목록 query parameter입니다. parameters=${unsupported.sorted()}",
            )
        }
    }
}

private val ALLOWED_BID_NOTICE_LIST_PARAMETERS =
    setOf(
        "keyword",
        "view",
        "bidTypes",
        "statuses",
        "progressStates",
        "regionCodes",
        "industryCodes",
        "contractMethods",
        "noticePublishedFrom",
        "noticePublishedTo",
        "bidCloseFrom",
        "bidCloseTo",
        "estimatedPriceMin",
        "estimatedPriceMax",
        "successfulBidAmountMin",
        "successfulBidAmountMax",
        "dateType",
        "dateFrom",
        "dateTo",
        "amountType",
        "amountMin",
        "amountMax",
        "regionOnly",
        "jointContract",
        "page",
        "size",
        "sort",
    )
