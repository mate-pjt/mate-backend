package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeResultScalarNormalizerTest {
    private val reader = NaraBidResultFieldReader()
    private val support = NaraBidResultNormalizerSupport(reader, BidNoticeResultSourceVersionSelector(reader))
    private val failing = FailingNormalizer(support)
    private val opening = OpeningSummaryNormalizer(support)
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `유찰 상세는 discriminator와 선택 사유를 정규화한다`() {
        val item =
            failing.normalize(context(FAILING_OPERATION), 3, json("""{"opengRsltDivNm":"유찰","nobidRsn":" 무응찰 "}"""))
                as NaraBidResultFailingItem

        assertThat(item.itemIndex).isEqualTo(3)
        assertThat(item.reason).isEqualTo("무응찰")
        assertThat(item.key.rebidNo).isEqualTo("001")
    }

    @Test
    fun `유찰 상세 discriminator가 다르면 공식 오류로 거부한다`() {
        val exception =
            assertThrows<NaraBidResultItemParseException> {
                failing.normalize(context(FAILING_OPERATION), 0, json("""{"opengRsltDivNm":"재입찰"}"""))
            }

        assertThat(exception.errorCode).isEqualTo(NaraBidResultParseErrorCode.UNEXPECTED_OPERATION_VALUE)
    }

    @Test
    fun `개찰 요약의 세 공식 진행 상태를 구분한다`() {
        val values =
            listOf(
                "개찰완료" to "업체",
                "유찰" to null,
                "재입찰" to null,
            ).map { (progress, company) ->
                val companyField = company?.let { ",\"opengCorpInfo\":\"$it\"" }.orEmpty()
                opening.normalize(
                    context(OPENING_OPERATION),
                    0,
                    json("""{"progrsDivCdNm":"$progress","opengDt":"2026-08-12 09:00:00"$companyField}"""),
                )
                    as NaraBidResultOpeningSummaryItem
            }

        assertThat(values.map { it.progress }).containsExactly(
            NaraBidResultOpeningProgress.OPENED,
            NaraBidResultOpeningProgress.FAILED,
            NaraBidResultOpeningProgress.REBID,
        )
    }

    @Test
    fun `개찰완료에 1위 업체가 없거나 진행 상태가 미지원이면 거부한다`() {
        listOf(
            """{"progrsDivCdNm":"개찰완료","opengDt":"2026-08-12 09:00:00"}""",
            """{"progrsDivCdNm":"진행중","opengDt":"2026-08-12 09:00:00"}""",
        ).forEach { value ->
            assertThrows<NaraBidResultItemParseException> { opening.normalize(context(OPENING_OPERATION), 0, json(value)) }
        }
    }

    private fun json(extra: String) =
        mapper.readTree(
            """{"bidNtceNo":"R26BK00000001","bidNtceOrd":"000","bidClsfcNo":"1","rbidNo":"001",${extra.removePrefix(
                "{",
            ).removeSuffix("}")}}""",
        )

    private fun context(operation: BidNoticeResultSourceOperation) =
        NaraBidResultItemNormalizationContext(operation, BidType.CONSTRUCTION, BidNoticeResultRequestScope.BID_NOTICE, NOW)

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val FAILING_OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING
        val OPENING_OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
    }
}
