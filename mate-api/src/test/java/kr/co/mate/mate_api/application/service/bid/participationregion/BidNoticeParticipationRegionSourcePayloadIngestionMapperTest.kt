package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeFailure
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseErrorCode
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionParseFailure
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeParticipationRegionSourcePayloadIngestionMapperTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("원문 item 배열은 insert command의 item count로 변환되고 애플리케이션 시간대로 정규화된다")
    fun toInsertCommand_arrayItems_countsItemsAndConvertsFetchedAt() {
        val command =
            ingestCommand(
                payloadJson =
                    jsonMapper.readTree(
                        """{"response":{"body":{"items":{"item":[{"id":1},{"id":2}]}}}}""",
                    ),
                fetchedAt = OffsetDateTime.parse("2026-07-11T00:00:00Z"),
            )

        val result =
            command.toInsertCommand(
                processingJobId = 10,
                savedAt = OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
                zoneId = ZoneId.of("Asia/Seoul"),
            )

        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-07-11T09:00:00+09:00"))
    }

    @Test
    @DisplayName("items 자체가 배열이면 배열 크기를 원문 item count로 변환한다")
    fun toInsertCommand_directItemsArray_countsItems() {
        val result =
            ingestCommand(
                payloadJson = jsonMapper.readTree("""{"response":{"body":{"items":[{"id":1},{"id":2},{"id":3}]}}}"""),
            ).toInsertCommand(
                processingJobId = 10,
                savedAt = OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
                zoneId = ZoneId.of("Asia/Seoul"),
            )

        assertThat(result.itemCount).isEqualTo(3)
    }

    @Test
    @DisplayName("원문 items가 없으면 item count를 0으로 변환한다")
    fun toInsertCommand_missingItems_returnsZeroItemCount() {
        val result =
            ingestCommand(payloadJson = jsonMapper.readTree("""{"response":{"body":{}}}""")).toInsertCommand(
                processingJobId = 10,
                savedAt = OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
                zoneId = ZoneId.of("Asia/Seoul"),
            )

        assertThat(result.itemCount).isZero()
    }

    @Test
    @DisplayName("parser 실패는 persistence 실패 command의 모든 원문 필드를 보존한다")
    fun toNormalizeFailure_parseFailure_preservesFailureFields() {
        val result =
            NaraBidNoticeParticipationRegionParseFailure(
                itemIndex = 3,
                sourceItemKey = "R26:000:1:광주광역시",
                bidNtceNo = "R26",
                bidNtceOrd = "000",
                rawRegionName = "광주광역시",
                errorCode = NaraBidNoticeParticipationRegionParseErrorCode.MISSING_REGION_NAME,
                errorField = "prtcptPsblRgnNm",
                errorMessage = "지역명이 없습니다.",
                rawItemJson = jsonMapper.readTree("""{"bad":true}"""),
            ).toNormalizeFailure()

        assertThat(result)
            .isEqualTo(
                BidNoticeParticipationRegionNormalizeFailure(
                    itemIndex = 3,
                    sourceItemKey = "R26:000:1:광주광역시",
                    bidNtceNo = "R26",
                    bidNtceOrd = "000",
                    rawRegionName = "광주광역시",
                    errorCode = "MISSING_REGION_NAME",
                    errorField = "prtcptPsblRgnNm",
                    errorMessage = "지역명이 없습니다.",
                    rawItemJson = jsonMapper.readTree("""{"bad":true}"""),
                ),
            )
    }

    private fun ingestCommand(
        payloadJson: tools.jackson.databind.JsonNode,
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
    ): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        BidNoticeParticipationRegionSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoPrtcptPsblRgn",
            requestKey = "mapper-test",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = fetchedAt,
            requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
            collectionRunId = 1L,
            collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
        )
}
