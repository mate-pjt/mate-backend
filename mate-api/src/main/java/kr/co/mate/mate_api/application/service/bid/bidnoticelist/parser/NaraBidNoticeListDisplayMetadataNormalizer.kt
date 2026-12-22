package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField

/** 공개 공고 화면에 사용할 나라장터 표시 필드를 저장 모델로 정규화한다. */
@Component
class NaraBidNoticeListDisplayMetadataNormalizer {
    /**
     * 표시 필드의 형식을 검사하고 계약방법의 기본값·등급·원문을 분리한다.
     * @param item 나라장터 공고 한 건의 원문 JSON
     * @param bidType 목록 원천의 공사·용역·물품 구분. 물품에는 설명회 필드가 없다
     * @return 필수값과 허용 형식을 만족하면 저장 값, 그렇지 않으면 필드명과 오류코드를 담은 실패
     */
    fun normalize(
        item: JsonNode,
        bidType: BidType = BidType.CONSTRUCTION,
    ): Result {
        val noticeName =
            when (val value = item.requiredText(NOTICE_NAME, MAX_NOTICE_NAME_LENGTH, String::normalizeNaraDisplayText)) {
                is TextResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_NAME)
                is TextResult.Success ->
                    value.value ?: return missingRequiredText(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_NAME, NOTICE_NAME)
            }
        val noticePublishedAt =
            when (val value = item.requiredDateTime(NOTICE_PUBLISHED_AT)) {
                is DateTimeResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_PUBLISHED_AT)
                is DateTimeResult.Success ->
                    value.value
                        ?: return Result.Failure(
                            NaraBidNoticeListParseErrorCode.INVALID_NOTICE_PUBLISHED_AT,
                            NOTICE_PUBLISHED_AT,
                            "필수 공고일시가 없습니다.",
                        )
            }
        val qualificationDeadlineAt =
            when (val value = item.optionalDateTime(QUALIFICATION_DEADLINE_AT)) {
                is DateTimeResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_QUALIFICATION_DEADLINE)
                is DateTimeResult.Success -> value.value
            }
        // 물품 목록에는 이 필드가 없으므로 불필요로 추정하지 않는다.
        val siteObserved = bidType != BidType.GOODS
        val siteAt =
            if (siteObserved) {
                when (val value = item.optionalSiteExplanationDateTime()) {
                    is DateTimeResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_DATE_TIME)
                    is DateTimeResult.Success -> value.value
                }
            } else {
                null
            }
        val siteRequired =
            if (siteObserved) {
                when (val value = item.optionalText(SITE_EXPLANATION_YN, 1)) {
                    is TextResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_OFFICIAL_DISPLAY_METADATA)
                    is TextResult.Success ->
                        when (value.value) {
                            null -> null
                            "Y" -> true
                            "N" -> false
                            else -> return Result.Failure(
                                NaraBidNoticeListParseErrorCode.INVALID_OFFICIAL_DISPLAY_METADATA,
                                SITE_EXPLANATION_YN,
                                "지원하지 않는 공고설명 여부입니다.",
                            )
                        }
                }
            } else {
                null
            }
        // 기존 길이·제어문자 검사를 통과한 문자열에만 계약방법 해석을 적용한다.
        val contractMethodText =
            when (val value = item.requiredText(CONTRACT_METHOD, MAX_CONTRACT_METHOD_LENGTH)) {
                is TextResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD)
                is TextResult.Success -> {
                    val sourceValue =
                        value.value ?: return missingRequiredText(NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD, CONTRACT_METHOD)
                    sourceValue
                }
            }
        // 기본 enum과 정확한 등급 표기만 허용해 미지 표기를 제한경쟁으로 오인하지 않는다.
        val contractMethodGrade =
            LIMITED_GRADE_PATTERN
                .matchEntire(contractMethodText)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        val contractMethod =
            ContractMethod.entries.firstOrNull { it.description == contractMethodText }
                ?: ContractMethod.LIMITED.takeIf { contractMethodGrade != null }
                ?: return Result.Failure(
                    NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD,
                    CONTRACT_METHOD,
                    "지원하지 않는 계약방법입니다. field=$CONTRACT_METHOD",
                )
        val successfulBidMethod =
            when (val value = item.optionalText(SUCCESSFUL_BID_METHOD, MAX_SUCCESSFUL_BID_METHOD_LENGTH)) {
                is TextResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_SUCCESSFUL_BID_METHOD)
                is TextResult.Success -> value.value
            }
        val lowerBoundRate =
            when (val value = item.optionalPercentage(LOWER_BOUND_RATE)) {
                is PercentageResult.Failure -> return value.toFailure(NaraBidNoticeListParseErrorCode.INVALID_LOWER_BOUND_RATE)
                is PercentageResult.Success -> value.value
            }

        return Result.Success(
            siteExplanationAt = siteAt,
            siteExplanationSourceYn = siteRequired,
            siteExplanationObserved = siteObserved,
            noticeName = noticeName,
            noticePublishedAt = noticePublishedAt,
            qualificationRegistrationDeadlineAt = qualificationDeadlineAt,
            contractMethod = contractMethod,
            contractMethodGrade = contractMethodGrade,
            contractMethodRaw = item.path(CONTRACT_METHOD).stringValue(),
            successfulBidMethod = successfulBidMethod,
            lowerBoundRate = lowerBoundRate,
        )
    }

    /** 필수 문자열을 [normalize]로 다듬은 뒤 길이와 제어문자를 검사한다. 기본은 앞뒤 공백만 뗀다. */
    private fun JsonNode.requiredText(
        field: String,
        maxLength: Int,
        normalize: (String) -> String = String::trim,
    ): TextResult {
        val node = path(field)
        if (node.isMissingNode || node.isNull || !node.isString) {
            return TextResult.Failure(field, "필수 문자열 필드가 없거나 타입이 올바르지 않습니다. field=$field")
        }
        val value = normalize(node.stringValue())
        if (value.isEmpty() || value.length > maxLength || value.any(Char::isISOControl)) {
            return TextResult.Failure(field, "필수 문자열 필드가 허용 범위를 벗어났습니다. field=$field")
        }
        return TextResult.Success(value)
    }

    private fun JsonNode.optionalText(
        field: String,
        maxLength: Int,
    ): TextResult {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return TextResult.Success(null)
        if (!node.isString) return TextResult.Failure(field, "선택 문자열 필드의 타입이 올바르지 않습니다. field=$field")
        val value = node.stringValue().trim().ifEmpty { return TextResult.Success(null) }
        if (value.length > maxLength || value.any(Char::isISOControl)) {
            return TextResult.Failure(field, "선택 문자열 필드가 허용 범위를 벗어났습니다. field=$field")
        }
        return TextResult.Success(value)
    }

    private fun JsonNode.requiredDateTime(field: String): DateTimeResult {
        val text =
            when (val value = requiredText(field, MAX_DATE_TIME_LENGTH)) {
                is TextResult.Failure -> return DateTimeResult.Failure(value.field, value.message)
                is TextResult.Success -> value.value ?: return DateTimeResult.Failure(field, "필수 시각이 없습니다. field=$field")
            }
        return text.toDateTime(field)
    }

    private fun JsonNode.optionalDateTime(field: String): DateTimeResult {
        val text =
            when (val value = optionalText(field, MAX_DATE_TIME_LENGTH)) {
                is TextResult.Failure -> return DateTimeResult.Failure(value.field, value.message)
                is TextResult.Success -> value.value ?: return DateTimeResult.Success(null)
            }
        return text.toDateTime(field)
    }

    /** 공사·용역 설명회 일시는 KST의 분 또는 초 단위 형식만 허용한다. */
    private fun JsonNode.optionalSiteExplanationDateTime(): DateTimeResult {
        val text =
            when (val value = optionalText(SITE_EXPLANATION_AT, MAX_DATE_TIME_LENGTH)) {
                is TextResult.Failure -> return DateTimeResult.Failure(value.field, value.message)
                is TextResult.Success -> value.value ?: return DateTimeResult.Success(null)
            }
        return try {
            DateTimeResult.Success(LocalDateTime.parse(text, SITE_DATE_TIME_FORMATTER).atZone(NARA_ZONE).toOffsetDateTime())
        } catch (_: DateTimeParseException) {
            DateTimeResult.Failure(SITE_EXPLANATION_AT, "설명회 날짜시간 형식이 올바르지 않습니다.")
        }
    }

    private fun JsonNode.optionalPercentage(field: String): PercentageResult {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return PercentageResult.Success(null)
        if (!node.isString && !node.isNumber) {
            return PercentageResult.Failure(field, "선택 비율 필드의 타입이 올바르지 않습니다. field=$field")
        }
        val text = if (node.isString) node.stringValue().trim() else node.numberValue().toString()
        if (text.isEmpty()) return PercentageResult.Success(null)
        val value =
            text.toBigDecimalOrNull()
                ?: return PercentageResult.Failure(field, "선택 비율 필드의 숫자 형식이 올바르지 않습니다. field=$field")
        if (value < BigDecimal.ZERO || value > ONE_HUNDRED || value.stripTrailingZeros().scale() > MAX_RATE_SCALE) {
            return PercentageResult.Failure(field, "선택 비율 필드가 허용 범위를 벗어났습니다. field=$field")
        }
        return PercentageResult.Success(value)
    }

    private fun String.toDateTime(field: String): DateTimeResult =
        try {
            DateTimeResult.Success(LocalDateTime.parse(this, DATE_TIME_FORMATTER).atZone(NARA_ZONE).toOffsetDateTime())
        } catch (_: DateTimeParseException) {
            DateTimeResult.Failure(field, "날짜시간 형식이 올바르지 않습니다. field=$field")
        }

    sealed interface Result {
        /** 검증된 표시 값. 계약방법 원문은 trim 이전 값이며 등급이 없는 표기는 grade가 null이다. */
        data class Success(
            val noticeName: String,
            val noticePublishedAt: OffsetDateTime,
            val qualificationRegistrationDeadlineAt: OffsetDateTime?,
            val contractMethod: ContractMethod,
            val successfulBidMethod: String?,
            val lowerBoundRate: BigDecimal?,
            val contractMethodGrade: Int? = null,
            val contractMethodRaw: String? = null,
            val siteExplanationAt: OffsetDateTime? = null,
            val siteExplanationSourceYn: Boolean? = null,
            val siteExplanationObserved: Boolean = false,
        ) : Result

        data class Failure(
            val errorCode: NaraBidNoticeListParseErrorCode,
            val field: String,
            val message: String,
        ) : Result
    }

    private sealed interface TextResult {
        data class Success(
            val value: String?,
        ) : TextResult

        data class Failure(
            val field: String,
            val message: String,
        ) : TextResult
    }

    private sealed interface DateTimeResult {
        data class Success(
            val value: OffsetDateTime?,
        ) : DateTimeResult

        data class Failure(
            val field: String,
            val message: String,
        ) : DateTimeResult
    }

    private sealed interface PercentageResult {
        data class Success(
            val value: BigDecimal?,
        ) : PercentageResult

        data class Failure(
            val field: String,
            val message: String,
        ) : PercentageResult
    }

    private fun TextResult.Failure.toFailure(errorCode: NaraBidNoticeListParseErrorCode) = Result.Failure(errorCode, field, message)

    private fun DateTimeResult.Failure.toFailure(errorCode: NaraBidNoticeListParseErrorCode) = Result.Failure(errorCode, field, message)

    private fun PercentageResult.Failure.toFailure(errorCode: NaraBidNoticeListParseErrorCode) = Result.Failure(errorCode, field, message)

    private fun missingRequiredText(
        errorCode: NaraBidNoticeListParseErrorCode,
        field: String,
    ) = Result.Failure(
        errorCode,
        field,
        "필수 문자열 필드가 없습니다. field=$field",
    )

    private companion object {
        private const val SITE_EXPLANATION_AT = "dcmtgOprtnDt"
        private const val SITE_EXPLANATION_YN = "ntceDscrptYn"
        private const val NOTICE_NAME = "bidNtceNm"
        private const val NOTICE_PUBLISHED_AT = "bidNtceDt"
        private const val QUALIFICATION_DEADLINE_AT = "bidQlfctRgstDt"
        private const val CONTRACT_METHOD = "cntrctCnclsMthdNm"
        private const val SUCCESSFUL_BID_METHOD = "sucsfbidMthdNm"
        private const val LOWER_BOUND_RATE = "sucsfbidLwltRate"
        private const val MAX_NOTICE_NAME_LENGTH = 500
        private const val MAX_CONTRACT_METHOD_LENGTH = 30
        private val LIMITED_GRADE_PATTERN = Regex("제한경쟁\\(([1-7])등급\\)")
        private const val MAX_SUCCESSFUL_BID_METHOD_LENGTH = 100
        private const val MAX_DATE_TIME_LENGTH = 19
        private const val MAX_RATE_SCALE = 3
        private val ONE_HUNDRED = BigDecimal("100")
        private val DATE_TIME_FORMATTER =
            DateTimeFormatterBuilder()
                .appendPattern("yyyy-MM-dd HH:mm")
                .optionalStart()
                .appendPattern(":ss")
                .optionalEnd()
                .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
                .toFormatter()
        private val SITE_DATE_TIME_FORMATTER =
            DateTimeFormatterBuilder()
                .appendPattern("uuuu-MM-dd HH:mm")
                .optionalStart()
                .appendPattern(":ss")
                .optionalEnd()
                .toFormatter()
                .withResolverStyle(ResolverStyle.STRICT)
        private val NARA_ZONE = ZoneId.of("Asia/Seoul")
    }
}
