package kr.co.mate.mate_api.application.service.bid.participationregion.job

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.RegionNameLookupResult
import kr.co.mate.mate_api.application.service.bid.participationregion.BidNoticeParticipationRegionMatcher
import kr.co.mate.mate_api.application.service.bid.participationregion.parser.NaraBidNoticeParticipationRegionPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeParticipationRegionSourcePayloadPreparationServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val collectionRunNoticePort = FakeCollectionRunNoticePort()
    private val regionNameLookupPort = FakeRegionNameLookupPort()
    private val service =
        BidNoticeParticipationRegionSourcePayloadPreparationService(
            collectionRunNoticePort = collectionRunNoticePort,
            payloadParser = NaraBidNoticeParticipationRegionPayloadParser(),
            regionMatcher = BidNoticeParticipationRegionMatcher(regionNameLookupPort),
        )

    @Test
    @DisplayName("정상 item은 원문 지역명과 정확히 일치하는 지역 ID를 가진 저장 command로 준비한다")
    fun prepare_validItem_createsNormalizeCommand() {
        regionNameLookupPort.register(region(id = 9, code = "45140", fullName = "전라북도 익산시"))
        val saved = savedPayload(payloadJson = payloadWithItems("""{"item":${validItem("전라북도 익산시")}}"""))

        val prepared = service.prepare(saved, PREPARED_AT) as BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize

        val item = prepared.command.parsedItems.single()
        assertThat(item.regionId).isEqualTo(9)
        assertThat(item.rawRegionName).isEqualTo("전라북도 익산시")
        assertThat(item.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
    }

    @Test
    @DisplayName("WINDOW 원문은 현재 수집 실행 공고에 속한 item과 판별 불가능한 실패만 남긴다")
    fun prepare_windowPayload_filtersItemsByCollectionRun() {
        collectionRunNoticePort.noticeKeys += BidNoticeSourceKey("R25BK00989566", "000")
        regionNameLookupPort.register(region(id = 9, code = "29000", fullName = "광주광역시"))
        val saved =
            savedPayload(
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                payloadJson =
                    payloadWithItems(
                        """
                        {"item":[
                          ${validItem("광주광역시")},
                          ${validItem("범위 밖 지역", bidNtceNo = "R25BK00999999")},
                          {"bidNtceOrd":"000","lmtSno":"3","prtcptPsblRgnNm":"지역명"}
                        ]}
                        """.trimIndent(),
                    ),
            )

        val prepared = service.prepare(saved, PREPARED_AT) as BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize

        assertThat(prepared.command.itemCount).isEqualTo(3)
        assertThat(prepared.command.parsedItems).hasSize(1)
        assertThat(prepared.command.itemFailures).hasSize(1)
        assertThat(collectionRunNoticePort.requestedCollectionRunIds).containsExactly(7)
    }

    @Test
    @DisplayName("현재 수집 실행 밖의 정상 item은 실패로 만들지 않고 처리 건수 계산에서 제외할 수 있게 준비한다")
    fun prepare_outOfScopeItems_keepsRawCountWithoutResultRows() {
        val saved =
            savedPayload(
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                payloadJson = payloadWithItems("""{"item":${validItem("범위 밖 지역")}}"""),
            )

        val prepared = service.prepare(saved, PREPARED_AT) as BidNoticeParticipationRegionSourcePayloadPreparedResult.Normalize

        assertThat(prepared.command.itemCount).isEqualTo(1)
        assertThat(prepared.command.parsedItems).isEmpty()
        assertThat(prepared.command.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("응답 envelope가 깨진 원문은 item 저장 없이 전체 실패 command로 준비한다")
    fun prepare_invalidEnvelope_createsBatchFailure() {
        val saved = savedPayload(payloadJson = jsonMapper.readTree("""{"response":{"body":{}}}"""))

        val prepared = service.prepare(saved, PREPARED_AT) as BidNoticeParticipationRegionSourcePayloadPreparedResult.BatchFailure

        assertThat(prepared.itemCount).isZero()
        assertThat(prepared.processedAt).isEqualTo(PREPARED_AT)
    }

    private class FakeCollectionRunNoticePort : NaraCollectionRunNoticePort {
        val noticeKeys = mutableSetOf<BidNoticeSourceKey>()
        val requestedCollectionRunIds = mutableListOf<Long>()

        override fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult =
            error("recordNotices는 준비 테스트에서 사용하지 않습니다. command=$command")

        override fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey> {
            requestedCollectionRunIds += collectionRunId
            return noticeKeys
        }
    }

    private class FakeRegionNameLookupPort : RegionNameLookupPort {
        private val results = mutableMapOf<String, MutableList<RegionNameLookupResult>>()

        fun register(result: RegionNameLookupResult) {
            results.getOrPut(result.normalizedName) { mutableListOf() }.add(result)
        }

        override fun findByNormalizedName(normalizedName: String): List<RegionNameLookupResult> = results[normalizedName].orEmpty()
    }

    private fun savedPayload(
        payloadJson: JsonNode,
        requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
    ): BidNoticeParticipationRegionSourcePayloadResult =
        BidNoticeParticipationRegionSourcePayloadResult(
            id = SOURCE_PAYLOAD_ID,
            processingJobId = 50,
            requestKey = "NARA:PARTICIPATION_REGION:20260709",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = PREPARED_AT,
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionRunId?.let { NaraCollectionRunOperation.PARTICIPATION_REGION },
            itemCount = 0,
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
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "000",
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
            validFrom = null,
            validTo = null,
        )

    private companion object {
        private const val SOURCE_PAYLOAD_ID = 100L
        private val PREPARED_AT = OffsetDateTime.parse("2026-07-09T10:00:00+09:00")
    }
}
