package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.DUPLICATE_INDUSTRY_CODE
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode.INVALID_FIELD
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
     * 원문 구조 오류는 페이지 실패로, 기본 정보와 관계 오류는 해당 항목의 실패로 나눈다.
     * @param payloadJson 저장된 불변 원문. 외부 메시지는 오류에 복사하지 않는다.
     * @param sameRunNames 같은 회차의 기본 항목으로 만든 유일 코드 이름 사전. 기본 처리에서는 비워 둔다.
     * @return 기본 정보가 유효한 항목과 위치별 오류. 관계 보류 항목도 기본 정보 후보에 포함된다.
     */
    fun parse(
        payloadJson: JsonNode,
        sameRunNames: Map<String, String> = emptyMap(),
    ): NaraIndustryMasterParseResult {
        val response = payloadJson.path(RESPONSE)
        if (!response.isObject) {
            return batchFailure(INVALID_ENVELOPE, RESPONSE, "나라장터 업종 응답 envelope.response가 없습니다.")
        }

        val header = response.path(HEADER)
        if (!header.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$HEADER", "나라장터 업종 응답 header가 없습니다.")
        }

        val resultCode = header.path(RESULT_CODE).textOrNull()
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return batchFailure(
                NARA_RESULT_ERROR,
                "$RESPONSE.$HEADER.$RESULT_CODE",
                "나라장터 업종 응답 resultCode가 정상 코드가 아닙니다.",
            )
        }

        val body = response.path(BODY)
        if (!body.isObject) {
            return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY", "나라장터 업종 응답 body가 없습니다.")
        }

        val items =
            extractItems(body)
                ?: return batchFailure(INVALID_ENVELOPE, "$RESPONSE.$BODY.$ITEMS", "나라장터 업종 응답 items 구조가 올바르지 않습니다.")

        if (resultCode == "03" && (items.isNotEmpty() || body.path("totalCount").asText() != "0")) {
            return batchFailure(INVALID_ENVELOPE, "response.body.totalCount", "데이터 없음 응답과 항목 수가 다릅니다.", items.size)
        }
        return parseItems(items, sameRunNames)
    }

    /** 중복 기본 코드는 모든 위치를 거절한다. 관계는 정상 그룹의 모든 위치와 실패 pair를 함께 보존한다. */
    private fun parseItems(
        items: List<JsonNode>,
        sameRunNames: Map<String, String>,
    ): NaraIndustryMasterParseResult {
        val parsed = mutableListOf<NaraIndustryMasterParsedItem>()
        val failures = mutableListOf<NaraIndustryMasterItemFailure>()
        val duplicateCodes =
            items
                .mapNotNull { it.fieldText(INDUSTRY_CODE)?.trim()?.takeIf(String::isNotEmpty) }
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        items.forEachIndexed { index, item ->
            fun fail(
                code: NaraIndustryMasterParseErrorCode,
                field: String,
            ) {
                failures += NaraIndustryMasterItemFailure(index, "ITEM", code, field)
            }
            if (!item.isObject) {
                fail(ITEM_NOT_OBJECT, "items")
                return@forEachIndexed
            }
            val code = item.fieldText(INDUSTRY_CODE)?.trim()
            val name = item.fieldText(INDUSTRY_NAME)?.trim()
            if (code.isNullOrBlank()) {
                fail(MISSING_INDUSTRY_CODE, INDUSTRY_CODE)
                return@forEachIndexed
            }
            if (name.isNullOrBlank()) {
                fail(MISSING_INDUSTRY_NAME, INDUSTRY_NAME)
                return@forEachIndexed
            }
            if (code in duplicateCodes) {
                fail(DUPLICATE_INDUSTRY_CODE, INDUSTRY_CODE)
                return@forEachIndexed
            }
            // DB 길이 초과도 해당 항목에서 격리해 정상 이웃 항목의 저장을 막지 않는다.
            val invalidField =
                FIELD_LIMITS.entries
                    .firstOrNull { (field, limit) ->
                        val node = item.path(field)
                        !node.isMissingNode &&
                            !node.isNull &&
                            (!node.isString || node.stringValue().length > limit)
                    }?.key
            if (invalidField != null) {
                fail(INVALID_FIELD, invalidField)
                return@forEachIndexed
            }
            val relationNode = item.path(INCLUDED_LICENSE_TEXT)
            val relationTextValid = relationNode.isMissingNode || relationNode.isNull || relationNode.isString
            val text = if (relationTextValid) item.fieldText(INCLUDED_LICENSE_TEXT) else null
            val relation =
                if (relationTextValid) {
                    inclusionRelationParser.parse(text, code, sameRunNames)
                } else {
                    NaraIndustryInclusionRelationParseResult(
                        emptyList(),
                        "관계 필드가 문자열이 아닙니다.",
                        listOf(NaraIndustryRelationFailure(null, INVALID_INCLUDED_LICENSE_RELATION, INCLUDED_LICENSE_TEXT)),
                    )
                }
            failures +=
                relation.failures.map { NaraIndustryMasterItemFailure(index, "RELATION", it.code, it.field, it.groupIndex, it.pair) }
            parsed +=
                item.toParsedItem(index, code, name, text, relation.relations).copy(
                    relationDeferred = !relation.isSuccess,
                    includedLicenseTextValid = relationTextValid,
                    resolvedNameCount = relation.resolvedNameCount,
                    relationObservations = relation.observations,
                )
        }
        return NaraIndustryMasterParseResult(parsed, null, items.size, failures)
    }

    /** 기본 필드를 정규화 후보로 옮긴다. 원천이 명시한 N만 비활성이며, 분류 기본값은 ETC를 사용한다. */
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

    /** 명시 배열과 단일 item 객체만 수락한다. missing/null/빈 object는 정상 0건 근거가 아니다. */
    private fun extractItems(body: JsonNode): List<JsonNode>? {
        val items = body.path(ITEMS)
        if (items.isArray) return items.toList()
        if (!items.isObject) return null
        val item = items.path(ITEM)
        return when {
            item.isArray -> item.toList()
            item.isObject -> listOf(item)
            else -> null
        }
    }

    private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

    private fun JsonNode.textOrNull(): String? =
        when {
            isMissingNode || isNull -> null
            isString -> stringValue()
            else -> null
        }

    /** 나라장터 날짜 표현만 해석한다. 누락·알 수 없는 시각은 추정하지 않고 null로 남긴다. */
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

        private val FIELD_LIMITS =
            mapOf(
                INDUSTRY_CODE to 20,
                INDUSTRY_NAME to 200,
                INDUSTRY_CLASSIFICATION_CODE to 20,
                INDUSTRY_CLASSIFICATION_CODE_ALT to 20,
                INDUSTRY_CLASSIFICATION_NAME to 100,
                INDUSTRY_CLASSIFICATION_NAME_ALT to 100,
                BASE_LAW_NAME to 200,
                BASE_LAW_NAME_ALT to 200,
                BASE_LAW_ARTICLE to 200,
                BASE_LAW_ARTICLE_ALT to 200,
                BASE_LAW_URL to 1000,
            )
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
