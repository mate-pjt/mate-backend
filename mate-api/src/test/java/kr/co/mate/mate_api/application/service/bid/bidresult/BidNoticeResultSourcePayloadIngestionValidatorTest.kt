package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeResultSourcePayloadIngestionValidatorTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val validator = BidNoticeResultSourcePayloadIngestionValidator()

    @Test
    @DisplayName("정상 WINDOW opening summary 요청을 허용한다")
    fun validate_validWindowCommand_doesNotThrow() {
        assertDoesNotThrow { validator.validate(windowCommand()) }
    }

    @Test
    @DisplayName("정상 notice-level과 result-level direct 요청을 허용한다")
    fun validate_validDirectCommands_doesNotThrow() {
        assertDoesNotThrow { validator.validate(noticeCommand()) }
        assertDoesNotThrow { validator.validate(resultCommand()) }
    }

    @Test
    @DisplayName("WINDOW 조회 시작시각과 종료시각이 같으면 C001이다")
    fun validate_equalWindowRange_throwsInvalidInput() {
        val command = windowCommand(params = windowParams(end = "202608120000"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("WINDOW 시각은 실제 존재하는 날짜와 분만 허용한다")
    fun validate_invalidCalendarWindowAt_throwsInvalidInput() {
        val command = windowCommand(params = windowParams(start = "202602300000"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("requestParams에 허용되지 않은 key가 추가되면 C001이다")
    fun validate_extraRequestParam_throwsInvalidInput() {
        val params = jsonMapper.readTree(windowParams().toString().dropLast(1) + ",\"serviceKey\":\"secret\"}")

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(windowCommand(params = params)) }
    }

    @Test
    @DisplayName("pageNo 문자열은 숫자와 같아 보여도 C001이다")
    fun validate_stringPageNo_throwsInvalidInput() {
        val params = jsonMapper.readTree(windowParams().toString().replace("\"pageNo\":1", "\"pageNo\":\"1\""))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(windowCommand(params = params)) }
    }

    @Test
    @DisplayName("numOfRows 999는 허용하고 1000은 거부한다")
    fun validate_numOfRowsBoundary_enforcesOfficialMaximum() {
        assertDoesNotThrow { validator.validate(windowCommand(params = windowParams(numOfRows = 999))) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            validator.validate(windowCommand(params = windowParams(numOfRows = 1000)))
        }
    }

    @Test
    @DisplayName("공식 문자열 요청값은 공백이나 앞뒤 공백을 허용하지 않는다")
    fun validate_blankOrPaddedIdentity_throwsInvalidInput() {
        val blankType = jsonMapper.readTree(windowParams().toString().replace("\"type\":\"json\"", "\"type\":\"\""))
        val paddedNotice = jsonMapper.readTree(noticeParams().toString().replace("R26BK00000001", " R26BK00000001"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(windowCommand(params = blankType)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(noticeCommand(params = paddedNotice)) }
    }

    @Test
    @DisplayName("WINDOW scope에 detail operation을 사용하면 C001이다")
    fun validate_windowWithDetailOperation_throwsInvalidInput() {
        val command =
            windowCommand().copy(
                sourceOperation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
            )

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("notice-level reserve 요청은 inqryDiv 2를 요구한다")
    fun validate_noticeReserveWithDivisionFour_throwsInvalidInput() {
        val command = noticeCommand(params = noticeParams(inquiryDivision = "4"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("direct 요청은 targetId와 targetPageCount 및 page 범위를 요구한다")
    fun validate_directPageOutsideTargetPageCount_throwsInvalidInput() {
        val command = noticeCommand(pageNo = 2, targetPageCount = 1, params = noticeParams(pageNo = 2))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("target의 canonical requestKey와 다른 page key는 C001이다")
    fun validateTarget_wrongCanonicalRequestKey_throwsInvalidInput() {
        val command = noticeCommand().copy(requestKey = "arbitrary")

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validateTarget(command, noticeTarget()) }
    }

    @Test
    @DisplayName("target의 Run 또는 operation identity 불일치는 C006이다")
    fun validateTarget_runMismatch_throwsInternalServerError() {
        val command = noticeCommand().copy(collectionRunId = 99)

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) { validator.validateTarget(command, noticeTarget()) }
    }

    @Test
    @DisplayName("notice-level 요청에 비공식 공고차수를 포함하면 C001이다")
    fun validateTarget_noticeBindingWithNoticeOrder_throwsInvalidInput() {
        val command = noticeCommand(params = jsonMapper.readTree(noticeParams().toString().dropLast(1) + ",\"bidNtceOrd\":\"000\"}"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { validator.validate(command) }
    }

    @Test
    @DisplayName("result-level target의 분류 또는 재입찰 회차 불일치는 C006이다")
    fun validateTarget_resultIdentityMismatch_throwsInternalServerError() {
        val target = resultTarget()
        val command = resultCommand(params = resultParams(rebidNo = "002"))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) { validator.validateTarget(command, target) }
    }

    @Test
    @DisplayName("정상 result-level target identity를 허용한다")
    fun validateTarget_validResultIdentity_doesNotThrow() {
        assertDoesNotThrow { validator.validateTarget(resultCommand(), resultTarget()) }
    }

    private fun windowCommand(params: JsonNode = windowParams()) =
        BidNoticeResultSourcePayloadIngestCommand(
            "NARA",
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
            BidNoticeResultRequestScope.WINDOW,
            BidType.CONSTRUCTION,
            "BID_RESULT_WINDOW:1:page=1",
            params,
            jsonMapper.readTree("{}"),
            OffsetDateTime.parse("2026-08-12T01:00:00Z"),
            1,
            NaraCollectionRunOperation.BID_RESULT,
            1,
            null,
            null,
        )

    private fun noticeCommand(
        pageNo: Int = 1,
        targetPageCount: Int = 1,
        params: JsonNode = noticeParams(pageNo = pageNo),
    ) = BidNoticeResultSourcePayloadIngestCommand(
        "NARA",
        BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL,
        BidNoticeResultRequestScope.BID_NOTICE,
        BidType.CONSTRUCTION,
        BidNoticeResultRequestKey.page(DIRECT_KEY, pageNo),
        params,
        jsonMapper.readTree("{}"),
        OffsetDateTime.parse("2026-08-12T01:00:00Z"),
        1,
        NaraCollectionRunOperation.BID_RESULT,
        pageNo,
        10,
        targetPageCount,
    )

    private fun resultCommand(params: JsonNode = resultParams()) =
        noticeCommand(params = params).copy(
            sourceOperation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
        )

    private fun noticeTarget() =
        target(
            operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL,
            bidResultId = null,
            classificationNo = null,
            rebidNo = null,
        )

    private fun resultTarget() =
        target(
            operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
            bidResultId = 20,
            classificationNo = "1",
            rebidNo = "001",
        )

    private fun target(
        operation: BidNoticeResultSourceOperation,
        bidResultId: Long?,
        classificationNo: String?,
        rebidNo: String?,
    ) = BidNoticeResultLockedTarget(
        10,
        1,
        BidNoticeResultTargetStage.DETAIL,
        operation,
        5,
        "R26BK00000001",
        "000",
        bidResultId,
        classificationNo,
        rebidNo,
        BidType.CONSTRUCTION,
        DIRECT_KEY,
        null,
        "PENDING",
    )

    private fun windowParams(
        start: String = "202608120000",
        end: String = "202608130000",
        numOfRows: Int = 100,
    ) = jsonMapper.readTree(
        """{"pageNo":1,"numOfRows":$numOfRows,"type":"json","inqryDiv":"1","inqryBgnDt":"$start","inqryEndDt":"$end"}""",
    )

    private fun noticeParams(
        pageNo: Int = 1,
        inquiryDivision: String = "2",
    ) = jsonMapper.readTree(
        """{"pageNo":$pageNo,"numOfRows":100,"type":"json","inqryDiv":"$inquiryDivision","bidNtceNo":"R26BK00000001"}""",
    )

    private fun resultParams(rebidNo: String = "001") =
        jsonMapper.readTree(
            """{"pageNo":1,"numOfRows":100,"type":"json","bidNtceNo":"R26BK00000001","bidNtceOrd":"000","bidClsfcNo":"1","rbidNo":"$rebidNo"}""",
        )

    private fun assertError(
        expected: GlobalErrorCode,
        action: () -> Unit,
    ) {
        val exception = assertThrows<MateException>(action)
        assertThat(exception.errorCode).isEqualTo(expected)
    }

    private companion object {
        const val DIRECT_KEY = "BID_RESULT_DETAIL:1:RESERVE:notice=5"
    }
}
