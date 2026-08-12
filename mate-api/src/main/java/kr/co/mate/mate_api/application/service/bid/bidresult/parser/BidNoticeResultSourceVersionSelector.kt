package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultVersionPolicy
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** 업무 이벤트 시각과 원천 version을 섞지 않고 operation별 공식 version을 선택한다. */
@Component
class BidNoticeResultSourceVersionSelector(
    private val fieldReader: NaraBidResultFieldReader,
) {
    fun select(
        operation: BidNoticeResultSourceOperation,
        item: JsonNode,
        fetchedAt: OffsetDateTime,
    ): OffsetDateTime =
        when (operation.versionPolicy) {
            BidNoticeResultVersionPolicy.OPTIONAL_INPUT_AT_OR_FETCHED_AT ->
                fieldReader.optionalDateTime(item, INPUT_AT) ?: fetchedAt

            BidNoticeResultVersionPolicy.REQUIRED_REGISTERED_AT ->
                fieldReader.requiredDateTime(item, REGISTERED_AT)

            BidNoticeResultVersionPolicy.REQUIRED_INPUT_AT ->
                fieldReader.requiredDateTime(item, INPUT_AT)

            BidNoticeResultVersionPolicy.FETCHED_AT -> fetchedAt
        }

    private companion object {
        const val INPUT_AT = "inptDt"
        const val REGISTERED_AT = "rgstDt"
    }
}
