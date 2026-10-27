package kr.co.mate.mate_api.application.service.bid.purchaseitem.parser

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidNoticePurchaseItemPayloadParserTest {
    private val mapper = JsonMapper.builder().build()
    private val parser = NaraBidNoticePurchaseItemPayloadParser()
    private val target =
        PurchaseItemTargetRecord(
            id = 11L,
            collectionRunId = 7L,
            bidNoticeId = 3L,
            bidNtceNo = "20260807001",
            bidNtceOrd = "00",
            businessType = BidType.GOODS,
            directRequestKey = "direct-key",
            outcome = BidNoticePurchaseItemTargetOutcome.PENDING,
            expectedDirectPayloadCount = null,
        )

    @Test
    @DisplayName("Window 페이지는 target 행, 실패 행, 범위 밖 행의 건수를 보존한다")
    fun parse_windowMixedRows_preservesItemAccounting() {
        val payload =
            json(
                """
                {"response":{"body":{"items":{"item":[
                  {"bidNtceNo":"20260807001","bidNtceOrd":"00","bsnsDivNm":"물품","bidClsfcNo":"1","prdctSno":"1","qty":"1,200.50","uprc":"30.00","dlvryCndtnNm":"분할 납품 가능"},
                  {"bidNtceNo":"20260807001","bidNtceOrd":"00","bsnsDivNm":"물품","bidClsfcNo":"1","prdctSno":"0"},
                  {"bidNtceNo":"OUTSIDE","bidNtceOrd":"00","bidClsfcNo":"2","prdctSno":"1"}
                ]}}}}
                """.trimIndent(),
            )

        val result = parser.parse(payload, BidType.GOODS, NaraBidNoticeQueryType.REGISTERED_AT, listOf(target), null)

        assertThat(result.itemCount).isEqualTo(3)
        assertThat(result.rows).hasSize(1)
        val row = result.rows.single()
        assertThat(row.targetId).isEqualTo(target.id)
        assertThat(row.quantity).isEqualByComparingTo("1200.50")
        assertThat(row.unitPrice).isEqualByComparingTo("30.00")
        assertThat(row.deliveryCondition).isEqualTo("분할 납품 가능")
        assertThat(result.failures).hasSize(1)
        val failure = result.failures.single()
        assertThat(failure.errorCode).isEqualTo("PURCHASE_ITEM_SOURCE_KEY_INVALID")
        assertThat(failure.targetId).isEqualTo(target.id)
        assertThat(result.excludedCount).isEqualTo(1)
    }

    @Test
    @DisplayName("단건 페이지의 공고번호가 target과 다르면 제외하지 않고 item 실패로 남긴다")
    fun parse_directTargetMismatch_recordsTargetFailure() {
        val payload =
            json(
                """{"response":{"body":{"items":{"item":{"bidNtceNo":"OTHER","bidNtceOrd":"00","bidClsfcNo":"1","prdctSno":"1"}}}}}""",
            )

        val result = parser.parse(payload, BidType.GOODS, NaraBidNoticeQueryType.BID_NOTICE_NO, listOf(target), target.id)

        assertThat(result.rows).isEmpty()
        assertThat(result.excludedCount).isZero()
        assertThat(result.failures).hasSize(1)
        val failure = result.failures.single()
        assertThat(failure.targetId).isEqualTo(target.id)
        assertThat(failure.errorCode).isEqualTo("PURCHASE_ITEM_TARGET_MISMATCH")
    }

    @Test
    @DisplayName("정상 0건 단건 응답은 실패 없이 itemCount 0으로 해석한다")
    fun parse_directNoRows_returnsEmptySuccessfulPage() {
        val payload = json("""{"response":{"body":{"items":{}}}}""")

        val result = parser.parse(payload, BidType.GOODS, NaraBidNoticeQueryType.BID_NOTICE_NO, listOf(target), target.id)

        assertThat(result.itemCount).isZero()
        assertThat(result.rows).isEmpty()
        assertThat(result.failures).isEmpty()
        assertThat(result.excludedCount).isZero()
    }

    @Test
    @DisplayName("items.item이 배열이나 객체가 아니면 페이지 전체를 신뢰할 수 없는 오류다")
    fun parse_invalidEnvelope_throwsPermanentPageError() {
        val payload = json("""{"response":{"body":{"items":{"item":"invalid"}}}}""")

        assertThatThrownBy {
            parser.parse(payload, BidType.GOODS, NaraBidNoticeQueryType.REGISTERED_AT, listOf(target), null)
        }.isInstanceOf(PurchaseItemEnvelopeException::class.java)
    }

    @Test
    @DisplayName("규격의 길이와 다국어 내용은 보존하고 기존 앞뒤 공백과 빈값 정규화만 적용한다")
    fun parse_specificationBoundaries_preservesNormalizedContents() {
        val values = listOf("x".repeat(2000), "x".repeat(2001), "x".repeat(2791), "규격 日本語 café 🔧\n".repeat(300))
        (values.map { "  $it  " } + listOf(null, "", " \t\n ")).forEach { input ->
            val item =
                mapper
                    .createObjectNode()
                    .put("bidNtceNo", target.bidNtceNo)
                    .put("bidNtceOrd", target.bidNtceOrd)
                    .put("bidClsfcNo", "1")
                    .put("prdctSno", "1")
            if (input == null) item.putNull("prdctSpecNm") else item.put("prdctSpecNm", input)
            val payload = json("""{"response":{"body":{"items":{"item":$item}}}}""")

            val result = parser.parse(payload, BidType.GOODS, NaraBidNoticeQueryType.BID_NOTICE_NO, listOf(target), target.id)

            assertThat(result.failures).isEmpty()
            assertThat(result.excludedCount).isZero()
            assertThat(result.itemCount).isEqualTo(1)
            assertThat(result.rows.single().specification).isEqualTo(input?.trim()?.takeIf { it.isNotEmpty() })
        }
    }

    private fun json(value: String) = mapper.readTree(value)
}
