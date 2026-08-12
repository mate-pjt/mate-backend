package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.common.vo.Money
import org.springframework.util.StringUtils
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** 검산을 마친 나라장터 공고 목록 item을 저장 command로 변환한다. */
fun NaraBidNoticeListParsedItem.toUpsertCommand(): BidNoticeUpsertCommand {
    val rawItem = rawItemJson

    return BidNoticeUpsertCommand(
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        sourceVersionAt = sourceVersionAt,
        noticeName = noticeName,
        noticePublishedAt = noticePublishedAt,
        bidQualificationRegistrationDeadlineAt = qualificationRegistrationDeadlineAt,
        bidType = bidType,
        status = status,
        noticeChangedAt = noticeChangedAt,
        changeReason = changeReason,
        bidBeginDate = parseDate(rawItem.fieldText(BID_BEGIN_DT)),
        bidEndDate = parseDate(rawItem.fieldText(BID_CLSE_DT)),
        openDate = parseDate(rawItem.fieldText(OPENG_DT)),
        orderAgencyName = rawItem.fieldText(NTCE_INSTT_NM) ?: "",
        noticeAgencyOfficerName = noticeAgencyOfficerName,
        noticeAgencyOfficerPhone = noticeAgencyOfficerPhone,
        noticeAgencyOfficerEmail = noticeAgencyOfficerEmail,
        demandAgencyName = rawItem.fieldText(DMINSTT_NM) ?: "",
        demandAgencyOfficerEmail = demandAgencyOfficerEmail,
        orderingRegionName = orderingRegionName(rawItem.fieldText(RGN_DUTY_JNTCONTRCT_YN)),
        budgetAmount = rawItem.fieldLong(ASIGN_BDGT_AMT).toMoneyOrZero(),
        estimatedPrice = rawItem.fieldLong(PRESMPT_PRCE).toMoneyOrZero(),
        contractMethod = contractMethod,
        successfulBidMethod = successfulBidMethod,
        isLocalRestricted = rawItem.fieldText(BID_PRTCPT_LMT_YN).isYes(),
        isPqRequired = rawItem.fieldText(PQ_EVAL_YN).isYes(),
        isJointVentureMandatory = rawItem.fieldText(RGN_DUTY_JNTCONTRCT_YN).isYes(),
        isDetailedBid = rawItem.fieldText(DTLS_BID_YN).isYes(),
        bidMethod = rawItem.fieldText(BID_METHD_NM) ?: "",
        noticeUrl = noticeUrl,
    )
}

fun List<NaraBidNoticeListParsedItem>.toUpsertCommands(): List<BidNoticeUpsertCommand> = map { it.toUpsertCommand() }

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
