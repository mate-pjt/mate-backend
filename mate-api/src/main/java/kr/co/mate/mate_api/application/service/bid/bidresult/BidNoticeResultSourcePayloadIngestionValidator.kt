package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** BID_RESULT 접수 요청의 scope, pagination과 immutable target identity를 검증한다. */
@Component
class BidNoticeResultSourcePayloadIngestionValidator {
    fun validate(command: BidNoticeResultSourcePayloadIngestCommand) {
        if (command.source != NARA ||
            command.collectionRunId <= 0 ||
            command.collectionOperation != NaraCollectionRunOperation.BID_RESULT ||
            command.requestKey.isBlank() ||
            command.requestKey.length > MAX_REQUEST_KEY_LENGTH ||
            !command.requestParams.isObject ||
            !command.payloadJson.isObject ||
            command.pageNo <= 0 ||
            command.requestParams.strictPositiveInt(PAGE_NO) != command.pageNo ||
            command.requestParams.strictPositiveInt(NUM_OF_ROWS) == null ||
            !command.sourceOperation.supports(command.businessType, command.requestScope)
        ) {
            invalidInput("BID_RESULT 원문 접수 기본 값이나 pagination이 올바르지 않습니다.")
        }
        validateRequestParams(command)

        when (command.requestScope) {
            BidNoticeResultRequestScope.WINDOW -> validateWindow(command)
            BidNoticeResultRequestScope.BID_NOTICE -> validateDirectShape(command)
        }
    }

    fun validateTarget(
        command: BidNoticeResultSourcePayloadIngestCommand,
        target: BidNoticeResultLockedTarget,
    ) {
        if (target.collectionRunId != command.collectionRunId ||
            target.sourceOperation != command.sourceOperation ||
            target.businessType != command.businessType ||
            target.id != command.targetId
        ) {
            consistencyError("BID_RESULT direct target과 Run, operation 또는 businessType이 일치하지 않습니다.")
        }
        val expectedRequestKey = BidNoticeResultRequestKey.page(target.directRequestKey, command.pageNo)
        if (command.requestKey != expectedRequestKey) {
            invalidInput("BID_RESULT direct page requestKey가 target canonical key와 일치하지 않습니다.")
        }
        if (command.requestParams.strictText(BID_NOTICE_NO) != target.bidNoticeNo) {
            consistencyError("BID_RESULT direct 요청의 공고번호가 target과 일치하지 않습니다.")
        }
        when (command.sourceOperation.targetBinding) {
            BidNoticeResultTargetBinding.NOTICE -> {
                if (command.requestParams.has(BID_NOTICE_ORDER)) {
                    invalidInput("notice-level BID_RESULT 요청에는 공식 요청값이 아닌 공고차수를 포함할 수 없습니다.")
                }
            }

            BidNoticeResultTargetBinding.RESULT -> {
                if (command.requestParams.strictText(BID_NOTICE_ORDER) != target.bidNoticeOrder ||
                    command.requestParams.strictText(BID_CLASSIFICATION_NO) != target.bidClassificationNo ||
                    command.requestParams.strictText(REBID_NO) != target.rebidNo
                ) {
                    consistencyError("BID_RESULT result-level 요청 key가 target과 일치하지 않습니다.")
                }
            }
        }
    }

    private fun validateWindow(command: BidNoticeResultSourcePayloadIngestCommand) {
        if (command.sourceOperation.semanticGroup != BidNoticeResultSemanticGroup.OPENING_SUMMARY ||
            command.targetId != null ||
            command.targetPageCount != null
        ) {
            invalidInput("WINDOW BID_RESULT는 opening summary operation이며 target 정보가 없어야 합니다.")
        }
    }

    private fun validateRequestParams(command: BidNoticeResultSourcePayloadIngestCommand) {
        val expectedKeys =
            when {
                command.requestScope == BidNoticeResultRequestScope.WINDOW -> WINDOW_REQUEST_KEYS
                command.sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE -> NOTICE_REQUEST_KEYS
                else -> RESULT_REQUEST_KEYS
            }
        val actualKeys =
            command.requestParams
                .properties()
                .map { it.key }
                .toSet()
        if (actualKeys != expectedKeys || command.requestParams.strictText(TYPE) != JSON) {
            invalidInput("BID_RESULT requestParams에 공식 요청 identity 외의 값이 포함됐습니다.")
        }
        val numOfRows = command.requestParams.strictPositiveInt(NUM_OF_ROWS)
        if (numOfRows == null || numOfRows > MAX_NUM_OF_ROWS) {
            invalidInput("BID_RESULT requestParams.numOfRows가 공식 범위를 벗어났습니다.")
        }
        when {
            command.requestScope == BidNoticeResultRequestScope.WINDOW -> validateWindowRequestParams(command.requestParams)
            command.sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE ->
                validateNoticeRequestParams(command.sourceOperation, command.requestParams)
            else -> validateResultRequestParams(command.requestParams)
        }
    }

    private fun validateWindowRequestParams(params: JsonNode) {
        if (params.strictText(INQUIRY_DIVISION) != WINDOW_INQUIRY_DIVISION) {
            invalidInput("WINDOW BID_RESULT requestParams.inqryDiv는 1이어야 합니다.")
        }
        val start = params.strictText(INQUIRY_BEGIN_AT)?.parseWindowAt()
        val end = params.strictText(INQUIRY_END_AT)?.parseWindowAt()
        if (start == null || end == null || !start.isBefore(end)) {
            invalidInput("WINDOW BID_RESULT 조회 기간이 올바르지 않습니다.")
        }
    }

    private fun validateNoticeRequestParams(
        sourceOperation: BidNoticeResultSourceOperation,
        params: JsonNode,
    ) {
        val expectedDivision =
            if (sourceOperation.semanticGroup == BidNoticeResultSemanticGroup.RESERVE_PRICE) {
                RESERVE_INQUIRY_DIVISION
            } else {
                NOTICE_INQUIRY_DIVISION
            }
        if (params.strictText(INQUIRY_DIVISION) != expectedDivision || params.strictText(BID_NOTICE_NO) == null) {
            invalidInput("notice-level BID_RESULT requestParams가 공식 요청 계약과 일치하지 않습니다.")
        }
    }

    private fun validateResultRequestParams(params: JsonNode) {
        if (params.strictText(BID_NOTICE_NO) == null ||
            params.strictText(BID_NOTICE_ORDER) == null ||
            params.strictText(BID_CLASSIFICATION_NO) == null ||
            params.strictText(REBID_NO) == null
        ) {
            invalidInput("result-level BID_RESULT requestParams가 공식 요청 계약과 일치하지 않습니다.")
        }
    }

    private fun validateDirectShape(command: BidNoticeResultSourcePayloadIngestCommand) {
        val targetId = command.targetId
        val targetPageCount = command.targetPageCount
        if (targetId == null || targetId <= 0 || targetPageCount == null || targetPageCount <= 0 || command.pageNo > targetPageCount) {
            invalidInput("BID_NOTICE BID_RESULT의 target와 page 범위가 올바르지 않습니다.")
        }
    }

    private fun JsonNode.strictPositiveInt(name: String): Int? {
        val node = path(name)
        val value = if (node.isIntegralNumber) node.intValue() else null
        return value?.takeIf { it > 0 }
    }

    private fun JsonNode.strictText(name: String): String? {
        val node = path(name)
        val value = node.takeIf { it.isString }?.stringValue() ?: return null
        return value.takeIf { it.isNotEmpty() && it == it.trim() }
    }

    private fun String.parseWindowAt(): LocalDateTime? =
        try {
            LocalDateTime.parse(this, WINDOW_FORMATTER)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val NARA = "NARA"
        const val PAGE_NO = "pageNo"
        const val NUM_OF_ROWS = "numOfRows"
        const val TYPE = "type"
        const val JSON = "json"
        const val INQUIRY_DIVISION = "inqryDiv"
        const val INQUIRY_BEGIN_AT = "inqryBgnDt"
        const val INQUIRY_END_AT = "inqryEndDt"
        const val BID_NOTICE_NO = "bidNtceNo"
        const val BID_NOTICE_ORDER = "bidNtceOrd"
        const val BID_CLASSIFICATION_NO = "bidClsfcNo"
        const val REBID_NO = "rbidNo"
        const val MAX_REQUEST_KEY_LENGTH = 250
        const val MAX_NUM_OF_ROWS = 999
        const val WINDOW_INQUIRY_DIVISION = "1"
        const val RESERVE_INQUIRY_DIVISION = "2"
        const val NOTICE_INQUIRY_DIVISION = "4"
        val COMMON_REQUEST_KEYS = setOf(PAGE_NO, NUM_OF_ROWS, TYPE)
        val WINDOW_REQUEST_KEYS = COMMON_REQUEST_KEYS + setOf(INQUIRY_DIVISION, INQUIRY_BEGIN_AT, INQUIRY_END_AT)
        val NOTICE_REQUEST_KEYS = COMMON_REQUEST_KEYS + setOf(INQUIRY_DIVISION, BID_NOTICE_NO)
        val RESULT_REQUEST_KEYS = COMMON_REQUEST_KEYS + setOf(BID_NOTICE_NO, BID_NOTICE_ORDER, BID_CLASSIFICATION_NO, REBID_NO)
        val WINDOW_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuuMMddHHmm").withResolverStyle(ResolverStyle.STRICT)
    }
}
