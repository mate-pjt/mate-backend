package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageResponseKind
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.OffsetDateTime

class NaraCollectionCoverageMetadataParserTest {
    private val json = JsonMapper.builder().build()
    private val parser = NaraCollectionCoverageMetadataParser()

    @Test fun `strict KST source minutes become UTC half open interval`() {
        val result = parser.prepare(command())!!
        assertThat(result.windowStart).isEqualTo(Instant.parse("2026-09-09T00:00:00Z"))
        assertThat(result.windowEndExclusive).isEqualTo(Instant.parse("2026-09-09T00:30:00Z"))
        assertThat(result.invalidReason).isNull()
    }

    @Test fun `missing metadata is not a successful zero page`() {
        assertThat(parser.prepare(command(payload = "{}"))!!.invalidReason).isEqualTo(NaraCollectionCoverageReason.MALFORMED_METADATA)
        assertThat(parser.prepare(command(params = "{}"))!!.invalidReason).isEqualTo(NaraCollectionCoverageReason.MALFORMED_METADATA)
    }

    @Test fun `source error and false no data are rejected`() {
        assertThat(
            parser.prepare(command(payload = payload("99", "[]", 0)))!!.invalidReason,
        ).isEqualTo(NaraCollectionCoverageReason.SOURCE_ERROR)
        assertThat(
            parser.prepare(command(payload = payload("03", "[]", 1)))!!.invalidReason,
        ).isEqualTo(NaraCollectionCoverageReason.RESPONSE_MISMATCH)
        assertThat(parser.prepare(command(payload = payload("03", "[]", 0)))!!.invalidReason).isNull()
    }

    @Test fun `fingerprint ignores object order and preserves actual changed values`() {
        val first = parser.prepare(command(payload = payload("00", "[{\"bidNtceNo\":\"N1\",\"bidNtceOrd\":\"00\"}]", 1)))!!
        val reordered = parser.prepare(command(payload = payload("00", "[{\"bidNtceOrd\":\"00\",\"bidNtceNo\":\"N1\"}]", 1)))!!
        val changed = parser.prepare(command(payload = payload("00", "[{\"bidNtceNo\":\"N2\",\"bidNtceOrd\":\"00\"}]", 1)))!!
        assertThat(first.payloadFingerprint).isEqualTo(reordered.payloadFingerprint).isNotEqualTo(changed.payloadFingerprint)
    }

    @Test fun `explicit no data preserves absent response page size as null`() {
        val response = """{"response":{"header":{"resultCode":"03"}}}"""
        val result = parser.prepare(command(payload = response))!!
        assertThat(result.responseKind).isEqualTo(NaraCollectionCoverageResponseKind.EXPLICIT_NO_DATA)
        assertThat(result.totalCount).isZero()
        assertThat(result.responsePage).isNull()
        assertThat(result.responsePageSize).isNull()
        assertThat(result.invalidReason).isNull()
        val secondPage =
            command(
                payload = response,
                params = """{"inqryDiv":"1","pageNo":2,"numOfRows":2,"inqryBgnDt":"202609090900","inqryEndDt":"202609090929"}""",
            )
        assertThat(parser.prepare(secondPage)!!.invalidReason).isEqualTo(NaraCollectionCoverageReason.RESPONSE_MISMATCH)
    }

    @Test fun `strict resource guards reject depth node and byte limits before acceptance`() {
        val depth = json.createObjectNode()
        var current = depth
        repeat(66) { current = current.putObject("nested") }
        val many = json.createArrayNode()
        repeat(250_001) { many.add(0) }
        val large = json.createObjectNode().put("text", "가".repeat(6_000_000))
        listOf(depth, many, large).forEach { node ->
            val error = assertThrows<MateException> { parser.prepare(command().copy(payloadJson = node)) }
            assertThat(error.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.PAYLOAD_LIMIT_EXCEEDED)
        }
    }

    @Test fun `normal full page with 1000 rows and 148 Korean fields fits preparation bounds`() {
        val rows = json.createArrayNode()
        repeat(1_000) { row ->
            val item = rows.addObject().put("bidNtceNo", "N-$row").put("bidNtceOrd", "00")
            repeat(146) { field -> item.put("field$field", "공고 상세 안내 한글 자료 $row-$field") }
        }
        val response = json.createObjectNode()
        val envelope = response.putObject("response")
        envelope.putObject("header").put("resultCode", "00")
        envelope
            .putObject("body")
            .put("pageNo", 1)
            .put("numOfRows", 1_000)
            .put("totalCount", 1_000)
            .set("items", rows)
        val request =
            command().copy(
                payloadJson = response,
                requestParams =
                    json.readTree(
                        """{"inqryDiv":"1","pageNo":1,"numOfRows":1000,"inqryBgnDt":"202609090900","inqryEndDt":"202609090929"}""",
                    ),
            )
        val metadata = parser.prepare(request)!!
        assertThat(metadata.invalidReason).isNull()
        assertThat(metadata.rowIdentities).hasSize(1_000)
    }

    private fun command(
        payload: String = payload("00", "[]", 0),
        params: String = """{"inqryDiv":"1","pageNo":1,"numOfRows":2,"inqryBgnDt":"202609090900","inqryEndDt":"202609090929"}""",
    ) = BidNoticeListSourcePayloadIngestCommand(
        "NARA",
        NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
        SourceCollectionMode.INCREMENTAL,
        "parser",
        json.readTree(params),
        json.readTree(payload),
        OffsetDateTime.parse("2026-09-09T00:31:00Z"),
        1,
        NaraCollectionRunOperation.BID_NOTICE_LIST,
    )

    private fun payload(
        code: String,
        items: String,
        total: Int,
    ) = """{"response":{"header":{"resultCode":"$code"},"body":{"pageNo":1,"numOfRows":2,"totalCount":$total,"items":$items}}}"""
}
