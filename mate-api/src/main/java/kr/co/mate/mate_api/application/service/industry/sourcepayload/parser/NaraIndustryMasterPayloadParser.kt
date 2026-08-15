package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.INVALID_INCLUDED_LICENSE_RELATION
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.ITEM_NOT_OBJECT
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.MISSING_INDUSTRY_CODE
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.MISSING_INDUSTRY_NAME
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.NARA_RESULT_ERROR
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 나라장터 업종 및 근거법규서비스 원문 JSON을 업종 마스터 정규화 후보로 파싱한다.
 *
 * 이 parser는 DB 저장을 하지 않고, 원문 JSON 구조와 필수 업종 코드/명을 해석하는 책임만 가진다.
 */
@Component
class NaraIndustryMasterPayloadParser(
    private val inclusionRelationParser: NaraIndustryInclusionRelationParser,
) {
    /**
     * 나라장터 응답 envelope를 확인하고 업종 item 목록을 추출한다.
     */
    fun parse(payloadJson: JsonNode): NaraIndustryMasterParseResult {
        val response = payloadJson.path(RESPONSE)
        if (!response.isObject) {
            return batchFailure(INVALID_ENVELOPE, RESPONSE, "나라장터 업종 응답 envelope.response가 없습니다.")
        }

        val header = response.path(HEADER)
        if (!header.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$HEADER", "나라장터 업종 응답 header가 없습니다.")
        }

        val resultCode = header.path(RESULT_CODE).textOrNull()
        val resultMsg = header.path(RESULT_MSG).textOrNull()
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return batchFailure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 업종 응답 resultCode가 정상 코드가 아닙니다. resultCode=${resultCode ?: "null"}, resultMsg=${resultMsg ?: ""}",
            )
        }

        val body = response.path(BODY)
        if (!body.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 업종 응답 body가 없습니다.")
        }

        val items =
            extractItems(body)
                ?: return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 업종 응답 items 구조가 올바르지 않습니다.")

        return parseItems(items)
    }

    private fun parseItems(items: List<JsonNode>): NaraIndustryMasterParseResult {
        val parsedItems = mutableListOf<NaraIndustryMasterParsedItem>()

        items.forEachIndexed { index, item ->
            if (!item.isObject) {
                return batchFailure(ITEM_NOT_OBJECT, "$ITEMS[$index]", "나라장터 업종 item이 JSON 객체가 아닙니다.", items.size)
            }

            val code = item.fieldText(INDUSTRY_CODE)
            if (code.isNullOrBlank()) {
                return batchFailure(MISSING_INDUSTRY_CODE, INDUSTRY_CODE, "업종 코드 indstrytyCd가 없습니다. itemIndex=$index", items.size)
            }

            val name = item.fieldText(INDUSTRY_NAME)
            if (name.isNullOrBlank()) {
                return batchFailure(MISSING_INDUSTRY_NAME, INDUSTRY_NAME, "업종명 indstrytyNm이 없습니다. itemIndex=$index", items.size)
            }

            val includedLicenseText = item.fieldText(INCLUDED_LICENSE_TEXT)
            val relationResult = inclusionRelationParser.parse(includedLicenseText, code)
            if (!relationResult.isSuccess) {
                return batchFailure(
                    INVALID_INCLUDED_LICENSE_RELATION,
                    INCLUDED_LICENSE_TEXT,
                    "${relationResult.errorMessage} itemIndex=$index",
                    items.size,
                )
            }

            parsedItems += item.toParsedItem(index, code, name, includedLicenseText, relationResult.relations)
        }

        return NaraIndustryMasterParseResult(
            parsedItems = parsedItems,
            batchFailure = null,
            itemCount = parsedItems.size,
        )
    }

    private fun JsonNode.toParsedItem(
        index: Int,
        code: String,
        name: String,
        includedLicenseText: String?,
        inclusionRelations: List<NaraIndustryInclusionRelation>,
    ): NaraIndustryMasterParsedItem =
        NaraIndustryMasterParsedItem(
            itemIndex = index,
            code = code,
            name = name,
            classificationCode = fieldText(INDUSTRY_CLASSIFICATION_CODE) ?: fieldText(INDUSTRY_CLASSIFICATION_CODE_ALT),
            classificationName = fieldText(INDUSTRY_CLASSIFICATION_NAME) ?: fieldText(INDUSTRY_CLASSIFICATION_NAME_ALT),
            baseLawName = fieldText(BASE_LAW_NAME) ?: fieldText(BASE_LAW_NAME_ALT),
            baseLawArticle = fieldText(BASE_LAW_ARTICLE) ?: fieldText(BASE_LAW_ARTICLE_ALT),
            baseLawUrl = fieldText(BASE_LAW_URL),
            relatedRegulation = fieldText(RELATED_REGULATION),
            includedLicenseText = includedLicenseText,
            inclusionRelations = inclusionRelations,
            isActive = fieldText(INDUSTRY_USE_YN)?.equals("N", ignoreCase = true) != true,
            registeredAt = fieldText(INDUSTRY_REGISTERED_AT).toNaraDateTimeOrNull(),
            changedAt = fieldText(INDUSTRY_CHANGED_AT).toNaraDateTimeOrNull(),
            categoryCodes = listOf(DEFAULT_CATEGORY_CODE),
        )

    private fun extractItems(body: JsonNode): List<JsonNode>? {
        val items = body.path(ITEMS)
        if (items.isMissingNode || items.isNull) return emptyList()

        val item = items.path(ITEM)
        if (!item.isMissingNode && !item.isNull) {
            return when {
                item.isArray -> item.toList()
                item.isObject -> listOf(item)
                else -> null
            }
        }

        return when {
            items.isArray -> items.toList()
            items.isObject -> emptyList()
            else -> null
        }
    }

    private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

    private fun JsonNode.textOrNull(): String? =
        when {
            isMissingNode || isNull -> null
            isString -> stringValue()
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun String?.toNaraDateTimeOrNull(): LocalDateTime? {
        if (isNullOrBlank()) return null

        return DATE_TIME_FORMATTERS.firstNotNullOfOrNull { formatter ->
            try {
                LocalDateTime.parse(this, formatter)
            } catch (_: DateTimeParseException) {
                null
            }
        } ?: DATE_FORMATTERS.firstNotNullOfOrNull { formatter ->
            try {
                LocalDate.parse(this, formatter).atStartOfDay()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    private fun batchFailure(
        errorCode: NaraIndustryMasterParseErrorCode,
        errorField: String?,
        errorMessage: String,
        itemCount: Int = 0,
    ): NaraIndustryMasterParseResult =
        NaraIndustryMasterParseResult.batchFailure(
            NaraIndustryMasterBatchFailure(
                errorCode = errorCode,
                errorField = errorField,
                errorMessage = errorMessage,
            ),
            itemCount = itemCount,
        )

    private companion object {
        private const val RESPONSE = "response"
        private const val HEADER = "header"
        private const val BODY = "body"
        private const val ITEMS = "items"
        private const val ITEM = "item"
        private const val RESULT_CODE = "resultCode"
        private const val RESULT_MSG = "resultMsg"
        private const val INDUSTRY_CODE = "indstrytyCd"
        private const val INDUSTRY_NAME = "indstrytyNm"
        private const val INDUSTRY_CLASSIFICATION_CODE = "indstrytyClsfcCd"
        private const val INDUSTRY_CLASSIFICATION_CODE_ALT = "indstrytyClCd"
        private const val INDUSTRY_CLASSIFICATION_NAME = "indstrytyClsfcNm"
        private const val INDUSTRY_CLASSIFICATION_NAME_ALT = "indstrytyClNm"
        private const val BASE_LAW_NAME = "baseLawordNm"
        private const val BASE_LAW_NAME_ALT = "bsisLawNm"
        private const val BASE_LAW_ARTICLE = "baseLawordArtclClauseNm"
        private const val BASE_LAW_ARTICLE_ALT = "bsisLawArtclClauseNm"
        private const val BASE_LAW_URL = "baseLawordUrl"
        private const val RELATED_REGULATION = "rltnRgltCntnts"
        private const val INCLUDED_LICENSE_TEXT = "inclsnLcns"
        private const val INDUSTRY_USE_YN = "indstrytyUseYn"
        private const val INDUSTRY_REGISTERED_AT = "indstrytyRgstDt"
        private const val INDUSTRY_CHANGED_AT = "indstrytyChgDt"
        private const val DEFAULT_CATEGORY_CODE = "ETC"

        private val SUCCESS_RESULT_CODES = setOf("00", "03")
        private val DATE_TIME_FORMATTERS =
            listOf(
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyyMMddHHmmss"),
            )
        private val DATE_FORMATTERS =
            listOf(
                DateTimeFormatter.ofPattern("yyyyMMdd"),
            )
    }
}
