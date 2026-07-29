package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.nara.NaraBidNotice
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.util.StringUtils
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 나라장터 공고 원본 모양을 우리 저장 command로 번역한다.
 *
 * 같은 공고 데이터가 직접 API 수집 경로와 source payload 정규화 경로에서 서로 다르게 저장되지 않도록
 * 필드명 변환, 타입 변환, 기본값 정책을 한 곳에 모은다.
 */
fun NaraBidNotice.toUpsertCommand(): BidNoticeUpsertCommand =
    BidNoticeUpsertCommand(
        bidNtceNo = bidNtceNo ?: "",
        bidNtceOrd = bidNtceOrd ?: "",
        sourceVersionAt = requiredSourceVersion(chgDt, rgstDt),
        noticeName = bidNtceNm ?: "",
        bidType = BidType.CONSTRUCTION,
        status = BidNoticeStatus.NORMAL,
        bidBeginDate = parseDate(bidBeginDt),
        bidEndDate = parseDate(bidClseDt),
        openDate = parseDate(opengDt),
        orderAgencyName = ntceInsttNm ?: "",
        demandAgencyName = dminsttNm ?: "",
        orderingRegionName = orderingRegionName(rgnDutyJntcontrctYn),
        budgetAmount = asignBdgtAmt.toMoneyOrZero(),
        estimatedPrice = presmptPrce.toMoneyOrZero(),
        isLocalRestricted = bidPrtcptLmtYn.isYes(),
        isPqRequired = pqEvalYn.isYes(),
        isJointVentureMandatory = rgnDutyJntcontrctYn.isYes(),
        isDetailedBid = dtlsBidYn.isYes(),
        bidMethod = bidMethdNm ?: "",
    )

fun NaraBidNoticeListParsedItem.toUpsertCommand(): BidNoticeUpsertCommand {
    val rawItem = rawItemJson

    return BidNoticeUpsertCommand(
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        sourceVersionAt = sourceVersionAt,
        noticeName = rawItem.fieldText(BID_NTCE_NM) ?: "",
        bidType = BidType.CONSTRUCTION,
        status = BidNoticeStatus.NORMAL,
        bidBeginDate = parseDate(rawItem.fieldText(BID_BEGIN_DT)),
        bidEndDate = parseDate(rawItem.fieldText(BID_CLSE_DT)),
        openDate = parseDate(rawItem.fieldText(OPENG_DT)),
        orderAgencyName = rawItem.fieldText(NTCE_INSTT_NM) ?: "",
        demandAgencyName = rawItem.fieldText(DMINSTT_NM) ?: "",
        orderingRegionName = orderingRegionName(rawItem.fieldText(RGN_DUTY_JNTCONTRCT_YN)),
        budgetAmount = rawItem.fieldLong(ASIGN_BDGT_AMT).toMoneyOrZero(),
        estimatedPrice = rawItem.fieldLong(PRESMPT_PRCE).toMoneyOrZero(),
        isLocalRestricted = rawItem.fieldText(BID_PRTCPT_LMT_YN).isYes(),
        isPqRequired = rawItem.fieldText(PQ_EVAL_YN).isYes(),
        isJointVentureMandatory = rawItem.fieldText(RGN_DUTY_JNTCONTRCT_YN).isYes(),
        isDetailedBid = rawItem.fieldText(DTLS_BID_YN).isYes(),
        bidMethod = rawItem.fieldText(BID_METHD_NM) ?: "",
    )
}

fun List<NaraBidNoticeListParsedItem>.toUpsertCommands(): List<BidNoticeUpsertCommand> = map { it.toUpsertCommand() }

private fun requiredSourceVersion(
    chgDt: String?,
    rgstDt: String?,
) = when (val result = selectNaraBidNoticeSourceVersion(chgDt, rgstDt)) {
    is NaraBidNoticeSourceVersionResult.Success -> result.sourceVersionAt
    is NaraBidNoticeSourceVersionResult.Failure ->
        throw MateException(
            GlobalErrorCode.INTERNAL_SERVER_ERROR,
            "나라장터 직접 동기화 공고의 원본 버전을 계산할 수 없습니다. field=${result.field}, message=${result.message}",
        )
}

private fun parseDate(dateStr: String?): LocalDateTime? {
    if (!StringUtils.hasText(dateStr)) {
        return null
    }

    return try {
        LocalDateTime.parse(dateStr, NARA_DATE_FORMATTER)
    } catch (exception: DateTimeParseException) {
        null
    }
}

private fun Long?.toMoneyOrZero(): Money = this?.let(Money::wons) ?: Money.ZERO

private fun String?.isYes(): Boolean = this == YES

private fun orderingRegionName(rgnDutyJntcontrctYn: String?): String? =
    if (rgnDutyJntcontrctYn != null) {
        UNKNOWN_REGION_NAME
    } else {
        null
    }

private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

private fun JsonNode.fieldLong(fieldName: String): Long? {
    val value = path(fieldName)
    if (value.isMissingNode || value.isNull) return null
    if (value.isIntegralNumber) return value.longValue()

    return value.textOrNull()?.takeIf(String::isNotBlank)?.toLongOrNull()
}

private fun JsonNode.textOrNull(): String? =
    when {
        isMissingNode || isNull -> null
        isString -> stringValue()
        isNumber -> numberValue().toString()
        else -> null
    }

private const val YES = "Y"
private const val UNKNOWN_REGION_NAME = "기타(API 추가조회 필요)"

private const val BID_NTCE_NM = "bidNtceNm"
private const val BID_METHD_NM = "bidMethdNm"
private const val BID_BEGIN_DT = "bidBeginDt"
private const val BID_CLSE_DT = "bidClseDt"
private const val OPENG_DT = "opengDt"
private const val NTCE_INSTT_NM = "ntceInsttNm"
private const val DMINSTT_NM = "dminsttNm"
private const val ASIGN_BDGT_AMT = "asignBdgtAmt"
private const val PRESMPT_PRCE = "presmptPrce"
private const val BID_PRTCPT_LMT_YN = "bidPrtcptLmtYn"
private const val RGN_DUTY_JNTCONTRCT_YN = "rgnDutyJntcontrctYn"
private const val PQ_EVAL_YN = "pqEvalYn"
private const val DTLS_BID_YN = "dtlsBidYn"

private val NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
