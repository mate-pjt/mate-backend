package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/** 공고 item의 bracket/caret 시공능력평가금액 목록을 제한된 메모리로 해석한다. */
@Component
class NaraBidNoticeConstructionCapabilityLimitParser {
    /** 필드 없음은 empty 성공으로, 구조·bound 오류는 부분 결과 없는 failure로 반환한다. */
    fun parse(item: JsonNode): NaraBidNoticeConstructionCapabilityLimitParseResult {
        val field = item.path(FIELD_NAME)
        if (field.isMissingNode || field.isNull) return success(emptyList())
        if (!field.isString) return failure("시공능력평가금액 목록은 문자열이어야 합니다.")

        val rawList = field.stringValue()
        if (rawList.isBlank()) return success(emptyList())
        if (rawList.length > MAX_LIST_LENGTH) return failure("시공능력평가금액 목록 길이가 제한을 초과합니다.")

        val entries = mutableListOf<NaraBidNoticeConstructionCapabilityLimitParsedEntry>()
        val sequenceByGroup = mutableMapOf<Int, Int>()
        var cursor = skipWhitespace(rawList, 0)
        while (cursor < rawList.length) {
            if (rawList[cursor] != '[') return failure("시공능력평가금액 목록 bracket 형식이 올바르지 않습니다.")
            val closingIndex = rawList.indexOf(']', cursor + 1)
            if (closingIndex < 0) return failure("시공능력평가금액 목록 bracket이 닫히지 않았습니다.")
            if (entries.size >= MAX_ENTRY_COUNT) return failure("시공능력평가금액 목록 건수가 제한을 초과합니다.")

            val rawEntry = rawList.substring(cursor, closingIndex + 1)
            parseEntry(rawEntry, sequenceByGroup)?.let(entries::add)
                ?: return failure("시공능력평가금액 entry 형식 또는 값이 올바르지 않습니다.")

            cursor = skipWhitespace(rawList, closingIndex + 1)
            if (cursor < rawList.length && rawList[cursor] == ',') {
                cursor = skipWhitespace(rawList, cursor + 1)
                if (cursor >= rawList.length) return failure("시공능력평가금액 목록 끝에 구분자가 있습니다.")
            }
        }
        return success(entries)
    }

    private fun parseEntry(
        rawEntry: String,
        sequenceByGroup: MutableMap<Int, Int>,
    ): NaraBidNoticeConstructionCapabilityLimitParsedEntry? {
        if (rawEntry.length > BidNoticeConstructionCapabilityLimit.MAX_RAW_ENTRY_LENGTH) return null
        val fields = rawEntry.substring(1, rawEntry.length - 1).split('^')
        if (fields.size != ENTRY_FIELD_COUNT) return null

        val groupNo = fields[0].trim().toPositiveIntOrNull() ?: return null
        val industryName = fields[1].trim().boundedText(BidNoticeConstructionCapabilityLimit.MAX_INDUSTRY_NAME_LENGTH) ?: return null
        if (IndustryNameNormalizer.normalize(industryName).isBlank()) return null
        val industryCode = fields[2].trim().boundedText(BidNoticeConstructionCapabilityLimit.MAX_INDUSTRY_CODE_LENGTH) ?: return null
        val amountText = fields[3].trim()
        if (amountText.isEmpty() || !amountText.all(Char::isDigit)) return null
        val amount = amountText.toBigDecimalOrNull() ?: return null
        if (amount > BidNoticeConstructionCapabilityLimit.MAX_AMOUNT_KRW) return null

        val sequenceNo = sequenceByGroup.getOrDefault(groupNo, 0) + 1
        sequenceByGroup[groupNo] = sequenceNo
        return NaraBidNoticeConstructionCapabilityLimitParsedEntry(
            groupNo = groupNo,
            sequenceNo = sequenceNo,
            rawEntry = rawEntry,
            rawIndustryName = industryName,
            rawIndustryCode = industryCode,
            requiredAmountKrw = amount,
        )
    }

    private fun String.toPositiveIntOrNull(): Int? = toIntOrNull()?.takeIf { it > 0 }

    private fun String.boundedText(maxLength: Int): String? =
        takeIf { it.isNotEmpty() && it.length <= maxLength && it.none(Char::isISOControl) }

    private fun skipWhitespace(
        value: String,
        start: Int,
    ): Int {
        var index = start
        while (index < value.length && value[index].isWhitespace()) index += 1
        return index
    }

    private fun success(entries: List<NaraBidNoticeConstructionCapabilityLimitParsedEntry>) =
        NaraBidNoticeConstructionCapabilityLimitParseResult.Success(entries)

    private fun failure(message: String) = NaraBidNoticeConstructionCapabilityLimitParseResult.Failure(message)

    companion object {
        const val FIELD_NAME = "cnstrtnAbltyEvlAmtList"
        const val MAX_ENTRY_COUNT = 100
        const val MAX_LIST_LENGTH = 65_536
        private const val ENTRY_FIELD_COUNT = 4
    }
}

/** 공고 item 단위 원자성 판단에 사용하는 bounded parser 결과다. */
sealed interface NaraBidNoticeConstructionCapabilityLimitParseResult {
    data class Success(
        val entries: List<NaraBidNoticeConstructionCapabilityLimitParsedEntry>,
    ) : NaraBidNoticeConstructionCapabilityLimitParseResult

    data class Failure(
        val safeMessage: String,
    ) : NaraBidNoticeConstructionCapabilityLimitParseResult
}

/** 외부 조회 없이 업종 해석 단계로 넘기는 한 시공능력 제한 entry다. */
data class NaraBidNoticeConstructionCapabilityLimitParsedEntry(
    val groupNo: Int,
    val sequenceNo: Int,
    val rawEntry: String,
    val rawIndustryName: String,
    val rawIndustryCode: String,
    val requiredAmountKrw: BigDecimal,
) {
    override fun toString(): String = "NaraBidNoticeConstructionCapabilityLimitParsedEntry(groupNo=$groupNo, sequenceNo=$sequenceNo)"
}
