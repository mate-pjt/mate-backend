package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeParticipationRegionSourcePayloadPersistenceAdapter::class, TestcontainersConfiguration::class)
class BidNoticeParticipationRegionSourcePayloadPersistenceAdapterTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var port: BidNoticeParticipationRegionSourcePayloadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_regions RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_operations RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("원문 JSON 저장 데이터는 requestKey 기준으로 멱등 저장된다")
    fun insertIfAbsent_sameRequestKey_returnsDuplicateWithoutOverwrite() {
        val inserted = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        val duplicate =
            port.insertIfAbsent(
                insertCommand(
                    requestKey = REQUEST_KEY,
                    itemCount = 99,
                    payloadJson = json("""{"changed":true}"""),
                ),
            )

        assertThat(inserted.duplicate).isFalse()
        assertThat(inserted.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED)
        assertThat(inserted.itemCount).isEqualTo(2)
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.id).isEqualTo(inserted.id)
        assertThat(duplicate.itemCount).isEqualTo(2)
        assertThat(duplicate.payloadJson.path("changed").isMissingNode).isTrue()
        assertThat(rowCount("bid_notice_participation_region_source_payloads")).isEqualTo(1)
    }

    @Test
    @DisplayName("WINDOW 원문 JSON은 기준 공고번호 없이 수집 실행 정보를 저장한다")
    fun insertIfAbsent_windowRequest_savesCollectionRunContextWithoutBidNoticeKey() {
        val collectionRunId = insertCollectionRun()

        val inserted =
            port.insertIfAbsent(
                insertCommand(
                    requestKey = "$REQUEST_KEY:window",
                    itemCount = 2,
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                ),
            )
        val row = findSourcePayloadRow(inserted.id)

        assertThat(inserted.bidNtceNo).isNull()
        assertThat(inserted.bidNtceOrd).isNull()
        assertThat(inserted.requestScope).isEqualTo(BidNoticeParticipationRegionRequestScope.WINDOW)
        assertThat(inserted.collectionRunId).isEqualTo(collectionRunId)
        assertThat(inserted.collectionOperation).isEqualTo(NaraCollectionRunOperation.PARTICIPATION_REGION)
        assertThat(row["request_scope"]).isEqualTo("WINDOW")
        assertThat(row["collection_run_id"]).isEqualTo(collectionRunId)
        assertThat(row["collection_operation"]).isEqualTo("PARTICIPATION_REGION")
    }

    @Test
    @DisplayName("정상 item은 공고별 참가가능지역으로 저장하고 원문 JSON을 PROCESSED로 완료한다")
    fun normalize_validItems_persistsParticipationRegionsAndProcessedStatus() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        insertBidNotice(BID_NTCE_NO, BID_NTCE_ORD)

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(0, rawRegionName = "광주광역시", normalizedRegionName = "광주광역시"),
                            normalizeItem(1, limitSequenceNo = 2, rawRegionName = "공고서 참조", normalizedRegionName = "공고서참조"),
                        ),
                    itemCount = 2,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.normalizedRegionCount).isEqualTo(2)
        assertThat(participationRegionRows().map { it["raw_region_name"] })
            .containsExactly("광주광역시", "공고서 참조")
        assertThat(participationRegionRows().map { it["mapping_status"] })
            .containsExactly("UNMATCHED", "UNMATCHED")
    }

    @Test
    @DisplayName("WINDOW 범위 밖 item은 원문 건수에 남기고 성공과 실패 0건의 PROCESSED 상태로 완료한다")
    fun normalize_windowOutOfScopeItems_preservesRawItemCountAndReturnsProcessed() {
        val collectionRunId = insertCollectionRun()
        val sourcePayload =
            port.insertIfAbsent(
                insertCommand(
                    requestKey = REQUEST_KEY,
                    itemCount = 2,
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                ),
            )

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items = emptyList(),
                    itemCount = 2,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED)
        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
        assertThat(rowCount("bid_notice_participation_region_failures")).isZero()
    }

    @Test
    @DisplayName("정규화는 파싱 실패와 공고 누락을 기록하고 PARTIALLY_PROCESSED 상태를 계산한다")
    fun normalize_failures_persistsFailuresAndPartialStatus() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 3))
        insertBidNotice(BID_NTCE_NO, BID_NTCE_ORD)

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(0, rawRegionName = "광주광역시"),
                            normalizeItem(1, bidNtceNo = "MISSING", rawRegionName = "전라북도 익산시"),
                        ),
                    failures =
                        listOf(
                            BidNoticeParticipationRegionNormalizeFailure(
                                itemIndex = 2,
                                sourceItemKey = null,
                                bidNtceNo = BID_NTCE_NO,
                                bidNtceOrd = BID_NTCE_ORD,
                                rawRegionName = null,
                                errorCode = "MISSING_REGION_NAME",
                                errorField = "prtcptPsblRgnNm",
                                errorMessage = "region name is required",
                                rawItemJson = json("""{"bad":true}"""),
                            ),
                        ),
                    itemCount = 3,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.PARTIALLY_PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(rowCount("bid_notice_participation_regions")).isEqualTo(1)
        assertThat(failureRows().map { it["error_code"] })
            .containsExactly("BID_NOTICE_NOT_FOUND", "MISSING_REGION_NAME")
        assertThat(failureRows().first()["raw_region_name"]).isEqualTo("전라북도 익산시")
    }

    @Test
    @DisplayName("응답 전체를 파싱할 수 없으면 원문 JSON을 FAILED로 기록한다")
    fun markBatchFailed_invalidEnvelope_marksFailedWithCountsAndMessage() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 0))

        val result =
            port.markBatchFailed(
                BidNoticeParticipationRegionSourcePayloadMarkFailedCommand(
                    id = sourcePayload.id,
                    processedAt = PROCESSED_AT,
                    itemCount = 2,
                    errorMessage = "invalid response envelope",
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.FAILED)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(result.errorMessage).isEqualTo("invalid response envelope")
        assertThat(processedAtMatches(sourcePayload.id, PROCESSED_AT)).isTrue()
    }

    private fun insertCommand(
        requestKey: String,
        itemCount: Int,
        payloadJson: JsonNode = payloadJson(),
        bidNtceNo: String? = BID_NTCE_NO,
        bidNtceOrd: String? = BID_NTCE_ORD,
        requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
    ): BidNoticeParticipationRegionSourcePayloadInsertCommand =
        BidNoticeParticipationRegionSourcePayloadInsertCommand(
            source = "NARA",
            operation = "getBidPblancListInfoPrtcptPsblRgn",
            requestKey = requestKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            requestParams = json("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = SAVED_AT,
            itemCount = itemCount,
            savedAt = SAVED_AT,
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
        )

    private fun normalizeCommand(
        sourcePayloadId: Long,
        items: List<BidNoticeParticipationRegionNormalizeItem>,
        failures: List<BidNoticeParticipationRegionNormalizeFailure> = emptyList(),
        itemCount: Int,
    ): BidNoticeParticipationRegionNormalizeCommand =
        BidNoticeParticipationRegionNormalizeCommand(
            sourcePayloadId = sourcePayloadId,
            parsedItems = items,
            itemFailures = failures,
            itemCount = itemCount,
            normalizedAt = PROCESSED_AT,
        )

    private fun normalizeItem(
        itemIndex: Int,
        bidNtceNo: String = BID_NTCE_NO,
        bidNtceOrd: String = BID_NTCE_ORD,
        limitSequenceNo: Int? = itemIndex + 1,
        rawRegionName: String,
        normalizedRegionName: String = rawRegionName.replace(" ", ""),
    ): BidNoticeParticipationRegionNormalizeItem =
        BidNoticeParticipationRegionNormalizeItem(
            itemIndex = itemIndex,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceItemKey = "$bidNtceNo:$bidNtceOrd:${limitSequenceNo ?: -1}:$rawRegionName",
            limitSequenceNo = limitSequenceNo,
            rawRegionName = rawRegionName,
            normalizedRegionName = normalizedRegionName,
            regionId = null,
            mappingStatus = BidNoticeParticipationRegionMappingStatus.UNMATCHED,
            rawItemJson = json("""{"itemIndex":$itemIndex,"regionName":"$rawRegionName"}"""),
        )

    private fun insertBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, ?, ?, 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
            bidNtceNo,
            bidNtceOrd,
            "테스트 공고",
        )
    }

    private fun insertCollectionRun(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key,
                collection_mode,
                window_start,
                window_end,
                status,
                started_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "nara-20260710-participation-region",
            SAVED_AT.minusMinutes(30),
            SAVED_AT,
            SAVED_AT.minusMinutes(30),
        ) ?: error("수집 실행 테스트 데이터 id를 만들 수 없습니다.")

    private fun participationRegionRows(): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT raw_region_name, normalized_region_name, mapping_status, limit_sequence_no
            FROM bid_notice_participation_regions
            ORDER BY limit_sequence_no
            """.trimIndent(),
        )

    private fun failureRows(): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT item_index, error_code, raw_region_name
            FROM bid_notice_participation_region_failures
            ORDER BY item_index
            """.trimIndent(),
        )

    private fun findSourcePayloadRow(id: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_participation_region_source_payloads WHERE id = ?",
            id,
        )

    private fun processedAtMatches(
        id: Long,
        processedAt: OffsetDateTime,
    ): Boolean =
        jdbcTemplate.queryForObject(
            "SELECT processed_at = ? FROM bid_notice_participation_region_source_payloads WHERE id = ?",
            Boolean::class.java,
            processedAt,
            id,
        ) ?: false

    private fun rowCount(tableName: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private fun payloadJson(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {"items": {"item": []}}
              }
            }
            """.trimIndent(),
        )

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    private companion object {
        private const val REQUEST_KEY = "NARA:PARTICIPATION_REGION:TEST"
        private const val BID_NTCE_NO = "R25BK00989566"
        private const val BID_NTCE_ORD = "000"
        private val SAVED_AT = OffsetDateTime.parse("2026-07-10T10:00:00+09:00")
        private val PROCESSED_AT = OffsetDateTime.parse("2026-07-10T10:01:00+09:00")
    }
}
