package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BidNoticeListSourcePayloadPreparationServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-07-15T00:00:00Z"), ZoneOffset.UTC)
    private val service = BidNoticeListSourcePayloadPreparationService(NaraBidNoticeListPayloadParser(), clock)

    @Test
    @DisplayName("응답 전체 오류는 영구 예외가 아니라 원자적 실패 확정용 준비 결과로 만든다")
    fun prepare_invalidEnvelope_returnsBatchFailure() {
        val result = service.prepare(sourcePayload(payload = "{}", itemCount = 3), BidType.CONSTRUCTION)

        assertThat(result).isInstanceOf(BidNoticeListSourcePayloadPreparedResult.BatchFailure::class.java)
        val failure = result as BidNoticeListSourcePayloadPreparedResult.BatchFailure
        assertThat(failure.itemCount).isEqualTo(3)
        assertThat(failure.errorMessage).contains("INVALID_ENVELOPE")
    }

    @Test
    @DisplayName("저장된 item 수와 준비 결과 수가 다르면 시스템 불변식 오류로 중단한다")
    fun prepare_itemCountMismatch_throwsPermanentException() {
        val payload =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "OK"},
                "body": {"items": {"item": [{}]}}
              }
            }
            """.trimIndent()

        assertThatThrownBy { service.prepare(sourcePayload(payload = payload, itemCount = 2), BidType.CONSTRUCTION) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    private fun sourcePayload(
        payload: String,
        itemCount: Int,
    ): BidNoticeListSourcePayloadResult =
        BidNoticeListSourcePayloadResult(
            id = 11L,
            processingJobId = 101L,
            requestKey = "request-key",
            payloadJson = jsonMapper.readTree(payload),
            itemCount = itemCount,
            collectionRunId = null,
            collectionOperation = null,
            duplicate = true,
        )
}
