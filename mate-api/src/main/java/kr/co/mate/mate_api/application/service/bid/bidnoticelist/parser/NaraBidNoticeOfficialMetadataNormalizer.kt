package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField

/** 업무별 나라장터 공식 스키마에 따라 공고 상세 표시 메타데이터를 검증한다. */
@Component
class NaraBidNoticeOfficialMetadataNormalizer {
    fun normalize(
        item: JsonNode,
        bidType: BidType,
    ): Result =
        try {
            normalizeValidItem(item, bidType)
        } catch (failure: InvalidFieldException) {
            Result.Failure(failure.field, failure.message ?: "공고 표시 메타데이터가 올바르지 않습니다.")
        }

    private fun normalizeValidItem(
        item: JsonNode,
        bidType: BidType,
    ): Result.Success {
        val budgetField = if (bidType == BidType.CONSTRUCTION) BUDGET_AMOUNT else ASSIGNED_BUDGET_AMOUNT
        val budgetAmount = item.optionalAmount(budgetField).value()
        val estimatedPrice = item.optionalAmount(ESTIMATED_PRICE).value()
        val vatAmount = item.optionalAmount(VAT_AMOUNT).value()

        if (estimatedPrice != null && vatAmount != null) {
            try {
                Math.addExact(estimatedPrice.longValue(), vatAmount.longValue())
            } catch (_: ArithmeticException) {
                throw InvalidFieldException(VAT_AMOUNT, "추정가격과 부가가치세 합계가 Long 범위를 벗어났습니다.")
            }
        }

        val referenceNumber = item.displayOnlyText(REFERENCE_NUMBER, 105).value()
        val priceDecisionMethod = item.optionalText(PRICE_DECISION_METHOD, 20).value()
        val successfulBidStandard = item.optionalText(SUCCESSFUL_BID_STANDARD, 500).value()
        val creditorName = item.displayOnlyText(CREDITOR_NAME, 200).value()
        val methodCode = item.optionalText(JOINT_SUPPLY_METHOD_CODE, 15).value()
        val methodName = item.optionalText(JOINT_SUPPLY_METHOD_NAME, 50).value()
        val receiptMethod = item.optionalText(AGREEMENT_RECEIPT_METHOD, 500).value()

        val internationalBid = item.optionalYesNo(INTERNATIONAL_BID).value()
        val rebidAllowed = item.optionalYesNo(REBID_ALLOWED).value()
        val performanceCompetition = item.applicableYesNo(PERFORMANCE_COMPETITION, bidType != BidType.GOODS).value()
        val manufacturingRestriction = item.applicableYesNo(MANUFACTURING_RESTRICTION, bidType != BidType.CONSTRUCTION).value()
        val mutualMarketEntry = item.applicableYesNo(MUTUAL_MARKET_ENTRY, bidType == BidType.CONSTRUCTION).value()
        val regionalMandatory = item.regionalMandatoryRule(bidType).value()
        val agreementDeadline = item.optionalAgreementDeadline().value()

        return Result.Success(
            amount = BidNoticeAmountMetadata(budgetAmount, estimatedPrice, vatAmount, priceDecisionMethod),
            procedure = BidNoticeProcedureMetadata(referenceNumber, successfulBidStandard, internationalBid, rebidAllowed, creditorName),
            eligibility = BidNoticeEligibilityMetadata(performanceCompetition, manufacturingRestriction, mutualMarketEntry),
            jointSupply = BidNoticeJointSupplyMetadata(methodCode, methodName, receiptMethod, agreementDeadline, regionalMandatory),
        )
    }

    private fun JsonNode.optionalAmount(field: String): FieldResult<Money?> {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return FieldResult.Success(null)
        if (!node.isString && !node.isIntegralNumber) return FieldResult.Failure(field, "금액 필드 타입이 올바르지 않습니다.")
        val text = if (node.isString) node.stringValue().trim() else node.bigIntegerValue().toString()
        if (text.isEmpty()) return FieldResult.Success(null)
        if (!NON_NEGATIVE_INTEGER.matches(text)) return FieldResult.Failure(field, "금액은 0 이상의 정수여야 합니다.")
        val amount = text.toLongOrNull() ?: return FieldResult.Failure(field, "금액이 Long 범위를 벗어났습니다.")
        return FieldResult.Success(Money.wons(amount))
    }

    private fun JsonNode.optionalText(
        field: String,
        maxLength: Int,
    ): FieldResult<String?> {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return FieldResult.Success(null)
        if (!node.isString) return FieldResult.Failure(field, "선택 문자열 필드 타입이 올바르지 않습니다.")
        val value = node.stringValue().trim().ifEmpty { return FieldResult.Success(null) }
        if (!value.fitsStorage(maxLength)) {
            return FieldResult.Failure(field, "선택 문자열 필드가 허용 범위를 벗어났습니다.")
        }
        return FieldResult.Success(value)
    }

    /**
     * 화면에 보여 주기만 하는 선택 문자열을 읽는다. 중간의 탭·줄바꿈은 공백으로 바꾼다.
     * 그래도 저장할 수 없는 값이면 그 칸만 비워 공고 자체는 저장되게 한다.
     * 잘라서 저장하면 틀린 참조번호나 이름이 보이므로 자르지 않는다. 원래 값은 원문 JSON에 남는다.
     */
    private fun JsonNode.displayOnlyText(
        field: String,
        maxLength: Int,
    ): FieldResult<String?> {
        val node = path(field)
        if (!node.isString) return optionalText(field, maxLength)
        val value = node.stringValue().normalizeNaraDisplayText()
        return FieldResult.Success(value.takeIf { it.isNotEmpty() && it.fitsStorage(maxLength) })
    }

    private fun String.fitsStorage(maxLength: Int): Boolean = length <= maxLength && none(Char::isISOControl)

    private fun JsonNode.optionalYesNo(field: String): FieldResult<Boolean?> {
        val text =
            when (val result = optionalText(field, 1)) {
                is FieldResult.Failure -> return result
                is FieldResult.Success -> result.value
            }
        return when (text) {
            null -> FieldResult.Success(null)
            "Y" -> FieldResult.Success(true)
            "N" -> FieldResult.Success(false)
            else -> FieldResult.Failure(field, "Y/N 필드에 지원하지 않는 값이 있습니다.")
        }
    }

    private fun JsonNode.applicableYesNo(
        field: String,
        applicable: Boolean,
    ): FieldResult<Boolean?> {
        val result = optionalYesNo(field)
        if (result is FieldResult.Failure) return result
        val value = (result as FieldResult.Success).value
        return if (!applicable && value != null) {
            FieldResult.Failure(field, "업무별 공식 스키마에 없는 필드에 값이 있습니다.")
        } else {
            FieldResult.Success(value)
        }
    }

    private fun JsonNode.regionalMandatoryRule(bidType: BidType): FieldResult<RegionalMandatoryJointContractRule?> {
        val result = applicableYesNo(REGIONAL_MANDATORY, bidType == BidType.CONSTRUCTION)
        if (result is FieldResult.Failure) return result
        return FieldResult.Success(
            when ((result as FieldResult.Success).value) {
                true -> RegionalMandatoryJointContractRule.APPLICABLE
                false -> RegionalMandatoryJointContractRule.REFER_TO_NOTICE
                null -> null
            },
        )
    }

    private fun JsonNode.optionalAgreementDeadline(): FieldResult<LocalDateTime?> {
        val text =
            when (val result = optionalText(AGREEMENT_DEADLINE, 19)) {
                is FieldResult.Failure -> return result
                is FieldResult.Success -> result.value ?: return FieldResult.Success(null)
            }
        return try {
            FieldResult.Success(LocalDateTime.parse(text, AGREEMENT_DATE_TIME_FORMATTER))
        } catch (_: DateTimeParseException) {
            FieldResult.Failure(AGREEMENT_DEADLINE, "공동수급협정서 마감일시 형식이 올바르지 않습니다.")
        }
    }

    sealed interface Result {
        data class Success(
            val amount: BidNoticeAmountMetadata,
            val procedure: BidNoticeProcedureMetadata,
            val eligibility: BidNoticeEligibilityMetadata,
            val jointSupply: BidNoticeJointSupplyMetadata,
        ) : Result

        data class Failure(
            val field: String,
            val message: String,
        ) : Result
    }

    private sealed interface FieldResult<out T> {
        data class Success<T>(
            val value: T,
        ) : FieldResult<T>

        data class Failure(
            val field: String,
            val message: String,
        ) : FieldResult<Nothing>
    }

    private fun <T> FieldResult<T>.value(): T =
        when (this) {
            is FieldResult.Success -> value
            is FieldResult.Failure -> throw InvalidFieldException(field, message)
        }

    private class InvalidFieldException(
        val field: String,
        message: String,
    ) : RuntimeException(message)

    private companion object {
        private const val BUDGET_AMOUNT = "bdgtAmt"
        private const val ASSIGNED_BUDGET_AMOUNT = "asignBdgtAmt"
        private const val ESTIMATED_PRICE = "presmptPrce"
        private const val VAT_AMOUNT = "VAT"
        private const val REFERENCE_NUMBER = "refNo"
        private const val PRICE_DECISION_METHOD = "prearngPrceDcsnMthdNm"
        private const val SUCCESSFUL_BID_STANDARD = "sucsfbidMthdAppStd"
        private const val INTERNATIONAL_BID = "intrbidYn"
        private const val REBID_ALLOWED = "rbidPermsnYn"
        private const val CREDITOR_NAME = "crdtrNm"
        private const val PERFORMANCE_COMPETITION = "arsltCmptYn"
        private const val MANUFACTURING_RESTRICTION = "mnfctYn"
        private const val MUTUAL_MARKET_ENTRY = "mtltyAdvcPsblYn"
        private const val JOINT_SUPPLY_METHOD_CODE = "cmmnSpldmdMethdCd"
        private const val JOINT_SUPPLY_METHOD_NAME = "cmmnSpldmdMethdNm"
        private const val AGREEMENT_RECEIPT_METHOD = "cmmnSpldmdAgrmntRcptdocMethd"
        private const val AGREEMENT_DEADLINE = "cmmnSpldmdAgrmntClseDt"
        private const val REGIONAL_MANDATORY = "rgnDutyJntcontrctYn"
        private val NON_NEGATIVE_INTEGER = Regex("[0-9]+")
        private val AGREEMENT_DATE_TIME_FORMATTER =
            DateTimeFormatterBuilder()
                .appendPattern("uuuu-MM-dd HH:mm")
                .optionalStart()
                .appendPattern(":ss")
                .optionalEnd()
                .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
                .toFormatter()
                .withResolverStyle(ResolverStyle.STRICT)
    }
}
