package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.participationregion.event.ParticipationRegionSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEvent
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeParticipationRegionSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val sourcePayloadPort = FakeSourcePayloadPort()
    private val eventPublisher = CapturingEventPublisher()
    private val service =
        BidNoticeParticipationRegionSourcePayloadIngestionService(
            sourcePayloadPort = sourcePayloadPort,
            eventPublisher = eventPublisher,
            clock = Clock.fixed(Instant.parse("2026-07-09T01:00:00Z"), ZoneId.of("Asia/Seoul")),
        )

    @Test
    @DisplayName("신규 참가가능지역 원문 JSON을 저장하면 commit 이후 처리할 이벤트를 발행한다")
    fun ingest_newPayload_publishesEvent() {
        val result = service.ingest(command())

        assertThat(sourcePayloadPort.insertCommand?.requestKey).isEqualTo("NARA:PARTICIPATION_REGION:20260709")
        assertThat(sourcePayloadPort.insertCommand?.collectionOperation).isEqualTo(NaraCollectionRunOperation.PARTICIPATION_REGION)
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED)
        assertThat(result.duplicate).isFalse()

        val event = eventPublisher.events.single() as MateEvent<*>
        assertThat(event.payload).isInstanceOf(ParticipationRegionSourcePayloadReceivedPayload::class.java)
        assertThat((event.payload as ParticipationRegionSourcePayloadReceivedPayload).sourcePayloadId).isEqualTo(100)
    }

    @Test
    @DisplayName("중복 requestKey면 이미 처리 중인 저장 데이터일 수 있으므로 이벤트를 다시 발행하지 않는다")
    fun ingest_duplicatePayload_doesNotPublishEvent() {
        sourcePayloadPort.duplicate = true

        val result = service.ingest(command())

        assertThat(result.duplicate).isTrue()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("WINDOW 조회는 수집 실행 id와 작업 종류가 모두 필요하다")
    fun ingest_windowWithoutCollectionContext_throwsMateException() {
        assertThatThrownBy {
            service.ingest(command().copy(collectionRunId = null, collectionOperation = null))
        }.isInstanceOf(MateException::class.java)

        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("BID_NOTICE 조회는 공고번호와 공고차수가 모두 필요하다")
    fun ingest_bidNoticeWithoutBidKey_throwsMateException() {
        assertThatThrownBy {
            service.ingest(
                command().copy(
                    requestScope = BidNoticeParticipationRegionRequestScope.BID_NOTICE,
                    collectionRunId = null,
                    collectionOperation = null,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("참가가능지역 원문 JSON에는 PARTICIPATION_REGION 이외 작업을 연결할 수 없다")
    fun ingest_withDifferentCollectionOperation_throwsMateException() {
        assertThatThrownBy {
            service.ingest(command().copy(collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(MateException::class.java)

        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    private class FakeSourcePayloadPort : BidNoticeParticipationRegionSourcePayloadPort {
        var insertCommand: BidNoticeParticipationRegionSourcePayloadInsertCommand? = null
        var duplicate: Boolean = false

        override fun insertIfAbsent(
            command: BidNoticeParticipationRegionSourcePayloadInsertCommand,
        ): BidNoticeParticipationRegionSourcePayloadResult {
            insertCommand = command

            return result(
                requestKey = command.requestKey,
                requestParams = command.requestParams,
                payloadJson = command.payloadJson,
                fetchedAt = command.fetchedAt,
                duplicate = duplicate,
            )
        }

        override fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult? =
            error("findById는 ingest 테스트에서 사용하지 않습니다. id=$id")

        override fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult =
            error("normalize는 ingest 테스트에서 사용하지 않습니다. command=$command")

        override fun markBatchFailed(
            command: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand,
        ): BidNoticeParticipationRegionSourcePayloadResult = error("markBatchFailed는 ingest 테스트에서 사용하지 않습니다. command=$command")

        private fun result(
            requestKey: String,
            requestParams: JsonNode,
            payloadJson: JsonNode,
            fetchedAt: OffsetDateTime,
            duplicate: Boolean,
        ): BidNoticeParticipationRegionSourcePayloadResult =
            BidNoticeParticipationRegionSourcePayloadResult(
                id = 100,
                requestKey = requestKey,
                bidNtceNo = null,
                bidNtceOrd = null,
                requestParams = requestParams,
                payloadJson = payloadJson,
                fetchedAt = fetchedAt,
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                status = BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED,
                itemCount = 1,
                succeededItemCount = 0,
                failedItemCount = 0,
                errorMessage = null,
                duplicate = duplicate,
            )
    }

    private class CapturingEventPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events += event
        }

        override fun publishEvent(event: ApplicationEvent) {
            events += event
        }
    }

    private fun command(): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        BidNoticeParticipationRegionSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoPrtcptPsblRgn",
            requestKey = "NARA:PARTICIPATION_REGION:20260709",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("""{"inqryBgnDt":"202607090000","inqryEndDt":"202607092359"}"""),
            payloadJson = payloadWithItems("""{"item":${validItem(regionName = "전라북도 익산시")}}"""),
            fetchedAt = OffsetDateTime.parse("2026-07-09T10:00:00+09:00"),
            requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
            collectionRunId = 7,
            collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
        )

    private fun payloadWithItems(itemsJson: String): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                "body": {"items": $itemsJson}
              }
            }
            """.trimIndent(),
        )

    private fun validItem(regionName: String): String =
        """
        {
          "bidNtceNo": "R25BK00989566",
          "bidNtceOrd": "000",
          "lmtSno": "1",
          "prtcptPsblRgnNm": "$regionName"
        }
        """.trimIndent()
}
