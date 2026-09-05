package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import tools.jackson.databind.JsonNode

/** 나라장터의 재공고 표시와 이전 공고번호를 현재 상태와 분리된 이력 값으로 검증한다. */
internal object NaraBidNoticeReannouncementMetadataNormalizer {
    /**
     * 공식 재공고 여부가 있으면 그 값을 적용하고, 없을 때만 기존 공고 종류의 재공고 표시를 호환 근거로 인정한다.
     *
     * @param reannouncementYnValue 나라장터가 제공한 재공고 여부 JSON 값. 문자열이 아니면 해당 공고만 제외할 오류다.
     * @param noticeKindName 현재 원문의 공고 종류
     * @param previousBidNoticeNoValue 나라장터가 명시한 이전 공고번호 JSON 값. 문자열이 아니면 해당 공고만 제외할 오류다.
     * @return 검증된 재공고 여부와 공백을 제거한 이전 공고번호 또는 해당 공고만 제외할 오류
     */
    fun normalize(
        reannouncementYnValue: JsonNode,
        noticeKindName: String?,
        previousBidNoticeNoValue: JsonNode,
    ): Result {
        val reannouncementYn =
            when (val value = readOptionalString(reannouncementYnValue, REANNOUNCEMENT_YN_FIELD)) {
                is OptionalStringResult.Failure ->
                    return Result.Failure(
                        NaraBidNoticeListParseErrorCode.INVALID_REANNOUNCEMENT_FLAG,
                        value.field,
                        "재공고 여부 reNtceYn이 문자열이 아닙니다.",
                    )
                is OptionalStringResult.Success -> value.value
            }
        val normalizedYn = reannouncementYn?.trim()?.takeIf(String::isNotEmpty)
        if (normalizedYn != null && normalizedYn !in REANNOUNCEMENT_FLAGS) {
            return Result.Failure(
                errorCode = NaraBidNoticeListParseErrorCode.INVALID_REANNOUNCEMENT_FLAG,
                errorField = REANNOUNCEMENT_YN_FIELD,
                errorMessage = "재공고 여부 reNtceYn이 Y 또는 N이 아닙니다.",
            )
        }

        val previousBidNoticeNo =
            when (val value = readOptionalString(previousBidNoticeNoValue, PREVIOUS_BID_NOTICE_NO_FIELD)) {
                is OptionalStringResult.Failure ->
                    return Result.Failure(
                        NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
                        value.field,
                        "이전 공고번호 befBidBbancNo가 문자열이 아닙니다.",
                    )
                is OptionalStringResult.Success -> value.value
            }
        val normalizedPreviousNo = previousBidNoticeNo?.trim()?.takeIf(String::isNotEmpty)
        if (
            normalizedPreviousNo != null &&
            (
                normalizedPreviousNo.length > MAX_BID_NOTICE_NO_LENGTH ||
                    normalizedPreviousNo.any { it.isWhitespace() || it.isISOControl() }
            )
        ) {
            return Result.Failure(
                errorCode = NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
                errorField = PREVIOUS_BID_NOTICE_NO_FIELD,
                errorMessage = "이전 공고번호 befBidBbancNo의 형식이나 길이가 올바르지 않습니다.",
            )
        }

        val isReannouncement =
            when (normalizedYn) {
                YES -> true
                NO -> false
                else -> noticeKindName == REANNOUNCEMENT_NOTICE_KIND
            }
        if (!isReannouncement && normalizedPreviousNo != null) {
            return Result.Failure(
                errorCode = NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
                errorField = PREVIOUS_BID_NOTICE_NO_FIELD,
                errorMessage = "재공고가 아닌 원문에 이전 공고번호 befBidBbancNo가 있습니다.",
            )
        }

        return Result.Success(
            isReannouncement = isReannouncement,
            previousBidNoticeNo = normalizedPreviousNo,
        )
    }

    /** 값이 없으면 미제공으로, 문자열이면 원문 그대로 반환하고 다른 JSON 타입은 필드 타입 오류로 구분한다. */
    private fun readOptionalString(
        value: JsonNode,
        field: String,
    ): OptionalStringResult =
        when {
            value.isMissingNode || value.isNull -> OptionalStringResult.Success(null)
            value.isString -> OptionalStringResult.Success(value.stringValue())
            else -> OptionalStringResult.Failure(field)
        }

    /** 외부 재공고 정보를 저장 가능한 값으로 검증했거나 해당 공고만 제외할 오류로 분류한 결과다. */
    sealed interface Result {
        data class Success(
            val isReannouncement: Boolean,
            val previousBidNoticeNo: String?,
        ) : Result

        data class Failure(
            val errorCode: NaraBidNoticeListParseErrorCode,
            val errorField: String,
            val errorMessage: String,
        ) : Result
    }

    private sealed interface OptionalStringResult {
        data class Success(
            val value: String?,
        ) : OptionalStringResult

        data class Failure(
            val field: String,
        ) : OptionalStringResult
    }

    private const val YES = "Y"
    private const val NO = "N"
    private const val REANNOUNCEMENT_NOTICE_KIND = "재공고"
    private const val REANNOUNCEMENT_YN_FIELD = "reNtceYn"
    private const val PREVIOUS_BID_NOTICE_NO_FIELD = "befBidBbancNo"
    private const val MAX_BID_NOTICE_NO_LENGTH = 20
    private val REANNOUNCEMENT_FLAGS = setOf(YES, NO)
}
