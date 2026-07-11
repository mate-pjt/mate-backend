package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeParticipationRegionSourcePayloadProcessingServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val sourcePayloadPort = FakeSourcePayloadPort()
    private val collectionRunNoticePort = FakeCollectionRunNoticePort()
    private val regionNameLookupPort = FakeRegionNameLookupPort()
    private val service =
        BidNoticeParticipationRegionSourcePayloadProcessingService(
            sourcePayloadPort = sourcePayloadPort,
            collectionRunNoticePort = collectionRunNoticePort,
            payloadParser = NaraBidNoticeParticipationRegionPayloadParser(),
            regionMatcher = BidNoticeParticipationRegionMatcher(regionNameLookupPort),
            writer = BidNoticeParticipationRegionSourcePayloadWriter(sourcePayloadPort),
            clock = Clock.fixed(Instant.parse("2026-07-09T01:00:00Z"), ZoneId.of("Asia/Seoul")),
        )

    @Test
    @DisplayName("RECEIVED 상태인 저장 데이터는 원문 JSON을 다시 읽어 정규화한다")
    fun process_receivedPayload_normalizesItems() {
        regionNameLookupPort.register(region(id = 9, code = "45140", fullName = "전라북도 익산시"))
        regionNameLookupPort.register(region(id = 10, code = "52140", fullName = "전북특별자치도 익산시"))
        sourcePayloadPort.savedPayload = savedPayload(payloadJson = payloadWithItems("""{"item":${validItem(regionName = "전라북도 익산시")}}"""))

        val result = service.process(100)

        val normalizedItem = sourcePayloadPort.normalizeCommand?.parsedItems?.single()
        assertThat(result.processed).isTrue()
        assertThat(result.status).isEqualTo(PROCESSED)
        assertThat(sourcePayloadPort.normalizeCommand?.sourcePayloadId).isEqualTo(100)
        assertThat(normalizedItem?.regionId).isEqualTo(9)
        assertThat(normalizedItem?.rawRegionName).isEqualTo("전라북도 익산시")
        assertThat(normalizedItem?.normalizedRegionName).isEqualTo("전라북도 익산시")
        assertThat(normalizedItem?.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("WINDOW 원문 JSON은 현재 수집 실행 공고에 속한 item만 정규화한다")
    fun process_windowPayload_normalizesOnlyItemsInCollectionRun() {
        collectionRunNoticePort.noticeKeys += BidNoticeSourceKey("R25BK00989566", "000")
        regionNameLookupPort.register(region(id = 9, code = "29000", fullName = "광주광역시"))
        sourcePayloadPort.savedPayload =
            savedPayload(
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                payloadJson =
                    payloadWithItems(
                        """
                        {"item":[
                          ${validItem(regionName = "광주광역시")},
                          ${validItem(regionName = "범위 밖 지역", bidNtceNo = "R25BK00999999")}
                        ]}
                        """.trimIndent(),
                    ),
            )

        val result = service.process(100)

        val normalizedItem = requireNotNull(sourcePayloadPort.normalizeCommand).parsedItems.single()
        assertThat(collectionRunNoticePort.requestedCollectionRunIds).containsExactly(7)
        assertThat(normalizedItem.bidNtceNo).isEqualTo("R25BK00989566")
        assertThat(normalizedItem.regionId).isEqualTo(9)
        assertThat(sourcePayloadPort.normalizeCommand?.itemCount).isEqualTo(2)
        assertThat(sourcePayloadPort.normalizeCommand?.itemFailures).isEmpty()
        assertThat(result.status).isEqualTo(PROCESSED)
    }

    @Test
    @DisplayName("WINDOW 원문 JSON이 모두 현재 수집 실행 밖이면 성공과 실패 없이 처리 완료한다")
    fun process_windowPayload_withOnlyOutOfScopeItems_completesWithoutCounts() {
        sourcePayloadPort.savedPayload =
            savedPayload(
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                payloadJson =
                    payloadWithItems(
                        """{"item":${validItem(regionName = "범위 밖 지역", bidNtceNo = "R25BK00999999")}}""",
                    ),
            )

        val result = service.process(100)

        assertThat(collectionRunNoticePort.requestedCollectionRunIds).containsExactly(7)
        assertThat(sourcePayloadPort.normalizeCommand?.parsedItems).isEmpty()
        assertThat(sourcePayloadPort.normalizeCommand?.itemFailures).isEmpty()
        assertThat(sourcePayloadPort.normalizeCommand?.itemCount).isEqualTo(1)
        assertThat(result.status).isEqualTo(PROCESSED)
    }

    @Test
    @DisplayName("WINDOW 원문 JSON은 범위 밖 파싱 실패를 제외하고 소속을 판별할 수 없는 실패는 유지한다")
    fun process_windowPayload_filtersFailuresByCollectionRunScope() {
        collectionRunNoticePort.noticeKeys += BidNoticeSourceKey("R25BK00989566", "000")
        regionNameLookupPort.register(region(id = 9, code = "29000", fullName = "광주광역시"))
        sourcePayloadPort.savedPayload =
            savedPayload(
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                payloadJson =
                    payloadWithItems(
                        """
                        {"item":[
                          ${validItem(regionName = "광주광역시")},
                          {"bidNtceNo":"R25BK00999999","bidNtceOrd":"000","lmtSno":"2"},
                          {"bidNtceOrd":"000","lmtSno":"3","prtcptPsblRgnNm":"지역명"}
                        ]}
                        """.trimIndent(),
                    ),
            )

        service.process(100)

        val normalizeCommand = requireNotNull(sourcePayloadPort.normalizeCommand)
        assertThat(normalizeCommand.parsedItems).hasSize(1)
        assertThat(normalizeCommand.itemFailures).hasSize(1)
        assertThat(normalizeCommand.itemFailures.single().bidNtceNo).isNull()
        assertThat(normalizeCommand.itemCount).isEqualTo(3)
    }

    @Test
    @DisplayName("이미 처리된 저장 데이터는 중복 event나 recovery 재진입에서 건너뛴다")
    fun process_processedPayload_skips() {
        sourcePayloadPort.savedPayload = savedPayload(status = PROCESSED)

        val result = service.process(100)

        assertThat(result.processed).isFalse()
        assertThat(result.status).isEqualTo(PROCESSED)
        assertThat(sourcePayloadPort.normalizeCommand).isNull()
    }

    @Test
    @DisplayName("응답 envelope가 깨진 저장 데이터는 batch 실패로 상태를 갱신한다")
    fun process_invalidEnvelope_marksBatchFailed() {
        sourcePayloadPort.savedPayload = savedPayload(payloadJson = jsonMapper.readTree("""{"response":{"body":{}}}"""))

        val result = service.process(100)

        assertThat(result.processed).isTrue()
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.FAILED)
        assertThat(sourcePayloadPort.markFailedCommand?.id).isEqualTo(100)
    }

    @Test
    @DisplayName("지역 매칭 중 예상하지 못한 오류가 발생하면 원문 JSON을 FAILED로 전환한다")
    fun process_unexpectedMatchingFailure_marksBatchFailed() {
        regionNameLookupPort.failure = IllegalStateException("lookup unavailable")
        sourcePayloadPort.savedPayload = savedPayload()

        val result = service.process(100)

        assertThat(result.processed).isTrue()
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.FAILED)
        assertThat(sourcePayloadPort.markFailedCommand?.id).isEqualTo(100)
        assertThat(sourcePayloadPort.markFailedCommand?.itemCount).isEqualTo(1)
        assertThat(sourcePayloadPort.markFailedCommand?.errorMessage)
            .isEqualTo("참가가능지역 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다.")
    }

    private class FakeSourcePayloadPort : BidNoticeParticipationRegionSourcePayloadPort {
        var savedPayload: BidNoticeParticipationRegionSourcePayloadResult? = null
        var normalizeCommand: BidNoticeParticipationRegionNormalizeCommand? = null
        var markFailedCommand: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand? = null

        override fun insertIfAbsent(
            command: BidNoticeParticipationRegionSourcePayloadInsertCommand,
        ): BidNoticeParticipationRegionSourcePayloadResult = error("insertIfAbsent는 processing 테스트에서 사용하지 않습니다. command=$command")

        override fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult? = savedPayload?.takeIf { it.id == id }

        override fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult {
            normalizeCommand = command

            return BidNoticeParticipationRegionNormalizeResult(
                sourcePayloadId = command.sourcePayloadId,
                requestKey = savedPayload?.requestKey ?: "",
                status = PROCESSED,
                itemCount = command.itemCount,
                succeededItemCount = command.parsedItems.size,
                failedItemCount = command.itemFailures.size,
                normalizedRegionCount = command.parsedItems.size,
            )
        }

        override fun markBatchFailed(
            command: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand,
        ): BidNoticeParticipationRegionSourcePayloadResult {
            markFailedCommand = command

            return requireNotNull(savedPayload).copy(
                status = BidNoticeParticipationRegionSourcePayloadStatus.FAILED,
                itemCount = command.itemCount,
                succeededItemCount = 0,
                failedItemCount = command.itemCount,
                errorMessage = command.errorMessage,
            )
        }
    }

    private class FakeCollectionRunNoticePort : NaraCollectionRunNoticePort {
        val noticeKeys = mutableSetOf<BidNoticeSourceKey>()
        val requestedCollectionRunIds = mutableListOf<Long>()

        override fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult =
            error("recordNotices는 참가가능지역 원문 JSON 처리 service 테스트에서 사용하지 않습니다. command=$command")

        override fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey> {
            requestedCollectionRunIds += collectionRunId
            return noticeKeys
        }
    }

    private class FakeRegionNameLookupPort : RegionNameLookupPort {
        private val resultsByNormalizedName = mutableMapOf<String, MutableList<RegionNameLookupResult>>()
        var failure: RuntimeException? = null

        fun register(result: RegionNameLookupResult) {
            resultsByNormalizedName.getOrPut(result.normalizedName) { mutableListOf() }.add(result)
        }

        override fun findByNormalizedName(normalizedName: String): List<RegionNameLookupResult> {
            failure?.let { throw it }
            return resultsByNormalizedName[normalizedName].orEmpty()
        }
    }

    private fun savedPayload(
        status: BidNoticeParticipationRegionSourcePayloadStatus = RECEIVED,
        payloadJson: JsonNode = payloadWithItems("""{"item":${validItem(regionName = "광주광역시")}}"""),
        requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
    ): BidNoticeParticipationRegionSourcePayloadResult =
        BidNoticeParticipationRegionSourcePayloadResult(
            id = 100,
            requestKey = "NARA:PARTICIPATION_REGION:20260709",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("""{"inqryBgnDt":"202607090000","inqryEndDt":"202607092359"}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-09T10:00:00+09:00"),
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
            status = status,
            itemCount = 1,
            succeededItemCount = 0,
            failedItemCount = 0,
            errorMessage = null,
            duplicate = false,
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

    private fun validItem(
        regionName: String,
        bidNtceNo: String = "R25BK00989566",
        bidNtceOrd: String = "000",
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "$bidNtceOrd",
          "lmtSno": "1",
          "prtcptPsblRgnNm": "$regionName"
        }
        """.trimIndent()

    private fun region(
        id: Long,
        code: String,
        fullName: String,
    ): RegionNameLookupResult =
        RegionNameLookupResult(
            regionId = id,
            regionCode = code,
            regionFullName = fullName,
            regionActive = true,
            matchedName = fullName,
            normalizedName = fullName,
            nameType = "OFFICIAL_FULL_NAME",
        )
}
