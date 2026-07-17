package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeLicenseLimitSourcePayloadPreparationServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val collectionRunNoticePort = FakeCollectionRunNoticePort()
    private val service =
        BidNoticeLicenseLimitSourcePayloadPreparationService(
            collectionRunNoticePort,
            NaraBidNoticeLicenseLimitPayloadParser(),
        )

    @Test
    @DisplayName("응답 전체 오류는 영구 예외가 아니라 원자적 실패 확정용 준비 결과로 만든다")
    fun prepare_invalidEnvelope_returnsBatchFailure() {
        val result = service.prepare(savedPayload(payload = "{}", itemCount = 3), PREPARED_AT)

        assertThat(result).isInstanceOf(BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure::class.java)
        val failure = result as BidNoticeLicenseLimitSourcePayloadPreparedResult.BatchFailure
        assertThat(failure.itemCount).isEqualTo(3)
        assertThat(failure.errorMessage).contains("INVALID_ENVELOPE")
        assertThat(failure.processedAt).isEqualTo(PREPARED_AT)
    }

    @Test
    @DisplayName("저장된 item 수와 파싱 결과 수가 다르면 시스템 불변식 오류로 중단한다")
    fun prepare_itemCountMismatch_throwsPermanentException() {
        assertThatThrownBy {
            service.prepare(savedPayload(payload = payload(validItem()), itemCount = 2), PREPARED_AT)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("parsedItemCount=1")
    }

    @Test
    @DisplayName("WINDOW 원문은 현재 실행 공고와 판별 불가능한 실패만 남기고 범위 밖 item은 제외한다")
    fun prepare_windowPayload_filtersByCollectionRunScope() {
        collectionRunNoticePort.noticeKeys += BidNoticeSourceKey("IN-SCOPE", "00")
        val saved =
            savedPayload(
                payload =
                    payload(
                        validItem("IN-SCOPE"),
                        validItem("OUT-OF-SCOPE"),
                        """{"bidNtceOrd":"00","lmtGrpNo":"1","lmtSno":"1"}""",
                        """{"bidNtceNo":"OUT-OF-SCOPE","bidNtceOrd":"00","lmtGrpNo":"1","lmtSno":"1"}""",
                    ),
                itemCount = 4,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = 7L,
            )

        val prepared = service.prepare(saved, PREPARED_AT) as BidNoticeLicenseLimitSourcePayloadPreparedResult.Normalize

        assertThat(prepared.command.itemCount).isEqualTo(4)
        assertThat(prepared.command.parsedItems).extracting<String> { it.bidNtceNo }.containsExactly("IN-SCOPE")
        assertThat(prepared.command.itemFailures).hasSize(1)
        assertThat(collectionRunNoticePort.requestedRunIds).containsExactly(7L)
    }

    @Test
    @DisplayName("WINDOW 원문에 LICENSE_LIMIT가 아닌 작업명이 있으면 영구 불변식 오류로 중단한다")
    fun prepare_windowPayloadWithWrongOperation_throwsPermanentException() {
        val saved =
            savedPayload(
                payload = payload(validItem()),
                itemCount = 1,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = 7L,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
            )

        assertThatThrownBy { service.prepare(saved, PREPARED_AT) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @Test
    @DisplayName("WINDOW 원문에 수집 실행 ID가 없으면 영구 불변식 오류로 중단한다")
    fun prepare_windowPayloadWithoutCollectionRun_throwsPermanentException() {
        val saved =
            savedPayload(
                payload = payload(validItem()),
                itemCount = 1,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = null,
                collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            )

        assertThatThrownBy { service.prepare(saved, PREPARED_AT) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    private fun savedPayload(
        payload: String,
        itemCount: Int,
        requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? =
            collectionRunId?.let { NaraCollectionRunOperation.LICENSE_LIMIT },
    ): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = 11L,
            processingJobId = 101L,
            requestKey = "request-key",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("{}"),
            payloadJson = jsonMapper.readTree(payload),
            fetchedAt = PREPARED_AT,
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
            itemCount = itemCount,
        )

    private fun payload(vararg items: String): String =
        """
        {
          "response": {
            "header": {"resultCode": "00", "resultMsg": "OK"},
            "body": {"items": {"item": [${items.joinToString(",")}]}}
          }
        }
        """.trimIndent()

    private fun validItem(bidNtceNo: String = "IN-SCOPE"): String =
        """
        {
          "bidNtceNo":"$bidNtceNo",
          "bidNtceOrd":"00",
          "lmtGrpNo":"1",
          "lmtSno":"1",
          "lcnsLmtNm":"건축공사업/0001"
        }
        """.trimIndent()

    private class FakeCollectionRunNoticePort : NaraCollectionRunNoticePort {
        val noticeKeys = mutableSetOf<BidNoticeSourceKey>()
        val requestedRunIds = mutableListOf<Long>()

        override fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey> {
            requestedRunIds += collectionRunId
            return noticeKeys
        }

        override fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult =
            error("호출되지 않습니다. command=$command")
    }

    private companion object {
        private val PREPARED_AT = OffsetDateTime.parse("2026-07-15T10:00:00+09:00")
    }
}
