package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountBusinessTypePolicy
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountBatchFailure
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountParseResult
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeBaseAmountSourcePayloadPreparationServiceTest {
    private val sourcePayloadPort = mock(BidNoticeBaseAmountSourcePayloadPort::class.java)
    private val parser = mock(NaraBidNoticeBaseAmountPayloadParser::class.java)
    private val service =
        BidNoticeBaseAmountSourcePayloadPreparationService(
            sourcePayloadPort,
            parser,
            BidNoticeBaseAmountBusinessTypePolicy(),
            BidNoticeBaseAmountPreparationPolicy(),
        )

    @Test
    @DisplayName("응답 전체 실패는 item 정규화를 시도하지 않고 배치 실패 결과로 준비한다")
    fun prepare_batchFailure_returnsBatchFailureContract() {
        val saved = saved(itemCount = 17)
        `when`(sourcePayloadPort.findComponentDefinitions()).thenReturn(emptyList())
        `when`(
            parser.parse(
                saved.payloadJson,
                saved.sourceOperation,
                saved.businessType,
                saved.requestScope,
                saved.requestedBidNtceNo,
                saved.requestedBidNtceOrd,
                saved.fetchedAt,
                emptyList(),
            ),
        ).thenReturn(
            NaraBidNoticeBaseAmountParseResult(
                items = emptyList(),
                failures = emptyList(),
                candidates = emptyList(),
                excludedItemCount = 0,
                batchFailure = NaraBidNoticeBaseAmountBatchFailure("REMOTE_ERROR", "resultCode", "원격 오류"),
                envelope = null,
            ),
        )

        val result = service.prepare(saved, PREPARED_AT)

        assertThat(result).isInstanceOfSatisfying(BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure::class.java) {
            assertThat(it.itemCount).isEqualTo(17)
            assertThat(it.errorMessage).contains("REMOTE_ERROR", "resultCode", "원격 오류")
            assertThat(it.processedAt).isEqualTo(PREPARED_AT)
        }
    }

    @Test
    @DisplayName("저장된 itemCount와 파싱 결과 건수가 다르면 원문 계약 위반으로 영구 실패한다")
    fun prepare_itemCountMismatch_throwsPermanentFailure() {
        val saved = saved(itemCount = 1)
        `when`(sourcePayloadPort.findComponentDefinitions()).thenReturn(emptyList())
        `when`(
            parser.parse(
                saved.payloadJson,
                saved.sourceOperation,
                saved.businessType,
                saved.requestScope,
                saved.requestedBidNtceNo,
                saved.requestedBidNtceOrd,
                saved.fetchedAt,
                emptyList(),
            ),
        ).thenReturn(
            NaraBidNoticeBaseAmountParseResult(
                items = emptyList(),
                failures = emptyList(),
                candidates = emptyList(),
                excludedItemCount = 0,
                batchFailure = null,
                envelope = null,
            ),
        )

        assertThatThrownBy { service.prepare(saved, PREPARED_AT) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("itemCount=1")
            .hasMessageContaining("parsedItemCount=0")
    }

    private fun saved(itemCount: Int) =
        BidNoticeBaseAmountSourcePayloadResult(
            id = 41L,
            processingJobId = 42L,
            collectionRunId = 43L,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            requestKey = "base-amount-preparation",
            requestParams = JSON_MAPPER.readTree("{}"),
            targetBidNoticeId = null,
            requestedBidNtceNo = null,
            requestedBidNtceOrd = null,
            itemCount = itemCount,
            payloadJson = JSON_MAPPER.readTree("{}"),
            fetchedAt = PREPARED_AT.minusMinutes(1),
        )

    private companion object {
        private val JSON_MAPPER = JsonMapper.builder().build()
        private val PREPARED_AT = OffsetDateTime.parse("2026-07-27T14:00:00+09:00")
    }
}
