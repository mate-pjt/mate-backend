package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** 물품·공사·용역 개찰요약의 공통 item 계약을 정규화한다. */
@Component
class OpeningSummaryNormalizer(
    private val support: NaraBidResultNormalizerSupport,
) : NaraBidResultItemNormalizer {
    override val semanticGroup = BidNoticeResultSemanticGroup.OPENING_SUMMARY

    override fun normalize(
        context: NaraBidResultItemNormalizationContext,
        itemIndex: Int,
        item: JsonNode,
    ): NaraBidResultNormalizedItem {
        val progress =
            when (val value = support.fieldReader.requiredText(item, PROGRESS_NAME, 4)) {
                "개찰완료" -> NaraBidResultOpeningProgress.OPENED
                "유찰" -> NaraBidResultOpeningProgress.FAILED
                "재입찰" -> NaraBidResultOpeningProgress.REBID
                else ->
                    throw NaraBidResultItemParseException(
                        NaraBidResultParseErrorCode.UNEXPECTED_OPERATION_VALUE,
                        PROGRESS_NAME,
                        "progrsDivCdNm 값이 공식 세 종류가 아닙니다. value=$value",
                    )
            }
        val openingCompanyInfo = support.fieldReader.optionalText(item, OPENING_COMPANY_INFO, 500)
        if (progress == NaraBidResultOpeningProgress.OPENED && openingCompanyInfo == null) {
            throw NaraBidResultItemParseException(
                NaraBidResultParseErrorCode.MISSING_FIELD,
                OPENING_COMPANY_INFO,
                "개찰완료 응답에는 opengCorpInfo가 필요합니다.",
            )
        }
        return NaraBidResultOpeningSummaryItem(
            itemIndex = itemIndex,
            key = support.key(item),
            sourceVersionAt = support.version(context, item),
            openedAt = support.fieldReader.requiredDateTime(item, OPEN_AT),
            participantCount = support.fieldReader.optionalNonNegativeInt(item, PARTICIPANT_COUNT),
            // 공식 유찰·재입찰 정상 응답은 이 필드를 빈 값으로 제공할 수 있다.
            openingCompanyInfo = openingCompanyInfo,
            progress = progress,
            resultNoticeContents = support.fieldReader.optionalText(item, RESULT_NOTICE_CONTENTS, 4000),
            rawItemJson = item,
        )
    }

    private companion object {
        const val OPEN_AT = "opengDt"
        const val PARTICIPANT_COUNT = "prtcptCnum"
        const val OPENING_COMPANY_INFO = "opengCorpInfo"
        const val PROGRESS_NAME = "progrsDivCdNm"
        const val RESULT_NOTICE_CONTENTS = "opengRsltNtcCntnts"
    }
}
