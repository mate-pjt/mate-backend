package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 나라장터 공고 item의 기관 담당자와 공고 URL을 저장 가능한 값으로 검증한다. */
@Component
class NaraBidNoticeListMetadataNormalizer(
    private val detailUrlPolicy: NaraBidNoticeDetailUrlPolicy,
) {
    fun normalize(
        item: JsonNode,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Result {
        val normalized = linkedMapOf<String, String?>()
        OPTIONAL_CONTACT_FIELDS.forEach { field ->
            when (val result = normalizeOptionalString(item.path(field.name), field)) {
                is OptionalStringResult.Success -> normalized[field.name] = result.value
                is OptionalStringResult.Failure ->
                    return Result.Failure(
                        errorCode = NaraBidNoticeListParseErrorCode.INVALID_NOTICE_CONTACT,
                        field = result.field,
                        message = result.message,
                    )
            }
        }

        return when (val noticeUrl = selectNoticeUrl(item, bidNtceNo, bidNtceOrd)) {
            is NoticeUrlResult.Success ->
                Result.Success(
                    noticeAgencyOfficerName = normalized[NOTICE_AGENCY_OFFICER_NAME],
                    noticeAgencyOfficerPhone = normalized[NOTICE_AGENCY_OFFICER_PHONE],
                    noticeAgencyOfficerEmail = normalized[NOTICE_AGENCY_OFFICER_EMAIL],
                    demandAgencyOfficerEmail = normalized[DEMAND_AGENCY_OFFICER_EMAIL],
                    noticeUrl = noticeUrl.value,
                )
            is NoticeUrlResult.Failure ->
                Result.Failure(
                    errorCode = NaraBidNoticeListParseErrorCode.INVALID_NOTICE_URL,
                    field = noticeUrl.field,
                    message = noticeUrl.message,
                )
        }
    }

    private fun normalizeOptionalString(
        node: JsonNode,
        field: OptionalField,
    ): OptionalStringResult {
        if (node.isMissingNode || node.isNull) return OptionalStringResult.Success(null)
        if (!node.isString) return OptionalStringResult.Failure(field.name, "선택 문자열 필드의 타입이 올바르지 않습니다. field=${field.name}")
        val value = node.stringValue().trim()
        if (value.isEmpty()) return OptionalStringResult.Success(null)
        if (value.length > field.maxLength) {
            return OptionalStringResult.Failure(field.name, "선택 문자열 필드가 허용 길이를 초과합니다. field=${field.name}")
        }
        if (value.any(Char::isISOControl)) {
            return OptionalStringResult.Failure(field.name, "선택 문자열 필드에 제어문자를 사용할 수 없습니다. field=${field.name}")
        }
        return OptionalStringResult.Success(value)
    }

    private fun selectNoticeUrl(
        item: JsonNode,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): NoticeUrlResult {
        when (val detailUrl = item.extractOptionalText(DETAIL_URL)) {
            is TextExtractionResult.Failure -> return NoticeUrlResult.Failure(DETAIL_URL, detailUrl.message)
            is TextExtractionResult.Success ->
                if (detailUrl.value != null) {
                    return validateUrl(detailUrl.value, NaraBidNoticeDetailUrlPolicy.Source.DETAIL, bidNtceNo, bidNtceOrd)
                }
        }

        return when (val noticeUrl = item.extractOptionalText(NOTICE_URL)) {
            is TextExtractionResult.Failure -> NoticeUrlResult.Failure(NOTICE_URL, noticeUrl.message)
            is TextExtractionResult.Success ->
                if (noticeUrl.value == null) {
                    NoticeUrlResult.Success(null)
                } else {
                    validateUrl(noticeUrl.value, NaraBidNoticeDetailUrlPolicy.Source.NOTICE, bidNtceNo, bidNtceOrd)
                }
        }
    }

    private fun validateUrl(
        value: String,
        source: NaraBidNoticeDetailUrlPolicy.Source,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): NoticeUrlResult {
        val error = detailUrlPolicy.validate(value, source, bidNtceNo, bidNtceOrd)
        return if (error == null) NoticeUrlResult.Success(value) else NoticeUrlResult.Failure(source.fieldName, error)
    }

    private fun JsonNode.extractOptionalText(field: String): TextExtractionResult {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return TextExtractionResult.Success(null)
        if (!node.isString) return TextExtractionResult.Failure("공고 URL 타입이 올바르지 않습니다. field=$field")
        return TextExtractionResult.Success(node.stringValue().trim().ifEmpty { null })
    }

    sealed interface Result {
        data class Success(
            val noticeAgencyOfficerName: String?,
            val noticeAgencyOfficerPhone: String?,
            val noticeAgencyOfficerEmail: String?,
            val demandAgencyOfficerEmail: String?,
            val noticeUrl: String?,
        ) : Result

        data class Failure(
            val errorCode: NaraBidNoticeListParseErrorCode,
            val field: String,
            val message: String,
        ) : Result
    }

    private sealed interface OptionalStringResult {
        data class Success(
            val value: String?,
        ) : OptionalStringResult

        data class Failure(
            val field: String,
            val message: String,
        ) : OptionalStringResult
    }

    private sealed interface NoticeUrlResult {
        data class Success(
            val value: String?,
        ) : NoticeUrlResult

        data class Failure(
            val field: String,
            val message: String,
        ) : NoticeUrlResult
    }

    private sealed interface TextExtractionResult {
        data class Success(
            val value: String?,
        ) : TextExtractionResult

        data class Failure(
            val message: String,
        ) : TextExtractionResult
    }

    private data class OptionalField(
        val name: String,
        val maxLength: Int,
    )

    private companion object {
        private const val NOTICE_AGENCY_OFFICER_NAME = "ntceInsttOfclNm"
        private const val NOTICE_AGENCY_OFFICER_PHONE = "ntceInsttOfclTelNo"
        private const val NOTICE_AGENCY_OFFICER_EMAIL = "ntceInsttOfclEmailAdrs"
        private const val DEMAND_AGENCY_OFFICER_EMAIL = "dminsttOfclEmailAdrs"
        private const val DETAIL_URL = "bidNtceDtlUrl"
        private const val NOTICE_URL = "bidNtceUrl"
        private const val MAX_OFFICER_NAME_LENGTH = 35
        private const val MAX_OFFICER_PHONE_LENGTH = 25
        private const val MAX_OFFICER_EMAIL_LENGTH = 100
        private val OPTIONAL_CONTACT_FIELDS =
            listOf(
                OptionalField(NOTICE_AGENCY_OFFICER_NAME, MAX_OFFICER_NAME_LENGTH),
                OptionalField(NOTICE_AGENCY_OFFICER_PHONE, MAX_OFFICER_PHONE_LENGTH),
                OptionalField(NOTICE_AGENCY_OFFICER_EMAIL, MAX_OFFICER_EMAIL_LENGTH),
                OptionalField(DEMAND_AGENCY_OFFICER_EMAIL, MAX_OFFICER_EMAIL_LENGTH),
            )
    }
}
