package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import org.springframework.util.StringUtils
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 검산을 마친 나라장터 공고 한 건의 현재 값과 재공고 이력을 저장 요청으로 변환한다.
 *
 * @receiver parser가 외부 필드 형식과 업무 의미를 검증한 공고 한 건
 * @return 공고번호·차수로 조건부 저장할 현재 공고 값과 재공고 이력
 */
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
        isReannouncement = isReannouncement,
        previousBidNoticeNo = previousBidNoticeNo,
        bidBeginDate = parseDate(rawItem.fieldText(BID_BEGIN_DT)),
        bidEndDate = parseDate(rawItem.fieldText(BID_CLSE_DT)),
        openDate = parseDate(rawItem.fieldText(OPENG_DT)),
        orderAgencyName = rawItem.fieldText(NTCE_INSTT_NM) ?: "",
        noticeAgencyOfficerName = noticeAgencyOfficerName,
        noticeAgencyOfficerPhone = noticeAgencyOfficerPhone,
        noticeAgencyOfficerEmail = noticeAgencyOfficerEmail,
        demandAgencyName = rawItem.fieldText(DMINSTT_NM) ?: "",
        demandAgencyOfficerEmail = demandAgencyOfficerEmail,
        orderingRegionName = rawItem.fieldText(CNSTR_SITE_RGN_NM)?.trim()?.takeIf(String::isNotEmpty),
        amountMetadata = amountMetadata,
        procedureMetadata = procedureMetadata,
        eligibilityMetadata = eligibilityMetadata,
        jointSupplyMetadata = jointSupplyMetadata,
        contractMethod = contractMethod,
        contractMethodGrade = contractMethodGrade,
        contractMethodRaw = contractMethodRaw,
        successfulBidMethod = successfulBidMethod,
        lowerBoundRate = lowerBoundRate,
        siteExplanationAt = siteExplanationAt,
        siteExplanationSourceYn = siteExplanationSourceYn,
        siteExplanationObserved = siteExplanationObserved,
        isSiteExplanationRequired = siteExplanationSourceYn ?: false,
        isPqRequired = rawItem.fieldText(PQ_EVAL_YN).isYes(),
        isDetailedBid = rawItem.fieldText(DTLS_BID_YN).isYes(),
        bidMethod = rawItem.fieldText(BID_METHD_NM) ?: "",
        noticeUrl = noticeUrl,
    )
}

/**
 * 검증된 공고 목록을 입력 순서대로 저장 요청 목록으로 바꾼다.
 *
 * @receiver 외부 값 검증을 통과해 정상 공고로 분류된 목록
 * @return 각 공고의 현재 값과 재공고 이력을 담은 저장 요청 목록
 */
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

private fun String?.isYes(): Boolean = this == YES

private fun JsonNode.fieldText(fieldName: String): String? = path(fieldName).textOrNull()

private fun JsonNode.textOrNull(): String? =
    when {
        isMissingNode || isNull -> null
        isString -> stringValue()
        isNumber -> numberValue().toString()
        else -> null
    }

private const val YES = "Y"
private const val BID_METHD_NM = "bidMethdNm"
private const val BID_BEGIN_DT = "bidBeginDt"
private const val BID_CLSE_DT = "bidClseDt"
private const val OPENG_DT = "opengDt"
private const val NTCE_INSTT_NM = "ntceInsttNm"
private const val DMINSTT_NM = "dminsttNm"
private const val CNSTR_SITE_RGN_NM = "cnstrtsiteRgnNm"
private const val PQ_EVAL_YN = "pqEvalYn"
private const val DTLS_BID_YN = "dtlsBidYn"

private val NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
