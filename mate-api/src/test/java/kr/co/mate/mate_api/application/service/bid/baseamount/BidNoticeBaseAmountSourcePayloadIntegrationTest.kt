package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 이 테스트는 migration이 넣은 A값 구성요소 정의를 기준 데이터로 쓴다.
 * 수집 작업·실행 표를 TRUNCATE CASCADE로 비우는 다른 테스트와 DB를 같이 쓰면, 그 정리가 원문 표를 거쳐 정의까지 지운다.
 * 그래서 Context 구성이 같은 다른 테스트와 DB를 나눠 쓰지 않도록 이 테스트만의 Context(=DB)를 쓴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["mate.test.isolated-context=bid-notice-base-amount-source-payload"])
class BidNoticeBaseAmountSourcePayloadIntegrationTest {
    @Autowired
    private lateinit var ingestionService: BidNoticeBaseAmountSourcePayloadIngestionService

    @Autowired
    private lateinit var noticePort: BidNoticePersistencePort

    @Autowired
    private lateinit var coordinator: NaraSourcePayloadJobCoordinator

    @Autowired
    private lateinit var collectionTargetPort: BidNoticeBaseAmountCollectionTargetPort

    @Autowired
    private lateinit var collectionStatePort: BidNoticeBaseAmountCollectionStatePort

    @Autowired
    private lateinit var officialValuePort: BidNoticeBaseAmountOfficialValuePort

    @Autowired
    private lateinit var reviewService: BidNoticeAValueComponentReviewService

    @Autowired
    private lateinit var reprocessService: BidNoticeAValueComponentReprocessService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("DELETE FROM bid_notice_user_publication_requirements")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amount_collection_run_targets")
        jdbcTemplate.execute("DELETE FROM bid_notice_a_value_components")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amounts")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amount_collection_states")
        jdbcTemplate.execute("DELETE FROM bid_notice_a_values")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amount_source_payload_failures")
        jdbcTemplate.execute(
            """
            DELETE FROM bid_notice_a_value_component_reprocess_requests
            WHERE component_definition_id IN (
                SELECT id FROM bid_notice_a_value_component_definitions
                WHERE source_amount_field = 'futureCost'
            )
            """.trimIndent(),
        )
        jdbcTemplate.execute("DELETE FROM bid_notice_a_value_component_definitions WHERE source_amount_field = 'futureCost'")
        jdbcTemplate.execute("DELETE FROM bid_notice_a_value_component_definitions WHERE review_status = 'NEEDS_REVIEW'")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amount_source_payloads")
        jdbcTemplate.execute("DELETE FROM bid_notice_source_payloads")
        jdbcTemplate.execute("DELETE FROM bid_notice_base_amount_collection_failure_events")
        jdbcTemplate.execute("DELETE FROM nara_source_payload_processing_jobs")
        jdbcTemplate.execute("DELETE FROM nara_collection_run_notices")
        jdbcTemplate.execute("DELETE FROM nara_collection_run_operations")
        jdbcTemplate.execute("DELETE FROM nara_collection_runs")
        jdbcTemplate.execute("DELETE FROM bid_notices")
    }

    @Test
    @DisplayName("기초금액 원문은 공통 Job으로 접수된 뒤 기초금액과 A 현재 상태를 원자적으로 확정한다")
    fun ingestAndProcess_baseAmount_completesCommonJobAndCurrentState() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-${UUID.randomUUID()}"

        val result =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    payloadJson = successPayload(),
                ),
            )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(result.duplicate).isFalse()
        assertThat(result.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(result.receivedItemCount).isOne()
        assertThat(findJobStatus(jobId)).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED.name)
        assertThat(findJobCount(jobId, "succeeded_item_count")).isOne()
        assertThat(findJobCount(jobId, "failed_item_count")).isZero()
        assertThat(findJobCount(jobId, "excluded_item_count")).isZero()
        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(1_000_000L)
        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("PUBLISHED")
        assertThat(findAStatus(bidNoticeId)).isEqualTo("PUBLISHED")
        assertThat(findIncludedAComponentSum(bidNoticeId)).isEqualTo(2_800L)
        completeOperation(collectionRunId)
        val duplicate =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    payloadJson = emptyPayload(),
                ),
            )
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.sourcePayloadId).isEqualTo(result.sourcePayloadId)
        assertThat(duplicate.status).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(duplicate.receivedItemCount).isOne()
        verify(dispatcher, times(1)).dispatch(jobId)
    }

    @Test
    @DisplayName("원문 저장이 실패하면 같은 transaction에서 먼저 만든 공통 Job도 rollback된다")
    fun ingest_payloadInsertFailure_rollsBackCommonJob() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        val invalidNoticeNo = "R".repeat(21)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        assertThatThrownBy {
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = invalidNoticeNo,
                    requestedBidNtceOrd = "000",
                    payloadJson = emptyPayload(),
                ),
            )
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(countByRequestKey("nara_source_payload_processing_jobs", requestKey)).isZero()
        assertThat(countByRequestKey("bid_notice_base_amount_source_payloads", requestKey)).isZero()
    }

    @Test
    @DisplayName("단건 기초금액 정상 0건은 확인 시각과 다음 10분 일정을 같은 finalizer transaction에서 갱신한다")
    fun process_targetedEmptyBaseAmount_updatesRecheckLifecycle() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        val ingestionResult =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = SAVED_AT,
                    payloadJson = emptyPayload(),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("UNCHECKED")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_checked_at")).isEqualTo(SAVED_AT)
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT)
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(ingestionResult.sourcePayloadId)
    }

    @Test
    @DisplayName("단건 기초금액 00 정상 0건은 확인 시각과 다음 10분 일정을 같은 finalizer transaction에서 갱신한다")
    fun process_targetedNormalZeroBaseAmount_updatesRecheckLifecycle() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        val ingestionResult =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = SAVED_AT,
                    payloadJson = normalZeroPayload(),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("UNCHECKED")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_checked_at")).isEqualTo(SAVED_AT)
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT)
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(ingestionResult.sourcePayloadId)
    }

    @Test
    @DisplayName("완전 단건 snapshot 시각은 item 입력시각이 아니라 payload fetchedAt을 사용한다")
    fun process_targetedSingle_recordsPayloadFetchedAtAsCompleteSnapshot() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        val fetchedAt = SAVED_AT.plusMinutes(5)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        val ingestionResult =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = collectionRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = fetchedAt,
                    payloadJson = successPayload(),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(fetchedAt)
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(ingestionResult.sourcePayloadId)
    }

    @Test
    @DisplayName("WINDOW 응답은 정상 1건이어도 완전 단건 snapshot 증거를 기록하지 않는다")
    fun process_windowSingle_doesNotRecordCompleteSnapshot() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-window-${UUID.randomUUID()}"

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                payloadJson = successPayload(),
            ),
        )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(1_000_000L)
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isNull()
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isNull()
    }

    @Test
    @DisplayName("물품 WINDOW가 공사 공고를 포함하면 정합성 오류로 거부하고 공식 값을 저장하지 않는다")
    fun process_goodsWindowForConstructionNotice_rejectsWithoutOfficialValue() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-business-mismatch-${UUID.randomUUID()}"

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                businessType = BidType.GOODS,
                payloadJson = goodsPayload(),
            ),
        )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(countOfficialValues(bidNoticeId)).isZero()
        assertThat(findJobStatus(jobId)).isNotEqualTo(NaraSourcePayloadJobStatus.PROCESSED.name)
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역 원천 분류 0은 별도 CLASSIFICATION 금액으로 저장된다")
    fun process_classificationZero_preservesOfficialAmount(bidType: BidType) {
        val bidNoticeId = insertBidNotice(bidType = bidType)
        insertInitialStates(bidNoticeId, bidType)
        val run = insertCollectionRun()
        val key = "classification-zero-${UUID.randomUUID()}"
        ingestionService.ingest(command(key, run, businessType = bidType, payloadJson = goodsPayload(classifiedItem("000", 12345))))
        coordinator.process(findJobId(key))
        assertThat(findJobCount(findJobId(key), "succeeded_item_count")).isOne()
        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("0")
        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(12345L)
    }

    @Test
    @DisplayName("단가계약 물품의 소수 기초금액은 값 손실 없이 저장되고 공식 값으로 다시 읽힌다")
    fun process_goodsDecimalBaseAmount_storesAndReadsExactValue() {
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)

        ingestAndProcessGoodsWindow(
            insertCollectionRun(),
            goodsPayload(
                classifiedItem("1", 1_000_000L).replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"1578.86\""),
                classifiedItem("2", 1_000_000L).replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"12.345\""),
                classifiedItem("3", 2_000_000L),
            ),
        )

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2", "3")
        assertThat(findClassificationAmountText(bidNoticeId, "1")).isEqualTo("1578.86")
        assertThat(findClassificationAmountText(bidNoticeId, "2")).isEqualTo("12.345")
        assertThat(findClassificationAmountText(bidNoticeId, "3")).isEqualTo("2000000")
        val readBack =
            officialValuePort
                .lockValues(listOf(bidNoticeId))
                .values
                .associate { it.identity.bidClassificationNo to it.baseAmount.toString() }
        assertThat(readBack).containsExactlyInAnyOrderEntriesOf(mapOf("1" to "1578.86", "2" to "12.345", "3" to "2000000"))
    }

    @Test
    @DisplayName("요청 단계에서 허용한 가장 긴 숫자(1E-997)가 든 원문도 JSONB에 저장한 뒤 다시 읽어 처리를 끝낸다")
    fun process_longestAllowedNumberInPayload_storesAndReadsBack() {
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        val decimalMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
        // 기본 mapper는 1E-997을 double 0.0으로 바꾸므로 원문 문자열을 BigDecimal mapper로 직접 읽는다.
        val item = classifiedItem("1", 1_000_000L).replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"1578.86\",\"edge\":1E-997")
        val payload =
            decimalMapper.readTree(
                """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":1,"numOfRows":100,"totalCount":1,"items":{"item":[$item]}}}}""",
            )
        val requestKey = "base-amount-goods-window-${UUID.randomUUID()}"

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = insertCollectionRun(),
                businessType = BidType.GOODS,
                payloadJson = payload,
            ),
        )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(findJobStatus(jobId)).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED.name)
        assertThat(findClassificationAmountText(bidNoticeId, "1")).isEqualTo("1578.86")
        val storedEdge =
            jdbcTemplate.queryForObject(
                "SELECT (payload_json #>> '{response,body,items,item,0,edge}')::numeric FROM bid_notice_base_amount_source_payloads WHERE request_key = ?",
                BigDecimal::class.java,
                requestKey,
            )
        assertThat(storedEdge?.compareTo(BigDecimal("1E-997"))).isZero()
    }

    @Test
    @DisplayName("물품 WINDOW는 관찰하지 않은 기존 분류를 삭제하지 않는다")
    fun process_goodsWindow_preservesUnobservedClassification() {
        val firstRunId = insertCollectionRun()
        val secondRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)

        ingestAndProcessGoodsWindow(
            firstRunId,
            goodsPayload(classifiedItem("001", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        ingestAndProcessGoodsWindow(
            secondRunId,
            goodsPayload(classifiedItem("1", 1_100_000L, "2026-07-25 09:10:00")),
        )

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2")
        assertThat(findClassificationAmount(bidNoticeId, "1")).isEqualTo(1_100_000L)
        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_000_000L)
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isNull()
    }

    @Test
    @DisplayName("완전한 물품 단건 응답은 미관찰 분류를 삭제하고 fetchedAt 증거를 기록한다")
    fun process_completeGoodsBidNotice_replacesWholeSetAndRecordsEvidence() {
        val seedRunId = insertCollectionRun()
        val targetRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        val requestKey = automaticRequestKey(targetRunId, bidNoticeId)
        insertAutomaticSnapshot(targetRunId, bidNoticeId, requestKey, BidType.GOODS)

        val result =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = targetRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = SAVED_AT.plusMinutes(10),
                    businessType = BidType.GOODS,
                    payloadJson = goodsPayload(classifiedItem("1", 1_100_000L, "2026-07-25 09:10:00")),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1")
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isNotNull()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(result.sourcePayloadId)
    }

    @Test
    @DisplayName("오래된 complete가 더 최신 값을 반영해도 최신 complete에서 삭제된 분류는 비활성을 유지한다")
    fun process_olderCompleteWithNewerValue_preservesLatestMembershipDeletion() {
        val initialRunId = insertCollectionRun()
        val latestRunId = insertCollectionRun()
        val delayedRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessCompleteGoodsBidNotice(
            initialRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(10),
            classifiedItem("1", 1_000_000L),
            classifiedItem("2", 2_000_000L),
        )
        ingestAndProcessCompleteGoodsBidNotice(
            latestRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(30),
            classifiedItem("1", 1_100_000L, "2026-07-25 09:10:00"),
        )
        val deletedAt = requireNotNull(findClassificationDeletedAt(bidNoticeId, "2"))

        ingestAndProcessCompleteGoodsBidNotice(
            delayedRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(20),
            classifiedItem("2", 2_200_000L, "2026-07-25 09:30:00"),
        )

        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_200_000L)
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isEqualTo(deletedAt)
        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(30))
    }

    @Test
    @DisplayName("최신 complete 이력 후 오래된 WINDOW에서 처음 본 분류는 비활성으로 생성한다")
    fun process_olderWindowAfterComplete_insertsNewClassificationInactive() {
        val completeRunId = insertCollectionRun()
        val delayedRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessCompleteGoodsBidNotice(
            completeRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(30),
            classifiedItem("1", 1_000_000L),
        )

        ingestAndProcessGoodsWindow(
            delayedRunId,
            goodsPayload(classifiedItem("2", 2_000_000L, "2026-07-25 09:30:00")),
        )

        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_000_000L)
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isNotNull()
        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1")
    }

    @Test
    @DisplayName("complete 이력 전 처음 본 분류는 활성으로 생성한다")
    fun process_firstClassificationBeforeComplete_insertsActive() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)

        ingestAndProcessGoodsWindow(
            collectionRunId,
            goodsPayload(classifiedItem("1", 1_000_000L)),
        )

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1")
        assertThat(findClassificationDeletedAt(bidNoticeId, "1")).isNull()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["2026-07-25 09:20:00", "2026-07-25 09:30:00"])
    @DisplayName("최신 complete보다 새로운 WINDOW는 값 version이 오래되거나 같아도 삭제된 분류 membership을 복원한다")
    fun process_newerWindowWithNonNewerValue_restoresDeletedMembership(sourceInputAt: String) {
        val seedRunId = insertCollectionRun()
        val completeRunId = insertCollectionRun()
        val windowRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L, "2026-07-25 09:30:00")),
        )
        ingestAndProcessCompleteGoodsBidNotice(
            completeRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(30),
            classifiedItem("1", 1_100_000L, "2026-07-25 09:10:00"),
        )

        ingestAndProcessGoodsWindow(
            windowRunId,
            goodsPayload(classifiedItem("2", 9_999_999L, sourceInputAt)),
            SAVED_AT.plusMinutes(31),
        )

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2")
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isNull()
        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_000_000L)
        assertThat(findClassificationSourceInputAt(bidNoticeId, "2"))
            .isEqualTo(OffsetDateTime.parse("2026-07-25T09:30:00+09:00"))
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(30))
    }

    @Test
    @DisplayName("최신 complete보다 새로운 WINDOW에서 처음 본 분류는 활성으로 생성한다")
    fun process_newerWindowAfterComplete_insertsNewClassificationActive() {
        val completeRunId = insertCollectionRun()
        val windowRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessCompleteGoodsBidNotice(
            completeRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(30),
            classifiedItem("1", 1_000_000L),
        )

        ingestAndProcessGoodsWindow(
            windowRunId,
            goodsPayload(classifiedItem("3", 3_000_000L, "2026-07-25 09:30:00")),
            SAVED_AT.plusMinutes(31),
        )

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "3")
        assertThat(findClassificationDeletedAt(bidNoticeId, "3")).isNull()
        assertThat(findClassificationAmount(bidNoticeId, "3")).isEqualTo(3_000_000L)
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0])
    @DisplayName("complete보다 오래되거나 같은 WINDOW는 최신 값을 반영해도 기존·신규 분류 membership을 비활성으로 유지한다")
    fun process_nonNewerWindow_preservesInactiveMembershipWhileApplyingNewerValue(fetchedAtOffsetMinutes: Int) {
        val seedRunId = insertCollectionRun()
        val completeRunId = insertCollectionRun()
        val windowRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        ingestAndProcessCompleteGoodsBidNotice(
            completeRunId,
            bidNoticeId,
            SAVED_AT.plusMinutes(30),
            classifiedItem("1", 1_100_000L, "2026-07-25 09:10:00"),
        )

        ingestAndProcessGoodsWindow(
            windowRunId,
            goodsPayload(
                classifiedItem("2", 2_200_000L, "2026-07-25 09:40:00"),
                classifiedItem("3", 3_000_000L, "2026-07-25 09:40:00"),
            ),
            SAVED_AT.plusMinutes(30L + fetchedAtOffsetMinutes),
        )

        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_200_000L)
        assertThat(findClassificationSourceInputAt(bidNoticeId, "2"))
            .isEqualTo(OffsetDateTime.parse("2026-07-25T09:40:00+09:00"))
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isNotNull()
        assertThat(findClassificationDeletedAt(bidNoticeId, "3")).isNotNull()
        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(30))
    }

    @Test
    @DisplayName("item 실패가 있는 물품 단건 응답은 기존 분류와 complete evidence를 보존한다")
    fun process_incompleteGoodsBidNotice_preservesWholeSetAndEvidence() {
        val seedRunId = insertCollectionRun()
        val targetRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        val requestKey = automaticRequestKey(targetRunId, bidNoticeId)
        insertAutomaticSnapshot(targetRunId, bidNoticeId, requestKey, BidType.GOODS)

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = targetRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                businessType = BidType.GOODS,
                payloadJson = goodsPayload(classifiedItem("1", 1_100_000L), classifiedItem("invalid", 3_000_000L)),
            ),
        )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2")
        assertThat(findJobCount(jobId, "failed_item_count")).isOne()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isNull()
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isNull()
    }

    @Test
    @DisplayName("물품 정상 0건 단건 응답은 기존 분류를 보존하고 complete evidence만 갱신한다")
    fun process_emptyGoodsBidNotice_preservesValuesAndRecordsEvidence() {
        val seedRunId = insertCollectionRun()
        val targetRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        val requestKey = automaticRequestKey(targetRunId, bidNoticeId)
        insertAutomaticSnapshot(targetRunId, bidNoticeId, requestKey, BidType.GOODS)

        val result =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = targetRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = SAVED_AT.plusMinutes(10),
                    businessType = BidType.GOODS,
                    payloadJson = emptyPayload(),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(result.sourcePayloadId)
    }

    @Test
    @DisplayName("물품 00 정상 0건 단건 응답은 기존 분류를 보존하고 complete evidence만 갱신한다")
    fun process_normalZeroGoodsBidNotice_preservesValuesAndRecordsEvidence() {
        val seedRunId = insertCollectionRun()
        val targetRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(bidType = BidType.GOODS)
        insertInitialStates(bidNoticeId, BidType.GOODS)
        ingestAndProcessGoodsWindow(
            seedRunId,
            goodsPayload(classifiedItem("1", 1_000_000L), classifiedItem("2", 2_000_000L)),
        )
        val requestKey = automaticRequestKey(targetRunId, bidNoticeId)
        insertAutomaticSnapshot(targetRunId, bidNoticeId, requestKey, BidType.GOODS)

        val result =
            ingestionService.ingest(
                command(
                    requestKey = requestKey,
                    collectionRunId = targetRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = SAVED_AT.plusMinutes(10),
                    businessType = BidType.GOODS,
                    payloadJson = normalZeroPayload(),
                ),
            )
        coordinator.process(findJobId(requestKey))

        assertThat(findActiveClassifications(bidNoticeId)).containsExactly("1", "2")
        assertThat(findClassificationAmount(bidNoticeId, "1")).isEqualTo(1_000_000L)
        assertThat(findClassificationAmount(bidNoticeId, "2")).isEqualTo(2_000_000L)
        assertThat(findClassificationDeletedAt(bidNoticeId, "1")).isNull()
        assertThat(findClassificationDeletedAt(bidNoticeId, "2")).isNull()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_checked_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isNull()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(result.sourcePayloadId)
    }

    @Test
    @DisplayName("단건 item 실패는 완전 snapshot 증거를 기록하지 않는다")
    fun process_targetedItemFailure_doesNotRecordCompleteSnapshot() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                payloadJson = unknownNoticePayload(),
            ),
        )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(findJobCount(jobId, "failed_item_count")).isOne()
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isNull()
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isNull()
    }

    @Test
    @DisplayName("A 상태 저장이 실패하면 공식 값과 collection state와 Job 완료가 함께 롤백된다")
    fun process_aStateWriteFailure_rollsBackOfficialValueCollectionStateAndJobCompletion() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-rollback-${UUID.randomUUID()}"

        ingestionService.ingest(command(requestKey, collectionRunId, payloadJson = successPayload()))
        val jobId = findJobId(requestKey)
        jdbcTemplate.execute(
            "ALTER TABLE bid_notice_a_values ADD CONSTRAINT test_mat110_a_write_failure CHECK (updated_at IS NULL) NOT VALID",
        )
        try {
            coordinator.process(jobId)
        } finally {
            jdbcTemplate.execute("ALTER TABLE bid_notice_a_values DROP CONSTRAINT test_mat110_a_write_failure")
        }

        assertThat(countOfficialValues(bidNoticeId)).isZero()
        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("UNCHECKED")
        assertThat(findAStatus(bidNoticeId)).isEqualTo("WAITING_BASE_AMOUNT")
        assertThat(findJobStatus(jobId)).isNotEqualTo(NaraSourcePayloadJobStatus.PROCESSED.name)
    }

    @Test
    @DisplayName("state와 공식 값 조회는 중복 입력을 정리하고 활성 NOTICE domain만 반환한다")
    fun findStateAndOfficialValue_duplicateIds_returnsMappedActiveNoticeValues() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-read-${UUID.randomUUID()}"

        ingestionService.ingest(command(requestKey, collectionRunId, payloadJson = successPayload()))
        coordinator.process(findJobId(requestKey))
        val sourcePayloadId = findSourcePayloadId(requestKey)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amounts (
                bid_notice_id, scope, bid_classification_no, base_amount,
                source_input_at, source_payload_id, created_at, updated_at
            ) VALUES (?, 'CLASSIFICATION', '1', 900000, ?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            SAVED_AT,
            sourcePayloadId,
            SAVED_AT,
            SAVED_AT,
        )

        val states = collectionStatePort.findAll(listOf(bidNoticeId, bidNoticeId))
        val values = officialValuePort.findNoticeValues(listOf(bidNoticeId, bidNoticeId))

        assertThat(states).hasSize(1)
        val state = states.getValue(bidNoticeId)
        assertThat(state.bidNoticeId).isEqualTo(bidNoticeId)
        assertThat(state.publicationStatus.name).isEqualTo("PUBLISHED")
        assertThat(state.lastCheckedAt).isEqualTo(SAVED_AT)
        assertThat(values).hasSize(1)
        val value = values.getValue(bidNoticeId)
        assertThat(value.bidNoticeId).isEqualTo(bidNoticeId)
        assertThat(value.identity.scope.name).isEqualTo("NOTICE")
        assertThat(value.identity.bidClassificationNo).isNull()
        assertThat(value.baseAmount).isEqualTo(1_000_000L.toBigDecimal())
        assertThat(value.sourcePayloadId).isEqualTo(sourcePayloadId)
    }

    @Test
    @DisplayName("state와 공식 값 조회는 빈 공고 ID 입력에 DB 조회 없이 빈 결과를 반환한다")
    fun findStateAndOfficialValue_emptyIds_returnsEmptyMaps() {
        assertThat(collectionStatePort.findAll(emptyList())).isEmpty()
        assertThat(officialValuePort.findNoticeValues(emptyList())).isEmpty()
    }

    @Test
    @DisplayName("재조회 기한이 지난 단건 정상 0건은 기초금액과 대기 중 A를 함께 종료한다")
    fun process_targetedEmptyAfterDeadline_exhaustsBaseAmountAndWaitingAValue() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice(SAVED_AT.minusDays(32))
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = SAVED_AT,
                payloadJson = emptyPayload(),
            ),
        )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findAStatus(bidNoticeId)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isNull()
    }

    @Test
    @DisplayName("마감일이 없는 공고의 단건 정상 0건은 개찰일을 기준으로 다음 확인을 하루 뒤로 잡는다")
    fun process_targetedEmptyWithoutBidEndDate_schedulesByOpenDate() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNoticeWithoutEndDate(SAVED_AT.minusDays(1), "000")
        insertInitialStates(bidNoticeId)
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)

        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = SAVED_AT,
                payloadJson = emptyPayload(),
            ),
        )
        coordinator.process(findJobId(requestKey))

        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("UNCHECKED")
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_checked_at")).isEqualTo(SAVED_AT)
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isEqualTo(SAVED_AT.plusDays(1))
    }

    @Test
    @DisplayName("늦게 완료된 과거 단건 Job은 이미 갱신된 재확인 일정을 뒤로 돌리지 않는다")
    fun process_olderTargetedEmptyJob_doesNotRegressLifecycle() {
        val newerCollectionRunId = insertCollectionRun()
        val olderCollectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val newerKey = automaticRequestKey(newerCollectionRunId, bidNoticeId)
        val olderKey = automaticRequestKey(olderCollectionRunId, bidNoticeId)
        val newerFetchedAt = SAVED_AT.plusMinutes(10)
        insertAutomaticSnapshot(newerCollectionRunId, bidNoticeId, newerKey)
        insertAutomaticSnapshot(olderCollectionRunId, bidNoticeId, olderKey)

        val newerIngestion =
            ingestionService.ingest(
                command(
                    requestKey = newerKey,
                    collectionRunId = newerCollectionRunId,
                    requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                    pageNo = null,
                    targetBidNoticeId = bidNoticeId,
                    requestedBidNtceNo = "R26BK000001",
                    requestedBidNtceOrd = "000",
                    fetchedAt = newerFetchedAt,
                    payloadJson = emptyPayload(),
                ),
            )
        ingestionService.ingest(
            command(
                requestKey = olderKey,
                collectionRunId = olderCollectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = SAVED_AT,
                payloadJson = emptyPayload(),
            ),
        )

        coordinator.process(findJobId(newerKey))
        coordinator.process(findJobId(olderKey))

        assertThat(findBaseLifecycleAt(bidNoticeId, "last_checked_at")).isEqualTo(newerFetchedAt)
        assertThat(findBaseLifecycleAt(bidNoticeId, "next_check_at")).isEqualTo(newerFetchedAt.plusMinutes(10))
        assertThat(findBaseLifecycleAt(bidNoticeId, "last_complete_snapshot_at")).isEqualTo(newerFetchedAt)
        assertThat(findCompleteSnapshotPayloadId(bidNoticeId)).isEqualTo(newerIngestion.sourcePayloadId)
    }

    @Test
    @DisplayName("A가 공개된 뒤 더 최신 BASE_AMOUNT의 불완전 A 정보가 와도 PUBLISHED를 낮추지 않는다")
    fun process_incompleteAAfterPublished_preservesPublishedState() {
        val initialCollectionRunId = insertCollectionRun()
        val laterCollectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val initialKey = "base-amount-published-${UUID.randomUUID()}"
        val incompleteKey = "base-amount-incomplete-${UUID.randomUUID()}"

        ingestionService.ingest(command(initialKey, initialCollectionRunId, payloadJson = successPayload()))
        coordinator.process(findJobId(initialKey))
        ingestionService.ingest(command(incompleteKey, laterCollectionRunId, payloadJson = incompleteNewerAValuePayload()))
        coordinator.process(findJobId(incompleteKey))

        assertThat(findAStatus(bidNoticeId)).isEqualTo("PUBLISHED")
        assertThat(findIncludedAComponentSum(bidNoticeId)).isEqualTo(2_800L)
    }

    @Test
    @DisplayName("기초금액은 저장하고 A 적용 여부가 없으면 BASE_AMOUNT 재확인으로 같은 입력시각의 정상 값을 복구한다")
    fun process_unknownAApplicability_rechecksBaseAmountAndRecoversAtSameSourceTime() {
        val unknownRunId = insertCollectionRun()
        val recoveryRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val unknownKey = "base-amount-applicability-unknown-${UUID.randomUUID()}"
        val recoveryKey = "base-amount-applicability-recovery-${UUID.randomUUID()}"

        ingestionService.ingest(command(unknownKey, unknownRunId, payloadJson = unknownApplicabilityPayload()))
        coordinator.process(findJobId(unknownKey))

        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("PUBLISHED")
        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(1_000_000L)
        assertThat(findAStatus(bidNoticeId)).isEqualTo("APPLICABILITY_UNKNOWN")
        assertThat(findAApplicable(bidNoticeId)).isNull()
        assertThat(findALifecycleAt(bidNoticeId, "next_check_at")).isEqualTo(SAVED_AT.plusMinutes(10))
        assertThat(
            collectionTargetPort
                .refreshLockAndFindTargets(BidNoticeBaseAmountCollectionTargetReadQuery(SAVED_AT.plusMinutes(10), 100))
                .items
                .single()
                .targetType
                .name,
        ).isEqualTo("BASE_AMOUNT")

        ingestionService.ingest(command(recoveryKey, recoveryRunId, payloadJson = successPayload()))
        coordinator.process(findJobId(recoveryKey))

        assertThat(findAStatus(bidNoticeId)).isEqualTo("PUBLISHED")
        assertThat(findAApplicable(bidNoticeId)).isTrue()
        assertThat(findALifecycleAt(bidNoticeId, "next_check_at")).isNull()
        assertThat(findIncludedAComponentSum(bidNoticeId)).isEqualTo(2_800L)
    }

    @Test
    @DisplayName("존재하지 않는 공고의 원문 item은 성공으로 세지 않고 실패 근거를 보존한다")
    fun process_unknownNotice_recordsItemFailure() {
        val collectionRunId = insertCollectionRun()
        val requestKey = "base-amount-unknown-${UUID.randomUUID()}"

        ingestionService.ingest(
            command(
                requestKey,
                collectionRunId,
                payloadJson = unknownNoticePayload(),
            ),
        )
        val jobId = findJobId(requestKey)
        coordinator.process(jobId)

        assertThat(findJobCount(jobId, "succeeded_item_count")).isZero()
        assertThat(findJobCount(jobId, "failed_item_count")).isOne()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT error_code FROM bid_notice_base_amount_source_payload_failures WHERE source_payload_id = ?",
                String::class.java,
                findSourcePayloadId(requestKey),
            ),
        ).isEqualTo("NOTICE_NOT_FOUND")
    }

    @Test
    @DisplayName("공고보다 먼저 온 금액은 실패 후 공고 upsert와 자동 재확인으로 회복한다")
    fun process_amountBeforeNotice_recoversThroughRecheck() {
        val windowStartedAt = OffsetDateTime.now().minusMinutes(3)
        val windowRun = insertCollectionRun(startedAt = windowStartedAt)
        val windowKey = "late-notice-window-${UUID.randomUUID()}"
        ingestionService.ingest(
            command(windowKey, windowRun, fetchedAt = windowStartedAt.plusMinutes(1), payloadJson = successPayload()),
        )
        val windowJob = findJobId(windowKey)
        coordinator.process(windowJob)
        assertThat(findJobCount(windowJob, "failed_item_count")).isOne()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT error_code FROM bid_notice_base_amount_source_payload_failures WHERE source_payload_id = ?",
                String::class.java,
                findSourcePayloadId(windowKey),
            ),
        ).isEqualTo("NOTICE_NOT_FOUND")
        jdbcTemplate.update("UPDATE nara_collection_runs SET status = 'COMPLETED' WHERE id = ?", windowRun)

        val now = OffsetDateTime.now()
        noticePort.upsertAll(
            listOf(
                BidNoticeUpsertCommand(
                    bidNtceNo = "R26BK000001",
                    bidNtceOrd = "000",
                    sourceVersionAt = now,
                    noticeName = "선행 금액 공고",
                    bidEndDate = now.plusDays(1).toLocalDateTime(),
                ),
            ),
        )
        val noticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
                    Long::class.java,
                    "R26BK000001",
                    "000",
                ),
            )
        val due = requireNotNull(findBaseLifecycleAt(noticeId, "next_check_at"))
        assertThat(findBaseStatus(noticeId)).isEqualTo("UNCHECKED")
        assertThat(
            collectionTargetPort
                .refreshLockAndFindTargets(
                    BidNoticeBaseAmountCollectionTargetReadQuery(due.plusSeconds(1), 100),
                ).items
                .map { it.bidNoticeId to it.targetType },
        ).contains(noticeId to BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)

        val emptyRun = insertCollectionRun(startedAt = due.plusSeconds(1))
        val emptyKey = automaticRequestKey(emptyRun, noticeId, due)
        insertAutomaticSnapshot(emptyRun, noticeId, emptyKey, nextCheckAt = due)
        val checkedAt = due.plusMinutes(1)
        ingestionService.ingest(
            command(
                emptyKey,
                emptyRun,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = noticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = checkedAt,
                nextCheckAt = due,
                payloadJson = normalZeroPayload(),
            ),
        )
        coordinator.process(findJobId(emptyKey))
        assertThat(findBaseLifecycleAt(noticeId, "next_check_at")).isEqualTo(checkedAt.plusMinutes(10))
        jdbcTemplate.update("UPDATE nara_collection_run_operations SET status = 'COMPLETED' WHERE collection_run_id = ?", emptyRun)
        jdbcTemplate.update("UPDATE nara_collection_runs SET status = 'COMPLETED' WHERE id = ?", emptyRun)
        assertThat(
            collectionTargetPort
                .refreshLockAndFindTargets(
                    BidNoticeBaseAmountCollectionTargetReadQuery(checkedAt.plusMinutes(10), 100),
                ).items
                .map { it.bidNoticeId to it.targetType },
        ).contains(noticeId to BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)

        val nextDue = checkedAt.plusMinutes(10)
        val amountRun = insertCollectionRun(startedAt = nextDue)
        val amountKey = automaticRequestKey(amountRun, noticeId, nextDue)
        insertAutomaticSnapshot(amountRun, noticeId, amountKey, nextCheckAt = nextDue)
        ingestionService.ingest(
            command(
                amountKey,
                amountRun,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = noticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = nextDue.plusSeconds(1),
                nextCheckAt = nextDue,
                payloadJson = successPayload(),
            ),
        )
        coordinator.process(findJobId(amountKey))
        assertThat(findJobCount(findJobId(amountKey), "succeeded_item_count")).isOne()
        assertThat(findBaseStatus(noticeId)).isEqualTo("PUBLISHED")
        assertThat(findBaseAmount(noticeId)).isEqualTo(1_000_000L)
    }

    @Test
    @DisplayName("별도 Job의 같은 입력 시각 기초금액이 달라도 기존 값과 출처를 유지하고 성공 처리한다")
    fun process_sameSourceTimeDifferentAmount_keepsExistingValueAndSucceeds() {
        val initialRunId = insertCollectionRun()
        val conflictRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val initialKey = "base-amount-initial-${UUID.randomUUID()}"
        val conflictKey = "base-amount-conflict-${UUID.randomUUID()}"

        val initial = ingestionService.ingest(command(initialKey, initialRunId, payloadJson = successPayload()))
        coordinator.process(findJobId(initialKey))
        ingestionService.ingest(command(conflictKey, conflictRunId, payloadJson = conflictingAmountPayload()))
        val conflictJobId = findJobId(conflictKey)
        coordinator.process(conflictJobId)

        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(1_000_000L)
        assertThat(findBaseSourcePayloadId(bidNoticeId)).isEqualTo(initial.sourcePayloadId)
        assertThat(findJobCount(conflictJobId, "succeeded_item_count")).isOne()
        assertThat(findJobCount(conflictJobId, "failed_item_count")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_base_amount_source_payload_failures WHERE source_payload_id = ?",
                Int::class.java,
                findSourcePayloadId(conflictKey),
            ),
        ).isZero()
    }

    @Test
    @DisplayName("기초금액 첫 확인과 A 재조회가 동시에 도래하면 첫 확인을 앞에 두고 서로 다른 대상 유형으로 모두 반환한다")
    fun findTargets_dueBaseAmountAndAValue_returnsBothTargetTypes() {
        val bidNoticeId = insertDueNotice("000", nextCheckAt = SAVED_AT, firstOutcome = null)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_a_values
            SET acquisition_status = 'RECONCILIATION_REQUIRED', next_check_at = ?
            WHERE bid_notice_id = ?
            """.trimIndent(),
            SAVED_AT,
            bidNoticeId,
        )

        val result =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(SAVED_AT, 100),
            )

        assertThat(result.items.map { it.targetType.name })
            .containsExactly("BASE_AMOUNT", "A_VALUE")
    }

    @Test
    @DisplayName("새 A 구성항목 후보는 검토 대상이 되고 승인 뒤 기존 원문을 실제 구성항목으로 재처리한다")
    fun process_newComponentCandidate_approvesAndReprocessesStoredPayload() {
        val collectionRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val requestKey = "base-amount-candidate-${UUID.randomUUID()}"

        ingestionService.ingest(command(requestKey, collectionRunId, payloadJson = payloadWithFutureComponent()))
        coordinator.process(findJobId(requestKey))

        val candidate = reviewService.getReviewTargets(100).single { it.sourceAmountField == "futureCost" }
        val approved =
            reviewService.approve(
                BidNoticeAValueComponentApproveCommand(
                    definitionId = candidate.definitionId,
                    componentCode = "FUTURE_COST",
                    componentName = "신규 비용",
                    inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
                    sourceFlagField = null,
                    effectiveFrom = SAVED_AT.minusDays(1),
                    effectiveTo = null,
                    officialSource = "조달청 공식 명세",
                    officialVersion = "test",
                    approvedBy = "test",
                ),
            )

        assertThat(reprocessService.processNext()).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT component.amount
                FROM bid_notice_a_value_components component
                JOIN bid_notice_a_values value ON value.id = component.a_value_id
                WHERE value.bid_notice_id = ?
                  AND component.component_definition_id = ?
                """.trimIndent(),
                Long::class.java,
                bidNoticeId,
                candidate.definitionId,
            ),
        ).isEqualTo(900L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM bid_notice_a_value_component_reprocess_requests WHERE id = ?",
                String::class.java,
                approved.reprocessRequestId,
            ),
        ).isEqualTo("COMPLETED")
    }

    @Test
    @DisplayName("마지막 조회일에는 대상을 반환하고 서울 날짜가 다음 날이 되면 기초금액과 대기 중 A를 함께 종료한다")
    fun findTargets_expiresAfterLastSeoulCalendarDate() {
        val bidEndAt = OffsetDateTime.parse("2026-07-01T10:00:00+09:00")
        val bidNoticeId = insertBidNotice(bidEndAt)
        insertInitialStates(bidNoticeId)
        jdbcTemplate.update(
            "UPDATE bid_notice_base_amount_collection_states SET next_check_at = ? WHERE bid_notice_id = ?",
            OffsetDateTime.parse("2026-07-31T10:00:00+09:00"),
            bidNoticeId,
        )

        val finalDateResult =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(
                    currentAt = OffsetDateTime.parse("2026-07-31T23:00:00+09:00"),
                    limit = 100,
                ),
            )
        val expiredResult =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(
                    currentAt = OffsetDateTime.parse("2026-08-01T00:00:00+09:00"),
                    limit = 100,
                ),
            )

        assertThat(finalDateResult.items).hasSize(1)
        assertThat(expiredResult.items).isEmpty()
        assertThat(findBaseStatus(bidNoticeId)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findAStatus(bidNoticeId)).isEqualTo("RECHECK_EXHAUSTED")
    }

    @Test
    @DisplayName("마감일이 없는 공고는 개찰일이 기간을 넘기면 재확인을 끝내고, 기간 안이면 대상으로 고르며, 두 날짜가 모두 없을 때만 누락으로 센다")
    fun findTargets_withoutBidEndDate_expiresByOpenDateOnly() {
        val openDateExpired = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-01T10:00:00+09:00"), "000")
        val openDateInGrace = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-20T10:00:00+09:00"), "001")
        val noDates = insertBidNoticeWithoutEndDate(null, "002")
        listOf(openDateExpired, openDateInGrace, noDates).forEach { insertInitialStates(it) }

        val result =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(
                    currentAt = OffsetDateTime.parse("2026-08-01T00:00:00+09:00"),
                    limit = 100,
                ),
            )

        assertThat(result.items.map { it.bidNoticeId to it.targetType })
            .containsExactly(openDateInGrace to BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        assertThat(findBaseStatus(openDateExpired)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findAStatus(openDateExpired)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findBaseStatus(openDateInGrace)).isEqualTo("UNCHECKED")
        assertThat(findAStatus(openDateInGrace)).isEqualTo("WAITING_BASE_AMOUNT")
        assertThat(findBaseStatus(noDates)).isEqualTo("UNCHECKED")
        assertThat(result.missingBidEndDateCount).isEqualTo(1L)
    }

    @Test
    @DisplayName("마감일이 없는 공고의 A값 적용 여부 미확인·보완 필요 상태도 개찰일이 기간을 넘기면 재확인을 끝내고, 기간 안이면 대상으로 고른다")
    fun findTargets_withoutBidEndDate_expiresPendingAValueByOpenDate() {
        val unknownExpired = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-01T10:00:00+09:00"), "010")
        val reconciliationExpired = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-01T10:00:00+09:00"), "011")
        val unknownInGrace = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-20T10:00:00+09:00"), "012")
        val reconciliationInGrace = insertBidNoticeWithoutEndDate(OffsetDateTime.parse("2026-07-20T10:00:00+09:00"), "013")
        mapOf(
            unknownExpired to "APPLICABILITY_UNKNOWN",
            reconciliationExpired to "RECONCILIATION_REQUIRED",
            unknownInGrace to "APPLICABILITY_UNKNOWN",
            reconciliationInGrace to "RECONCILIATION_REQUIRED",
        ).forEach { (bidNoticeId, aStatus) ->
            insertInitialStates(bidNoticeId)
            // 기초금액 재확인은 이미 끝났고 A값만 남은 상태를 만든다.
            jdbcTemplate.update(
                "UPDATE bid_notice_base_amount_collection_states SET publication_status = 'RECHECK_EXHAUSTED', next_check_at = NULL WHERE bid_notice_id = ?",
                bidNoticeId,
            )
            jdbcTemplate.update(
                "UPDATE bid_notice_a_values SET acquisition_status = ?, next_check_at = ? WHERE bid_notice_id = ?",
                aStatus,
                SAVED_AT,
                bidNoticeId,
            )
        }

        val result =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(
                    currentAt = OffsetDateTime.parse("2026-08-01T00:00:00+09:00"),
                    limit = 100,
                ),
            )

        assertThat(result.items.map { it.bidNoticeId to it.targetType }).containsExactlyInAnyOrder(
            unknownInGrace to BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            reconciliationInGrace to BidNoticeBaseAmountCollectionTargetType.A_VALUE,
        )
        assertThat(findAStatus(unknownExpired)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findAStatus(reconciliationExpired)).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(findAStatus(unknownInGrace)).isEqualTo("APPLICABILITY_UNKNOWN")
        assertThat(findAStatus(reconciliationInGrace)).isEqualTo("RECONCILIATION_REQUIRED")
    }

    @Test
    @DisplayName("처음 확인하는 공고를 최근 것부터 고르고, 남은 자리에 재확인할 공고를 오래 기다린 것부터 고른다")
    fun findTargets_firstChecksNewestFirst_thenRechecksOldestFirst() {
        val oldRecheck = insertDueNotice("000", nextCheckAt = SAVED_AT.minusDays(3), firstOutcome = "NO_ROWS")
        val oldFirstCheck = insertDueNotice("001", nextCheckAt = SAVED_AT.minusDays(2), firstOutcome = null)
        val newFirstCheck = insertDueNotice("002", nextCheckAt = SAVED_AT.minusMinutes(5), firstOutcome = null)
        val retryAfterFailedFirstAttempt = insertDueNotice("003", nextCheckAt = SAVED_AT, firstOutcome = "FAILED")

        fun select(limit: Int) =
            collectionTargetPort
                .refreshLockAndFindTargets(BidNoticeBaseAmountCollectionTargetReadQuery(SAVED_AT, limit))
                .items
                .map { it.bidNoticeId }

        assertThat(select(limit = 100)).containsExactly(newFirstCheck, oldFirstCheck, oldRecheck, retryAfterFailedFirstAttempt)
        assertThat(select(limit = 1)).containsExactly(newFirstCheck)
    }

    @Test
    @DisplayName("대상을 잠그는 사이에 새 공고가 저장돼도 이미 고른 대상을 그대로 돌려준다")
    fun findTargets_newNoticeCommittedWhileLocking_keepsLockedTargets() {
        val selected = insertDueNotice("000", nextCheckAt = SAVED_AT.minusDays(1), firstOutcome = "NO_ROWS")
        val holder = TransactionTemplate(transactionManager)
        val separate =
            TransactionTemplate(transactionManager).apply {
                propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
            }

        val finding =
            holder.execute {
                jdbcTemplate.queryForList(
                    "SELECT id FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ? FOR UPDATE",
                    selected,
                )
                val holderPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)
                val finding =
                    CompletableFuture.supplyAsync {
                        separate.execute {
                            collectionTargetPort.refreshLockAndFindTargets(
                                BidNoticeBaseAmountCollectionTargetReadQuery(SAVED_AT, limit = 1),
                            )
                        }
                    }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var blocked = false
                while (!blocked && System.nanoTime() < deadline) {
                    blocked =
                        jdbcTemplate.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean::class.java,
                            holderPid,
                        ) == true
                    if (!blocked) Thread.sleep(20)
                }
                assertThat(blocked).isTrue()
                separate.executeWithoutResult { insertDueNotice("001", nextCheckAt = SAVED_AT, firstOutcome = null) }
                finding
            }!!

        assertThat(finding.get(10, TimeUnit.SECONDS)!!.items.map { it.bidNoticeId }).containsExactly(selected)
    }

    @Test
    @DisplayName("기술 상태와 처리 중인 단건 Job이 있는 공고는 빼고, 끝난 Job만 있는 공고는 기초금액 재확인 대상으로 고른다")
    fun findTargets_excludesTechnicalHoldAndNonTerminalSingleJob() {
        val plain = insertDueNotice("000")
        val needsReview = insertDueNotice("001")
        val retryLater = insertDueNotice("002")
        val retryPassed = insertDueNotice("003")
        val receivedJob = insertDueNotice("004")
        val processedJob = insertDueNotice("005")
        insertTechnicalState(needsReview, "NEEDS_REVIEW", 4, null)
        insertTechnicalState(retryLater, "ACTIVE", 1, SAVED_AT.plusHours(1))
        insertTechnicalState(retryPassed, "ACTIVE", 1, SAVED_AT.minusHours(1))
        val collectionRunId = insertCollectionRun()
        ingestSingleNoticePayload(collectionRunId, receivedJob, "004")
        val processedJobId = ingestSingleNoticePayload(collectionRunId, processedJob, "005")
        jdbcTemplate.update(
            "UPDATE nara_collection_run_operations SET status = 'SKIPPED' WHERE collection_run_id = ?",
            collectionRunId,
        )
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET status = 'PROCESSED' WHERE id = ?",
            processedJobId,
        )

        val result =
            collectionTargetPort.refreshLockAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(SAVED_AT, 100),
            )

        assertThat(
            result.items
                .filter { it.targetType == BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT }
                .map { it.bidNoticeId },
        ).containsExactly(plain, retryPassed, processedJob)
    }

    private fun insertDueNotice(bidNtceOrd: String): Long {
        val bidNoticeId = insertBidNotice(bidNtceOrd = bidNtceOrd)
        insertInitialStates(bidNoticeId)
        return bidNoticeId
    }

    /** 확인할 때가 된 공고를 만들고 공개 기록에 첫 기초금액 시도 결과를 남긴다. 아직 시도하지 않았으면 비운다. */
    private fun insertDueNotice(
        bidNtceOrd: String,
        nextCheckAt: OffsetDateTime,
        firstOutcome: String?,
    ): Long {
        val bidNoticeId = insertDueNotice(bidNtceOrd)
        jdbcTemplate.update(
            "UPDATE bid_notice_base_amount_collection_states SET next_check_at = ? WHERE bid_notice_id = ?",
            nextCheckAt,
            bidNoticeId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_user_publication_requirements (
                bid_notice_id, requirement_type, first_attempted_at, first_outcome, evidence_kind, evidence_collection_run_id
            ) VALUES (?, 'BASE_AMOUNT', ?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            firstOutcome?.let { SAVED_AT.minusDays(4) },
            firstOutcome,
            firstOutcome?.let { "BASE_AMOUNT_TARGET" },
            firstOutcome?.let { insertCollectionRun() },
        )
        return bidNoticeId
    }

    private fun insertTechnicalState(
        bidNoticeId: Long,
        technicalStatus: String,
        consecutiveFailureCount: Int,
        technicalRetryAt: OffsetDateTime?,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_target_states (
                bid_notice_id, target_type, technical_status, consecutive_failure_count, technical_retry_at,
                last_failure_at, last_failure_code, last_failure_message, last_failure_request_key, needs_review_at
            ) VALUES (?, 'BASE_AMOUNT', ?, ?, ?, ?, 'TEST_FAILURE', '테스트 실패', 'test-failure-key', ?)
            """.trimIndent(),
            bidNoticeId,
            technicalStatus,
            consecutiveFailureCount,
            technicalRetryAt,
            SAVED_AT.minusHours(2),
            if (technicalStatus == "NEEDS_REVIEW") SAVED_AT.minusHours(2) else null,
        )
    }

    /** 단건 원문을 받아 Job을 만들고(dispatcher mock이라 RECEIVED로 남는다) Job ID를 돌려준다. */
    private fun ingestSingleNoticePayload(
        collectionRunId: Long,
        bidNoticeId: Long,
        bidNtceOrd: String,
    ): Long {
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey)
        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = bidNtceOrd,
                payloadJson = emptyPayload(),
            ),
        )
        return jdbcTemplate.queryForObject(
            "SELECT processing_job_id FROM bid_notice_base_amount_source_payloads WHERE request_key = ?",
            Long::class.java,
            requestKey,
        ) ?: error("단건 원문 Job을 찾을 수 없습니다.")
    }

    private fun command(
        requestKey: String,
        collectionRunId: Long,
        requestScope: BidNoticeBaseAmountRequestScope = BidNoticeBaseAmountRequestScope.WINDOW,
        pageNo: Int? = 1,
        targetBidNoticeId: Long? = null,
        requestedBidNtceNo: String? = null,
        requestedBidNtceOrd: String? = null,
        fetchedAt: OffsetDateTime = SAVED_AT,
        businessType: BidType = BidType.CONSTRUCTION,
        nextCheckAt: OffsetDateTime = SAVED_AT,
        payloadJson: JsonNode,
    ) = BidNoticeBaseAmountSourcePayloadIngestCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
        sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
        businessType = businessType,
        requestScope = requestScope,
        pageNo = pageNo,
        targetBidNoticeId = targetBidNoticeId,
        requestedBidNtceNo = requestedBidNtceNo,
        requestedBidNtceOrd = requestedBidNtceOrd,
        nextCheckAt = if (requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) nextCheckAt else null,
        requestParams = jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""),
        fetchedAt = fetchedAt,
        payloadJson = payloadJson,
    )

    private fun automaticRequestKey(
        collectionRunId: Long,
        bidNoticeId: Long,
        nextCheckAt: OffsetDateTime = SAVED_AT,
    ): String =
        BidNoticeBaseAmountAutomaticRequestKey.create(
            collectionRunId = collectionRunId,
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            bidNoticeId = bidNoticeId,
            nextCheckAt = nextCheckAt,
        )

    private fun insertAutomaticSnapshot(
        collectionRunId: Long,
        bidNoticeId: Long,
        requestKey: String,
        businessType: BidType = BidType.CONSTRUCTION,
        nextCheckAt: OffsetDateTime = SAVED_AT,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets (
                collection_run_id, bid_notice_id, target_type, business_type, selected_next_check_at, request_key
            ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?, ?)
            """.trimIndent(),
            collectionRunId,
            bidNoticeId,
            businessType.name,
            nextCheckAt,
            requestKey,
        )
    }

    private fun insertCollectionRun(startedAt: OffsetDateTime? = null): Long {
        val collectionRunId =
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
                "base-amount-${UUID.randomUUID()}",
                startedAt?.minusMinutes(30) ?: SAVED_AT.minusMinutes(30),
                startedAt ?: SAVED_AT,
                startedAt ?: SAVED_AT.minusMinutes(30),
            ) ?: error("수집 실행 테스트 데이터를 만들 수 없습니다.")
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            collectionRunId,
        )
        return collectionRunId
    }

    private fun insertBidNotice(
        bidEndAt: OffsetDateTime = SAVED_AT.plusDays(1),
        bidType: BidType = BidType.CONSTRUCTION,
        bidNtceOrd: String = "000",
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date)
            VALUES ('R26BK000001', ?, '기초금액 통합 테스트 공고', ?, 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceOrd,
            bidType.name,
            bidEndAt,
        ) ?: error("공고 테스트 데이터를 만들 수 없습니다.")

    /** 원문에 입찰마감일이 비어 있는 직찰·우편 공고처럼 마감일 없이, 개찰일만 있거나 둘 다 없는 공고를 만든다. */
    private fun insertBidNoticeWithoutEndDate(
        openAt: OffsetDateTime?,
        bidNtceOrd: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, open_date)
            VALUES ('R26BK000001', ?, '마감일 없는 기초금액 통합 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceOrd,
            openAt,
        ) ?: error("공고 테스트 데이터를 만들 수 없습니다.")

    private fun insertInitialStates(
        bidNoticeId: Long,
        bidType: BidType = BidType.CONSTRUCTION,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status, next_check_at)
            VALUES (?, 'UNCHECKED', ?)
            """.trimIndent(),
            bidNoticeId,
            SAVED_AT,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, is_applicable, calculation_status)
            VALUES (?, ?, ?, 'NOT_REQUESTED')
            """.trimIndent(),
            bidNoticeId,
            if (bidType == BidType.CONSTRUCTION) "WAITING_BASE_AMOUNT" else "NOT_APPLICABLE",
            if (bidType == BidType.CONSTRUCTION) null else false,
        )
    }

    private fun ingestAndProcessGoodsWindow(
        collectionRunId: Long,
        payloadJson: JsonNode,
        fetchedAt: OffsetDateTime = SAVED_AT,
    ) {
        val requestKey = "base-amount-goods-window-${UUID.randomUUID()}"
        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                businessType = BidType.GOODS,
                fetchedAt = fetchedAt,
                payloadJson = payloadJson,
            ),
        )
        coordinator.process(findJobId(requestKey))
    }

    private fun ingestAndProcessCompleteGoodsBidNotice(
        collectionRunId: Long,
        bidNoticeId: Long,
        fetchedAt: OffsetDateTime,
        vararg items: String,
    ) {
        val requestKey = automaticRequestKey(collectionRunId, bidNoticeId)
        insertAutomaticSnapshot(collectionRunId, bidNoticeId, requestKey, BidType.GOODS)
        ingestionService.ingest(
            command(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                pageNo = null,
                targetBidNoticeId = bidNoticeId,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = fetchedAt,
                businessType = BidType.GOODS,
                payloadJson = goodsPayload(*items),
            ),
        )
        coordinator.process(findJobId(requestKey))
    }

    private fun successPayload(): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {
                  "pageNo": 1,
                  "numOfRows": 100,
                  "totalCount": 1,
                  "items": {
                    "item": {
                      "bidNtceNo": "R26BK000001",
                      "bidNtceOrd": "000",
                      "bidClsfcNo": "0",
                      "inptDt": "2026-07-25 09:30:00",
                      "bssamtOpenDt": "2026-07-25 09:00:00",
                      "bssamt": "1000000",
                      "bidPrceCalclAYn": "Y",
                      "npnInsrprm": "100",
                      "mrfnHealthInsrprm": "200",
                      "odsnLngtrmrcprInsrprm": "300",
                      "rtrfundNon": "400",
                      "sftyMngcst": "500",
                      "sftyChckMngcst": "600",
                      "qltyMngcstAObjYn": "Y",
                      "qltyMngcst": "700",
                      "smkpAmtYn": "N",
                      "smkpAmt": ""
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun unknownNoticePayload(): JsonNode =
        jsonMapper.readTree(
            successPayload()
                .toString()
                .replace("R26BK000001", "R26BK999999"),
        )

    private fun goodsPayload(): JsonNode =
        jsonMapper.readTree(
            successPayload()
                .toString()
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"1\""),
        )

    private fun goodsPayload(vararg items: String): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {
                  "pageNo": 1,
                  "numOfRows": 100,
                  "totalCount": ${items.size},
                  "items": {"item": [${items.joinToString(",")}]}
                }
              }
            }
            """.trimIndent(),
        )

    private fun classifiedItem(
        classificationNo: String,
        amount: Long,
        sourceInputAt: String = "2026-07-25 09:00:00",
    ): String =
        """
        {
          "bidNtceNo":"R26BK000001",
          "bidNtceOrd":"000",
          "bidClsfcNo":"$classificationNo",
          "inptDt":"$sourceInputAt",
          "bssamt":"$amount"
        }
        """.trimIndent()

    private fun conflictingAmountPayload(): JsonNode =
        jsonMapper.readTree(
            successPayload()
                .toString()
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"1000001\""),
        )

    private fun payloadWithFutureComponent(): JsonNode =
        jsonMapper.readTree(
            successPayload()
                .toString()
                .replace("\"smkpAmt\":\"\"", "\"smkpAmt\":\"\",\"futureCost\":\"900\""),
        )

    private fun normalZeroPayload(): JsonNode =
        jsonMapper.readTree(emptyPayload().toString().replace("\"resultCode\":\"03\"", "\"resultCode\":\"00\""))

    private fun emptyPayload(): JsonNode =
        jsonMapper.readTree(
            """
            {"response":{"header":{"resultCode":"03"},"body":{"pageNo":1,"numOfRows":100,"totalCount":0,"items":{"item":[]}}}}
            """.trimIndent(),
        )

    private fun incompleteNewerAValuePayload(): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {
                  "items": {
                    "item": {
                      "bidNtceNo": "R26BK000001",
                      "bidNtceOrd": "000",
                      "bidClsfcNo": "0",
                      "inptDt": "2026-07-25 09:40:00",
                      "bssamtOpenDt": "2026-07-25 09:00:00",
                      "bssamt": "1000000",
                      "bidPrceCalclAYn": "Y",
                      "npnInsrprm": "",
                      "mrfnHealthInsrprm": "200",
                      "odsnLngtrmrcprInsrprm": "300",
                      "rtrfundNon": "400",
                      "sftyMngcst": "500",
                      "sftyChckMngcst": "600",
                      "qltyMngcstAObjYn": "Y",
                      "qltyMngcst": "700",
                      "smkpAmtYn": "N",
                      "smkpAmt": ""
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun unknownApplicabilityPayload(): JsonNode =
        jsonMapper.readTree(
            successPayload()
                .toString()
                .replace(",\"bidPrceCalclAYn\":\"Y\"", ""),
        )

    private fun findJobId(requestKey: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key = ?",
                Long::class.java,
                requestKey,
            ),
        )

    private fun findSourcePayloadId(requestKey: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM bid_notice_base_amount_source_payloads WHERE request_key = ?",
                Long::class.java,
                requestKey,
            ),
        )

    private fun findJobStatus(jobId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
            String::class.java,
            jobId,
        )

    private fun findJobCount(
        jobId: Long,
        column: String,
    ): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT $column FROM nara_source_payload_processing_jobs WHERE id = ?",
                Int::class.java,
                jobId,
            ),
        )

    private fun findBaseAmount(bidNoticeId: Long): Long? =
        jdbcTemplate.queryForObject(
            "SELECT base_amount FROM bid_notice_base_amounts WHERE bid_notice_id = ?",
            Long::class.java,
            bidNoticeId,
        )

    private fun findActiveClassifications(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT bid_classification_no
            FROM bid_notice_base_amounts
            WHERE bid_notice_id = ? AND scope = 'CLASSIFICATION' AND deleted_at IS NULL
            ORDER BY bid_classification_no
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun findClassificationAmount(
        bidNoticeId: Long,
        classificationNo: String,
    ): Long? =
        jdbcTemplate.queryForObject(
            """
            SELECT base_amount
            FROM bid_notice_base_amounts
            WHERE bid_notice_id = ? AND scope = 'CLASSIFICATION' AND bid_classification_no = ?
            """.trimIndent(),
            Long::class.java,
            bidNoticeId,
            classificationNo,
        )

    private fun findClassificationAmountText(
        bidNoticeId: Long,
        classificationNo: String,
    ): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT base_amount::text
            FROM bid_notice_base_amounts
            WHERE bid_notice_id = ? AND scope = 'CLASSIFICATION' AND bid_classification_no = ?
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
            classificationNo,
        )

    private fun findClassificationDeletedAt(
        bidNoticeId: Long,
        classificationNo: String,
    ): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            """
            SELECT deleted_at
            FROM bid_notice_base_amounts
            WHERE bid_notice_id = ? AND scope = 'CLASSIFICATION' AND bid_classification_no = ?
            """.trimIndent(),
            OffsetDateTime::class.java,
            bidNoticeId,
            classificationNo,
        )

    private fun findClassificationSourceInputAt(
        bidNoticeId: Long,
        classificationNo: String,
    ): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            """
            SELECT source_input_at
            FROM bid_notice_base_amounts
            WHERE bid_notice_id = ? AND scope = 'CLASSIFICATION' AND bid_classification_no = ?
            """.trimIndent(),
            OffsetDateTime::class.java,
            bidNoticeId,
            classificationNo,
        )

    private fun findBaseSourcePayloadId(bidNoticeId: Long): Long? =
        jdbcTemplate.queryForObject(
            "SELECT source_payload_id FROM bid_notice_base_amounts WHERE bid_notice_id = ?",
            Long::class.java,
            bidNoticeId,
        )

    private fun countOfficialValues(bidNoticeId: Long): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_base_amounts WHERE bid_notice_id = ?",
                Int::class.java,
                bidNoticeId,
            ),
        )

    private fun findBaseStatus(bidNoticeId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT publication_status FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ?",
            String::class.java,
            bidNoticeId,
        )

    private fun findBaseLifecycleAt(
        bidNoticeId: Long,
        column: String,
    ): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            "SELECT $column FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ?",
            OffsetDateTime::class.java,
            bidNoticeId,
        )

    private fun findCompleteSnapshotPayloadId(bidNoticeId: Long): Long? =
        jdbcTemplate.queryForObject(
            "SELECT last_complete_source_payload_id FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ?",
            Long::class.java,
            bidNoticeId,
        )

    private fun findAStatus(bidNoticeId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT acquisition_status FROM bid_notice_a_values WHERE bid_notice_id = ?",
            String::class.java,
            bidNoticeId,
        )

    private fun findAApplicable(bidNoticeId: Long): Boolean? =
        jdbcTemplate.queryForObject(
            "SELECT is_applicable FROM bid_notice_a_values WHERE bid_notice_id = ?",
            Boolean::class.java,
            bidNoticeId,
        )

    private fun findALifecycleAt(
        bidNoticeId: Long,
        column: String,
    ): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            "SELECT $column FROM bid_notice_a_values WHERE bid_notice_id = ?",
            OffsetDateTime::class.java,
            bidNoticeId,
        )

    private fun findIncludedAComponentSum(bidNoticeId: Long): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT COALESCE(SUM(component.amount), 0)
                FROM bid_notice_a_value_components component
                JOIN bid_notice_a_values value ON value.id = component.a_value_id
                WHERE value.bid_notice_id = ?
                  AND component.included = TRUE
                """.trimIndent(),
                Long::class.java,
                bidNoticeId,
            ),
        )

    private fun completeOperation(collectionRunId: Long) {
        jdbcTemplate.update(
            """
            UPDATE nara_collection_run_operations
            SET status = 'COMPLETED', completed_at = ?, updated_at = ?
            WHERE collection_run_id = ?
              AND operation = 'BASE_AMOUNT'
            """.trimIndent(),
            SAVED_AT.plusMinutes(1),
            SAVED_AT.plusMinutes(1),
            collectionRunId,
        )
    }

    private fun countByRequestKey(
        tableName: String,
        requestKey: String,
    ): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM $tableName WHERE request_key = ?",
                Int::class.java,
                requestKey,
            ),
        )

    private companion object {
        private val SAVED_AT = OffsetDateTime.parse("2026-07-25T10:00:00+09:00")
    }
}
