package kr.co.mate.mate_api.application.service.bid.baseamount.parser

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentCandidate
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentValue
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** 나라장터 기초금액과 A 전용 응답을 DB와 무관한 정규화 중간 값으로 파싱한다. */
@Component
class NaraBidNoticeBaseAmountPayloadParser(
    private val clock: Clock,
) {
    /** 원문 envelope와 item을 업무 유형별 identity 및 공식 값 snapshot으로 변환한다. */
    fun parse(
        payloadJson: JsonNode,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        businessType: BidType,
        requestScope: BidNoticeBaseAmountRequestScope,
        requestedBidNtceNo: String?,
        requestedBidNtceOrd: String?,
        fetchedAt: OffsetDateTime,
        definitions: List<BidNoticeAValueComponentDefinitionResult>,
    ): NaraBidNoticeBaseAmountParseResult {
        val extracted = extractItems(payloadJson)
        extracted.failure?.let {
            return NaraBidNoticeBaseAmountParseResult(emptyList(), emptyList(), emptyList(), 0, it, null)
        }

        val items = mutableListOf<BidNoticeBaseAmountNormalizeItem>()
        val failures = mutableListOf<BidNoticeBaseAmountNormalizeFailure>()
        val candidates = mutableListOf<BidNoticeAValueComponentCandidate>()
        var excluded = 0

        extracted.items.forEachIndexed { index, item ->
            val bidNtceNo = item.fieldText(BID_NTCE_NO)
            val bidNtceOrd = item.fieldText(BID_NTCE_ORD)
            val scopeDecision = scopeDecision(requestScope, requestedBidNtceNo, requestedBidNtceOrd, bidNtceNo, bidNtceOrd)
            when (scopeDecision) {
                ScopeDecision.EXCLUDED -> {
                    excluded += 1
                    return@forEachIndexed
                }

                ScopeDecision.DIFFERENT_NOTICE -> {
                    failures +=
                        failure(
                            index,
                            bidNtceNo,
                            bidNtceOrd,
                            "UNEXPECTED_BID_NOTICE_NO",
                            BID_NTCE_NO,
                            "단건 기초금액 응답의 공고번호가 요청과 다릅니다.",
                            item,
                        )
                    return@forEachIndexed
                }

                ScopeDecision.INVALID_KEY -> {
                    failures +=
                        failure(
                            index,
                            bidNtceNo,
                            bidNtceOrd,
                            "INVALID_BID_NOTICE_KEY",
                            null,
                            "기초금액 응답의 공고번호 또는 공고차수를 읽을 수 없습니다.",
                            item,
                        )
                    return@forEachIndexed
                }

                ScopeDecision.MATCHED -> Unit
            }

            if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && item.hasBlankBaseAmount()) {
                excluded += 1
                return@forEachIndexed
            }

            try {
                val parsed =
                    parseItem(
                        index = index,
                        item = item,
                        bidNtceNo = requireNotNull(bidNtceNo),
                        bidNtceOrd = requireNotNull(bidNtceOrd),
                        sourceOperation = sourceOperation,
                        businessType = businessType,
                        fetchedAt = fetchedAt,
                        definitions = definitions,
                    )
                items += parsed.item
                candidates += parsed.candidates
            } catch (exception: ItemParseException) {
                failures +=
                    failure(
                        index,
                        bidNtceNo,
                        bidNtceOrd,
                        exception.errorCode,
                        exception.errorField,
                        exception.message ?: "기초금액 item을 해석할 수 없습니다.",
                        item,
                    )
            }
        }

        return NaraBidNoticeBaseAmountParseResult(
            items = items,
            failures = failures,
            candidates = candidates.distinctBy { it.sourceAmountField },
            excludedItemCount = excluded,
            batchFailure = null,
            envelope = extracted.envelope,
        )
    }

    /** 공사는 기초금액과 A 계약을 함께 해석하고 물품·용역은 분류별 공식 값만 준비한다. */
    private fun parseItem(
        index: Int,
        item: JsonNode,
        bidNtceNo: String,
        bidNtceOrd: String,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        businessType: BidType,
        fetchedAt: OffsetDateTime,
        definitions: List<BidNoticeAValueComponentDefinitionResult>,
    ): ParsedItemWithCandidates {
        if (!item.isObject) invalid("ITEM_NOT_OBJECT", null, "기초금액 item이 JSON 객체가 아닙니다.")
        val identity = resolveIdentity(sourceOperation, businessType, item.fieldText(BID_CLASSIFICATION_NO))

        val sourceAt =
            when (sourceOperation) {
                BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ->
                    item.requiredDateTime(SOURCE_INPUT_AT)

                BidNoticeBaseAmountSourceOperation.A_VALUE -> fetchedAt
            }
        val activeDefinitions =
            if (businessType == BidType.CONSTRUCTION) {
                definitions.filter { definition ->
                    (definition.effectiveFrom == null || !sourceAt.isBefore(definition.effectiveFrom)) &&
                        (definition.effectiveTo == null || sourceAt.isBefore(definition.effectiveTo))
                }
            } else {
                emptyList()
            }
        val aSnapshot =
            if (businessType == BidType.CONSTRUCTION) {
                parseAValueSnapshot(item, sourceOperation, sourceAt, activeDefinitions)
            } else {
                null
            }
        val baseSnapshot =
            if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
                parseBaseAmountSnapshot(item, sourceAt)
            } else {
                null
            }

        val candidates =
            if (businessType == BidType.CONSTRUCTION) {
                val knownFields =
                    KNOWN_ITEM_FIELDS +
                        definitions.flatMap { listOfNotNull(it.sourceAmountField, it.sourceFlagField) }.toSet()
                item
                    .properties()
                    .map { it.key }
                    .filterNot { it in knownFields }
                    .map {
                        BidNoticeAValueComponentCandidate(
                            sourceAmountField = it,
                            itemIndex = index,
                            firstSeenAt = fetchedAt,
                        )
                    }.toList()
            } else {
                emptyList()
            }

        return ParsedItemWithCandidates(
            item =
                BidNoticeBaseAmountNormalizeItem(
                    itemIndex = index,
                    bidNtceNo = bidNtceNo,
                    bidNtceOrd = bidNtceOrd,
                    identity = identity,
                    baseAmountSnapshot = baseSnapshot,
                    aValueSnapshot = aSnapshot,
                    rawItemJson = item,
                ),
            candidates = candidates,
        )
    }

    private fun parseBaseAmountSnapshot(
        item: JsonNode,
        sourceAt: OffsetDateTime,
    ): BidNoticeBaseAmountSnapshot =
        BidNoticeBaseAmountSnapshot(
            sourceInputAt = sourceAt,
            baseAmount = item.requiredBaseAmount(),
            evaluationBaseAmount = item.optionalNonNegativeLong(EVALUATION_BASE_AMOUNT),
            pureConstructionCost = item.optionalNonNegativeLong(PURE_CONSTRUCTION_COST),
            availableAmount = item.optionalNonNegativeLong(AVAILABLE_AMOUNT),
            baseAmountOpenedAt = item.optionalDateTime(BASE_AMOUNT_OPENED_AT),
            reservePriceRangeBeginRate = item.optionalDecimal(RESERVE_RANGE_BEGIN_RATE),
            reservePriceRangeEndRate = item.optionalDecimal(RESERVE_RANGE_END_RATE),
            difficultyCoefficient = item.optionalDecimal(DIFFICULTY_COEFFICIENT),
            otherGeneralExpenseBaseRate = item.optionalDecimal(OTHER_GENERAL_EXPENSE_RATE),
            generalManagementBaseRate = item.optionalDecimal(GENERAL_MANAGEMENT_RATE),
            profitBaseRate = item.optionalDecimal(PROFIT_RATE),
            laborCostBaseRate = item.optionalDecimal(LABOR_COST_RATE),
            environmentConservationCost = item.optionalNonNegativeLong(ENVIRONMENT_COST),
            subcontractPaymentGuaranteeFee = item.optionalNonNegativeLong(SUBCONTRACT_GUARANTEE_FEE),
            remark1 = item.fieldText(REMARK1).normalizeBlank(),
            remark2 = item.fieldText(REMARK2).normalizeBlank(),
        )

    /** 업무 유형과 원천 분류번호를 NOTICE 또는 canonical CLASSIFICATION identity로 확정한다. */
    private fun resolveIdentity(
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        businessType: BidType,
        rawClassificationNo: String?,
    ): BidNoticeBaseAmountIdentity {
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE) {
            if (businessType != BidType.CONSTRUCTION) {
                invalid("UNSUPPORTED_A_VALUE_BUSINESS_TYPE", null, "A_VALUE는 공사 공고만 처리할 수 있습니다.")
            }
            return BidNoticeBaseAmountIdentity.notice()
        }
        return when (businessType) {
            BidType.CONSTRUCTION -> {
                if (rawClassificationNo?.trim() != "0") {
                    invalid(
                        "UNSUPPORTED_BID_CLASSIFICATION_NO",
                        BID_CLASSIFICATION_NO,
                        "공사 입찰분류번호 bidClsfcNo는 0이어야 합니다. value=${rawClassificationNo ?: "null"}",
                    )
                }
                BidNoticeBaseAmountIdentity.notice()
            }

            BidType.GOODS,
            BidType.SERVICE,
            -> BidNoticeBaseAmountIdentity.classification(canonicalClassificationNo(rawClassificationNo))
        }
    }

    /** 물품·용역 분류번호를 선행 0 없는 ASCII 10진 문자열 (모든 자리가 0이면 0)로 정규화한다. */
    private fun canonicalClassificationNo(rawValue: String?): String {
        val value = rawValue?.trim()
        if (value.isNullOrEmpty() || !value.all { it in '0'..'9' }) {
            invalid("INVALID_BID_CLASSIFICATION_NO", BID_CLASSIFICATION_NO, "입찰분류번호는 0 이상의 10진 정수여야 합니다.")
        }
        val canonical = value.trimStart('0').ifEmpty { "0" }
        if (canonical.length > MAX_CLASSIFICATION_LENGTH) {
            invalid("INVALID_BID_CLASSIFICATION_NO", BID_CLASSIFICATION_NO, "입찰분류번호는 허용 범위의 0 이상 정수여야 합니다.")
        }
        return canonical
    }

    private fun parseAValueSnapshot(
        item: JsonNode,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceAt: OffsetDateTime,
        definitions: List<BidNoticeAValueComponentDefinitionResult>,
    ): BidNoticeAValueSnapshot? {
        val applicability =
            when (sourceOperation) {
                BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ->
                    when (item.fieldText(A_APPLICABLE)?.trim()?.uppercase()) {
                        "Y" -> true
                        "N" -> false
                        else -> null
                    }

                BidNoticeBaseAmountSourceOperation.A_VALUE -> null
            }
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && applicability == null) {
            return BidNoticeAValueSnapshot(
                sourceAt = sourceAt,
                openedAt = null,
                isApplicable = null,
                fingerprint = fingerprint("applicable=UNKNOWN"),
                expectedDefinitionIds = emptySet(),
                components = emptyList(),
                isComplete = false,
            )
        }
        if (applicability == false) {
            return BidNoticeAValueSnapshot(
                sourceAt = sourceAt,
                openedAt = null,
                isApplicable = false,
                fingerprint = fingerprint("applicable=N"),
                expectedDefinitionIds = emptySet(),
                components = emptyList(),
                isComplete = true,
            )
        }

        val components = mutableListOf<BidNoticeAValueComponentValue>()
        var complete = true
        definitions.forEach { definition ->
            val amountText = item.fieldText(definition.sourceAmountField).normalizeBlank()
            val flag = definition.sourceFlagField?.let { item.fieldText(it).normalizeBlank()?.uppercase() }
            when (definition.inclusionMode) {
                INCLUSION_ALWAYS -> {
                    val amount = amountText.toNonNegativeLongOrNull()
                    if (amount == null) {
                        complete = false
                    } else {
                        components += BidNoticeAValueComponentValue(definition.id, amount, true, null)
                    }
                }

                INCLUSION_FLAG -> {
                    when (flag) {
                        "Y" -> {
                            val amount = amountText.toNonNegativeLongOrNull()
                            if (amount == null) {
                                complete = false
                            } else {
                                components += BidNoticeAValueComponentValue(definition.id, amount, true, flag)
                            }
                        }

                        "N" ->
                            components +=
                                BidNoticeAValueComponentValue(
                                    definitionId = definition.id,
                                    amount = amountText.toNonNegativeLongOrNull(),
                                    included = false,
                                    sourceFlagValue = flag,
                                )

                        else -> complete = false
                    }
                }

                else -> complete = false
            }
        }

        val canonical =
            buildString {
                append("applicable=").append(applicability)
                definitions.sortedBy { it.id }.forEach { definition ->
                    append('|').append(definition.sourceAmountField).append('=')
                    append(item.fieldText(definition.sourceAmountField).normalizeBlank())
                    definition.sourceFlagField?.let { append('|').append(it).append('=').append(item.fieldText(it).normalizeBlank()) }
                }
            }
        return BidNoticeAValueSnapshot(
            sourceAt = sourceAt,
            openedAt =
                if (sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE) {
                    item.optionalDateTime(A_VALUE_OPENED_AT)
                } else {
                    null
                },
            isApplicable = applicability,
            fingerprint = fingerprint(canonical),
            expectedDefinitionIds = definitions.map { it.id }.toSet(),
            components = components,
            isComplete = complete,
        )
    }

    /** envelope와 item 배열을 함께 읽어 complete 판정에 필요한 원문 pagination을 보존한다. */
    private fun extractItems(payloadJson: JsonNode): ExtractedItems {
        val response = payloadJson.path(RESPONSE)
        val header = response.path(HEADER)
        val resultCode = header.path(RESULT_CODE).textOrNull()
        if (!response.isObject || !header.isObject) {
            return ExtractedItems(failure = batchFailure("INVALID_ENVELOPE", RESPONSE, "나라장터 응답 envelope가 없습니다."))
        }
        if (resultCode !in SUCCESS_RESULT_CODES) {
            return ExtractedItems(
                failure =
                    batchFailure(
                        "NARA_RESULT_ERROR",
                        "$RESPONSE.$HEADER.$RESULT_CODE",
                        "나라장터 응답 resultCode가 정상 코드가 아닙니다. resultCode=${resultCode ?: "null"}",
                    ),
            )
        }
        val body = response.path(BODY)
        if (!body.isObject) {
            return ExtractedItems(failure = batchFailure("INVALID_ENVELOPE", "$RESPONSE.$BODY", "나라장터 응답 body가 없습니다."))
        }
        val envelope = body.toEnvelope(resultCode)
        val items = body.path(ITEMS)
        if (items.isMissingNode || items.isNull) return ExtractedItems(emptyList(), envelope = envelope)
        val item = items.path(ITEM)
        val extracted =
            when {
                item.isArray -> item.toList()
                item.isObject -> listOf(item)
                !item.isMissingNode && !item.isNull -> null
                items.isArray -> items.toList()
                items.isObject -> emptyList()
                else -> null
            }
        return if (extracted == null) {
            ExtractedItems(failure = batchFailure("INVALID_ENVELOPE", "$RESPONSE.$BODY.$ITEMS", "나라장터 응답 items 구조가 올바르지 않습니다."))
        } else {
            ExtractedItems(extracted, envelope = envelope)
        }
    }

    /** pagination 필드는 정수 원문만 허용하고 누락·타입 오류를 fallback 없이 표시한다. */
    private fun JsonNode.toEnvelope(resultCode: String?): NaraBidNoticeBaseAmountEnvelope {
        val pageNo = strictInt(PAGE_NO)
        val numOfRows = strictInt(NUM_OF_ROWS)
        val totalCount = strictInt(TOTAL_COUNT)
        return NaraBidNoticeBaseAmountEnvelope(
            pageNo = pageNo,
            numOfRows = numOfRows,
            totalCount = totalCount,
            paginationValid = pageNo != null && numOfRows != null && totalCount != null,
            explicitNoData = resultCode == NO_DATA_RESULT_CODE,
        )
    }

    /** 원천 pagination 값을 fallback 없이 0 이상의 정수로 읽는다. */
    private fun JsonNode.strictInt(field: String): Int? {
        val node = path(field)
        val text =
            when {
                node.isIntegralNumber -> node.numberValue().toString()
                node.isString -> node.stringValue().trim()
                else -> return null
            }
        return text.toIntOrNull()?.takeIf { it >= 0 }
    }

    private fun scopeDecision(
        requestScope: BidNoticeBaseAmountRequestScope,
        requestedBidNtceNo: String?,
        requestedBidNtceOrd: String?,
        bidNtceNo: String?,
        bidNtceOrd: String?,
    ): ScopeDecision {
        if (bidNtceNo.isNullOrBlank() || bidNtceOrd.isNullOrBlank()) return ScopeDecision.INVALID_KEY
        if (requestScope == BidNoticeBaseAmountRequestScope.WINDOW) return ScopeDecision.MATCHED
        if (bidNtceNo != requestedBidNtceNo) return ScopeDecision.DIFFERENT_NOTICE
        if (bidNtceOrd != requestedBidNtceOrd) return ScopeDecision.EXCLUDED
        return ScopeDecision.MATCHED
    }

    /**
     * 나라장터는 기초금액을 아직 등록하지 않은 공고도 기초금액 칸을 빈 문자열로 둔 행으로 돌려준다.
     * 이 행을 실패로 남기면 같은 공고가 재확인마다 다시 실패하므로, 값이 없다는 관찰로 보고 제외로 센다.
     * 필드 자체가 없으면 응답 형식이 바뀐 것일 수 있어 기존처럼 실패로 남긴다.
     */
    private fun JsonNode.hasBlankBaseAmount(): Boolean {
        val node = path(BASE_AMOUNT)
        return node.isString && node.stringValue().isBlank()
    }

    /**
     * 기초금액(bssamt)을 0 이상의 숫자로 읽는다. 단가계약 물품·용역은 1578.86처럼 소수 기초금액을 주므로
     * 다른 금액 칸과 달리 소수를 받는다. 저장 칸 제약과 같이 소수 넷째 자리까지만 받고, 그보다 긴 값은
     * 반올림해 다른 금액으로 저장하지 않도록 실패로 남긴다. 정수부는 기존 정수 칸과 같은 범위(Long)로 제한한다.
     * 문자열의 지수 표기(1E3)나 음수, 숫자가 아닌 값도 실패다. 끝자리 0은 떼어 1000.00과 1000을 같은 값으로 저장한다.
     * 따옴표 없는 JSON 숫자는 문자열로 바꾸면 1.0E-4 같은 지수 표기가 되므로 숫자 값 그대로 같은 자릿수·범위 검사를 한다.
     */
    private fun JsonNode.requiredBaseAmount(): BigDecimal {
        val node = path(BASE_AMOUNT)
        val parsed =
            if (node.isNumber) {
                node.decimalValueOrNull()
            } else {
                fieldText(BASE_AMOUNT)
                    .normalizeBlank()
                    ?.replace(",", "")
                    ?.takeIf { BASE_AMOUNT_PATTERN.matches(it) }
                    ?.toBigDecimal()
            }
        val value =
            parsed
                ?.takeIf { it.signum() >= 0 }
                ?.stripTrailingZeros()
                // 1E1000000처럼 지수가 큰 숫자를 펼치기 전에 정수부 자릿수가 Long 범위를 넘으면 바로 실패시킨다.
                ?.takeIf { it.precision() - it.scale() <= MAX_BASE_AMOUNT_INTEGER_DIGITS }
                ?.let { if (it.scale() < 0) it.setScale(0) else it }
                ?.takeIf { it.scale() <= MAX_BASE_AMOUNT_SCALE && it <= MAX_BASE_AMOUNT }
        return value
            ?: invalid("INVALID_AMOUNT", BASE_AMOUNT, "$BASE_AMOUNT 값은 소수 넷째 자리까지의 0 이상 숫자여야 합니다.")
    }

    private fun JsonNode.optionalNonNegativeLong(field: String): Long? {
        val value = fieldText(field).normalizeBlank() ?: return null
        return value.toNonNegativeLongOrNull()
            ?: invalid("INVALID_AMOUNT", field, "$field 값은 0 이상의 정수여야 합니다.")
    }

    private fun JsonNode.optionalDecimal(field: String): BigDecimal? {
        val value = fieldText(field).normalizeBlank() ?: return null
        return value.replace(",", "").toBigDecimalOrNull()?.stripTrailingZeros()
            ?: invalid("INVALID_DECIMAL", field, "$field 값은 숫자여야 합니다.")
    }

    private fun JsonNode.requiredDateTime(field: String): OffsetDateTime =
        optionalDateTime(field) ?: invalid("INVALID_DATE_TIME", field, "$field 값은 필수 시각입니다.")

    private fun JsonNode.optionalDateTime(field: String): OffsetDateTime? {
        val value = fieldText(field).normalizeBlank() ?: return null
        return parseDateTime(value)
            ?: invalid("INVALID_DATE_TIME", field, "$field 값을 시각으로 해석할 수 없습니다.")
    }

    private fun parseDateTime(value: String): OffsetDateTime? {
        try {
            return OffsetDateTime.parse(value)
        } catch (_: DateTimeParseException) {
            // 나라장터는 offset 없는 날짜 문자열도 반환한다.
        }
        return LOCAL_DATE_FORMATTERS.firstNotNullOfOrNull { formatter ->
            try {
                LocalDateTime.parse(value, formatter).atZone(clock.zone).toOffsetDateTime()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    private fun JsonNode.fieldText(field: String): String? = path(field).textOrNull()

    /** NaN 같은 BigDecimal로 바꿀 수 없는 숫자는 null로 돌려 형식 오류로 처리한다. */
    private fun JsonNode.decimalValueOrNull(): BigDecimal? =
        try {
            decimalValue()
        } catch (_: NumberFormatException) {
            null
        }

    private fun JsonNode.textOrNull(): String? =
        when {
            isMissingNode || isNull -> null
            isString -> stringValue()
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun String?.normalizeBlank(): String? = this?.trim()?.takeIf(String::isNotEmpty)

    private fun String?.toNonNegativeLongOrNull(): Long? =
        normalizeBlank()
            ?.replace(",", "")
            ?.toLongOrNull()
            ?.takeIf { it >= 0 }

    private fun fingerprint(value: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun failure(
        itemIndex: Int,
        bidNtceNo: String?,
        bidNtceOrd: String?,
        errorCode: String,
        errorField: String?,
        errorMessage: String,
        rawItemJson: JsonNode,
    ) = BidNoticeBaseAmountNormalizeFailure(
        itemIndex = itemIndex,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        errorCode = errorCode,
        errorField = errorField,
        errorMessage = errorMessage,
        rawItemJson = rawItemJson,
    )

    private fun batchFailure(
        errorCode: String,
        errorField: String?,
        errorMessage: String,
    ) = NaraBidNoticeBaseAmountBatchFailure(errorCode, errorField, errorMessage)

    private fun invalid(
        errorCode: String,
        errorField: String?,
        message: String,
    ): Nothing = throw ItemParseException(errorCode, errorField, message)

    private data class ParsedItemWithCandidates(
        val item: BidNoticeBaseAmountNormalizeItem,
        val candidates: List<BidNoticeAValueComponentCandidate>,
    )

    private data class ExtractedItems(
        val items: List<JsonNode> = emptyList(),
        val failure: NaraBidNoticeBaseAmountBatchFailure? = null,
        val envelope: NaraBidNoticeBaseAmountEnvelope? = null,
    )

    private enum class ScopeDecision {
        MATCHED,
        EXCLUDED,
        DIFFERENT_NOTICE,
        INVALID_KEY,
    }

    private class ItemParseException(
        val errorCode: String,
        val errorField: String?,
        message: String,
    ) : RuntimeException(message)

    private companion object {
        private const val RESPONSE = "response"
        private const val HEADER = "header"
        private const val BODY = "body"
        private const val ITEMS = "items"
        private const val ITEM = "item"
        private const val RESULT_CODE = "resultCode"
        private const val PAGE_NO = "pageNo"
        private const val NUM_OF_ROWS = "numOfRows"
        private const val TOTAL_COUNT = "totalCount"
        private const val BID_NTCE_NO = "bidNtceNo"
        private const val BID_NTCE_ORD = "bidNtceOrd"
        private const val BID_CLASSIFICATION_NO = "bidClsfcNo"
        private const val BASE_AMOUNT = "bssamt"
        private const val BASE_AMOUNT_OPENED_AT = "bssamtOpenDt"
        private const val SOURCE_INPUT_AT = "inptDt"
        private const val EVALUATION_BASE_AMOUNT = "evlBssAmt"
        private const val PURE_CONSTRUCTION_COST = "bssAmtPurcnstcst"
        private const val AVAILABLE_AMOUNT = "usefulAmt"
        private const val RESERVE_RANGE_BEGIN_RATE = "rsrvtnPrceRngBgnRate"
        private const val RESERVE_RANGE_END_RATE = "rsrvtnPrceRngEndRate"
        private const val DIFFICULTY_COEFFICIENT = "dfcltydgrCfcnt"
        private const val OTHER_GENERAL_EXPENSE_RATE = "etcGnrlexpnsBssRate"
        private const val GENERAL_MANAGEMENT_RATE = "gnrlMngcstBssRate"
        private const val PROFIT_RATE = "prftBssRate"
        private const val LABOR_COST_RATE = "lbrcstBssRate"
        private const val ENVIRONMENT_COST = "envCnsrvcst"
        private const val SUBCONTRACT_GUARANTEE_FEE = "scontrctPayprcePayGrntyFee"
        private const val REMARK1 = "rmrk1"
        private const val REMARK2 = "rmrk2"
        private const val A_APPLICABLE = "bidPrceCalclAYn"
        private const val A_VALUE_OPENED_AT = "bidPrceCalclAOpenDt"
        private const val INCLUSION_ALWAYS = "ALWAYS_WHEN_A_APPLIES"
        private const val INCLUSION_FLAG = "SOURCE_FLAG"
        private const val NO_DATA_RESULT_CODE = "03"
        private const val MAX_CLASSIFICATION_LENGTH = 20
        private const val MAX_BASE_AMOUNT_SCALE = 4
        private const val MAX_BASE_AMOUNT_INTEGER_DIGITS = 19

        /** 기초금액 원문은 쉼표를 뺀 뒤 숫자와 선택적 소수부만 허용한다. 부호·지수 표기는 받지 않는다. */
        private val BASE_AMOUNT_PATTERN = Regex("[0-9]+(\\.[0-9]+)?")
        private val MAX_BASE_AMOUNT = BigDecimal.valueOf(Long.MAX_VALUE)

        private val SUCCESS_RESULT_CODES = setOf("00", "03")
        private val LOCAL_DATE_FORMATTERS =
            listOf(
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyyMMddHHmmss"),
                DateTimeFormatter.ofPattern("yyyyMMddHHmm"),
            )
        private val KNOWN_ITEM_FIELDS =
            setOf(
                BID_NTCE_NO,
                BID_NTCE_ORD,
                BID_CLASSIFICATION_NO,
                "bidNtceNm",
                BASE_AMOUNT,
                BASE_AMOUNT_OPENED_AT,
                SOURCE_INPUT_AT,
                EVALUATION_BASE_AMOUNT,
                PURE_CONSTRUCTION_COST,
                AVAILABLE_AMOUNT,
                RESERVE_RANGE_BEGIN_RATE,
                RESERVE_RANGE_END_RATE,
                DIFFICULTY_COEFFICIENT,
                OTHER_GENERAL_EXPENSE_RATE,
                GENERAL_MANAGEMENT_RATE,
                PROFIT_RATE,
                LABOR_COST_RATE,
                ENVIRONMENT_COST,
                SUBCONTRACT_GUARANTEE_FEE,
                REMARK1,
                REMARK2,
                A_APPLICABLE,
                A_VALUE_OPENED_AT,
                "presmptPrceDcsnMthdNm",
                "bidNtceDt",
            )
    }
}
