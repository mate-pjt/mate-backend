package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidResultEnvelopeParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser = NaraBidResultEnvelopeParser()

    @Test
    @DisplayName("resultCode 00의 단건 item을 HAS_ROWS로 파싱한다")
    fun parse_singleItem_returnsHasRowsEnvelope() {
        val result = parser.parse(payload(items = "{\"id\":1}", totalCount = 1), 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.HAS_ROWS)
        assertThat(envelope.items).hasSize(1)
    }

    @Test
    @DisplayName("resultCode 03은 body가 없어도 정상 NO_ROWS다")
    fun parse_noDataWithoutBody_returnsNoRowsEnvelope() {
        val json = jsonMapper.readTree("""{"response":{"header":{"resultCode":"03","resultMsg":"NO DATA"}}}""")

        val result = parser.parse(json, 2, 50)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.NO_ROWS)
        assertThat(envelope.pageNo).isEqualTo(2)
        assertThat(envelope.numOfRows).isEqualTo(50)
    }

    @Test
    @DisplayName("resultCode 03에 non-zero totalCount가 있으면 batch failure다")
    fun parse_noDataWithPositiveTotalCount_returnsInvalidEnvelope() {
        val json =
            jsonMapper.readTree(
                """{"response":{"header":{"resultCode":"03"},"body":{"pageNo":1,"numOfRows":100,"totalCount":1}}}""",
            )

        val result = parser.parse(json, 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.totalCount")
    }

    @Test
    @DisplayName("응답 pagination이 요청과 다르면 batch failure다")
    fun parse_responsePageMismatch_returnsInvalidEnvelope() {
        val result = parser.parse(payload(items = "{\"id\":1}", totalCount = 1, pageNo = 2), 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body")
    }

    @Test
    @DisplayName("totalCount가 양수인데 item이 없으면 batch failure다")
    fun parse_positiveTotalWithoutItems_returnsInvalidEnvelope() {
        val json =
            jsonMapper.readTree(
                """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":1,"numOfRows":100,"totalCount":1}}}""",
            )

        val result = parser.parse(json, 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("page item 수가 numOfRows보다 크면 batch failure다")
    fun parse_itemsExceedNumOfRows_returnsInvalidEnvelope() {
        val result = parser.parse(payload(items = "[{\"id\":1},{\"id\":2}]", totalCount = 2, numOfRows = 1), 1, 1)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("나라장터 실패 resultCode는 원문 오류로 분류한다")
    fun parse_failureResultCode_returnsNaraResultError() {
        val json = jsonMapper.readTree("""{"response":{"header":{"resultCode":"99","resultMsg":"ERROR"}}}""")

        val result = parser.parse(json, 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.NARA_RESULT_ERROR, "response.header.resultCode")
    }

    private fun payload(
        items: String,
        totalCount: Int,
        pageNo: Int = 1,
        numOfRows: Int = 100,
    ) = jsonMapper.readTree(
        """{"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"pageNo":$pageNo,"numOfRows":$numOfRows,"totalCount":$totalCount,"items":{"item":$items}}}}""",
    )

    private fun assertFailure(
        result: NaraBidResultEnvelopeParseResult,
        code: NaraBidResultParseErrorCode,
        field: String,
    ) {
        val failure = (result as NaraBidResultEnvelopeParseResult.Failure).failure
        assertThat(failure.errorCode).isEqualTo(code)
        assertThat(failure.errorField).isEqualTo(field)
    }
}
