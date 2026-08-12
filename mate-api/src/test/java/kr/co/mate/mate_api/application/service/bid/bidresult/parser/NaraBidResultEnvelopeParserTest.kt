package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidResultEnvelopeParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser = NaraBidResultEnvelopeParser(NaraBidResultItemContainerReader())

    @Test
    @DisplayName("legacy wrapper의 단건 item을 HAS_ROWS로 파싱한다")
    fun parse_legacySingleItem_returnsHasRowsEnvelope() {
        val result = parser.parse(payload(items = "{\"id\":1}", totalCount = 1), 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.HAS_ROWS)
        assertThat(envelope.items).hasSize(1)
    }

    @Test
    @DisplayName("공식 items 배열을 원문 순서대로 파싱한다")
    fun parse_directItemsArray_preservesOrder() {
        val result =
            parser.parse(
                payload(items = "[{\"id\":2},{\"id\":1}]", totalCount = 2, directItems = true),
                1,
                100,
            )

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.items.map { it.path("id").intValue() }).containsExactly(2, 1)
    }

    @Test
    @DisplayName("공식 items 배열의 마지막 부분 page를 HAS_ROWS로 파싱한다")
    fun parse_partialLastPage_returnsHasRowsEnvelope() {
        val result =
            parser.parse(
                payload(items = "[{\"id\":101},{\"id\":102}]", totalCount = 102, pageNo = 2, directItems = true),
                2,
                100,
            )

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.pageNo).isEqualTo(2)
        assertThat(envelope.numOfRows).isEqualTo(100)
        assertThat(envelope.totalCount).isEqualTo(102)
        assertThat(envelope.items).hasSize(2)
    }

    @Test
    @DisplayName("resultCode 00의 빈 공식 items 배열은 정상 NO_ROWS다")
    fun parse_successWithEmptyDirectItems_returnsNoRowsEnvelope() {
        val result = parser.parse(payload(items = "[]", totalCount = 0, directItems = true), 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.NO_ROWS)
        assertThat(envelope.items).isEmpty()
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
    @DisplayName("resultCode 03의 빈 공식 items 배열은 정상 NO_ROWS다")
    fun parse_noDataWithEmptyDirectItems_returnsNoRowsEnvelope() {
        val json =
            jsonMapper.readTree(
                """{"response":{"header":{"resultCode":"03"},"body":{"pageNo":1,"numOfRows":100,"totalCount":0,"items":[]}}}""",
            )

        val result = parser.parse(json, 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.NO_ROWS)
        assertThat(envelope.items).isEmpty()
    }

    @Test
    @DisplayName("resultCode 03의 비어 있지 않은 공식 items 배열은 batch failure다")
    fun parse_noDataWithDirectItem_returnsInvalidEnvelope() {
        val json =
            jsonMapper.readTree(
                """{"response":{"header":{"resultCode":"03"},"body":{"items":[{"id":1}]}}}""",
            )

        val result = parser.parse(json, 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("resultCode 03의 pagination이 요청과 다르면 batch failure다")
    fun parse_noDataWithPageMismatch_returnsInvalidEnvelope() {
        val json =
            jsonMapper.readTree(
                """{"response":{"header":{"resultCode":"03"},"body":{"pageNo":2,"numOfRows":100,"totalCount":0,"items":[]}}}""",
            )

        val result = parser.parse(json, 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.pageNo")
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
    @DisplayName("빈 items 객체는 기존 0건 wrapper 호환을 유지한다")
    fun parse_emptyItemsObjectWithZeroTotal_returnsNoRowsEnvelope() {
        val result = parser.parse(payload(items = "{}", totalCount = 0, directItems = true), 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.NO_ROWS)
        assertThat(envelope.items).isEmpty()
    }

    @Test
    @DisplayName("정확한 빈 legacy item wrapper는 기존 NO_ROWS 호환을 유지한다")
    fun parse_exactEmptyLegacyItemWrapper_returnsNoRowsEnvelope() {
        val result = parser.parse(payload(items = "[]", totalCount = 0), 1, 100)

        val envelope = (result as NaraBidResultEnvelopeParseResult.Success).envelope
        assertThat(envelope.status).isEqualTo(NaraBidResultEnvelopeStatus.NO_ROWS)
        assertThat(envelope.items).isEmpty()
    }

    @Test
    @DisplayName("item 없이 unknown field가 있는 items 객체는 totalCount 0이어도 batch failure다")
    fun parse_unknownItemsObjectWithZeroTotal_returnsInvalidEnvelope() {
        val result =
            parser.parse(
                payload(items = "{\"bidNtceNo\":\"R26BK00000001\"}", totalCount = 0, directItems = true),
                1,
                100,
            )

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("item 외 field가 추가된 legacy wrapper는 batch failure다")
    fun parse_legacyWrapperWithExtraField_returnsInvalidEnvelope() {
        val result =
            parser.parse(
                payload(items = "{\"item\":[],\"unexpected\":1}", totalCount = 0, directItems = true),
                1,
                100,
            )

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("direct items 객체를 단건 item으로 추측하지 않는다")
    fun parse_directItemsObject_returnsInvalidEnvelope() {
        val result = parser.parse(payload(items = "{\"id\":1}", totalCount = 1, directItems = true), 1, 100)

        assertFailure(result, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
    }

    @Test
    @DisplayName("items와 legacy item의 scalar는 batch failure다")
    fun parse_scalarItemContainers_returnInvalidEnvelope() {
        val direct = parser.parse(payload(items = "1", totalCount = 1, directItems = true), 1, 100)
        val legacy = parser.parse(payload(items = "true", totalCount = 1), 1, 100)

        assertFailure(direct, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
        assertFailure(legacy, NaraBidResultParseErrorCode.INVALID_ENVELOPE, "response.body.items")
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
        directItems: Boolean = false,
    ) = jsonMapper.readTree(
        """{"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"pageNo":$pageNo,"numOfRows":$numOfRows,"totalCount":$totalCount,"items":${if (directItems) items else "{\"item\":$items}"}}}}""",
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
