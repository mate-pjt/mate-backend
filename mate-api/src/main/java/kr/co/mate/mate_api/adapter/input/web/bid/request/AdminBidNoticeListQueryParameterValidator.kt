package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 관리자 목록이 지원하지 않는 필터를 조용히 무시하지 않도록 HTTP 경계에서 검증한다. */
@Component
class AdminBidNoticeListQueryParameterValidator {
    fun validate(parameterNames: Set<String>) {
        val unsupported = parameterNames - ALLOWED_ADMIN_BID_NOTICE_LIST_PARAMETERS
        if (unsupported.isNotEmpty()) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "지원하지 않는 관리자 공고 목록 query parameter입니다. parameters=${unsupported.sorted()}",
            )
        }
    }
}

private val ALLOWED_ADMIN_BID_NOTICE_LIST_PARAMETERS =
    setOf(
        "keyword",
        "bidType",
        "status",
        "scheduleStatus",
        "dateType",
        "from",
        "to",
        "industryKeyword",
        "participationRegionKeyword",
        "eligibilityFlag",
        "contractMethod",
        "amountType",
        "minAmount",
        "maxAmount",
        "amountPresence",
        "lowerBoundRateMin",
        "lowerBoundRateMax",
        "baseAmountStatus",
        "aValueStatus",
        "participationRegionStatus",
        "regionMappingStatus",
        "dataQuality",
        "quickFilter",
        "sort",
        "page",
        "size",
    )
