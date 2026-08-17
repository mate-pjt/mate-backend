package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeBaseAmountSourcePayloadIntegrationTest {
    @Autowired
    private lateinit var ingestionService: BidNoticeBaseAmountSourcePayloadIngestionService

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

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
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
        assertThat(value.baseAmount).isEqualTo(1_000_000L)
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
    @DisplayName("같은 입력 시각의 공식 기초금액이 달라지면 기존 값을 유지하고 충돌 실패를 보존한다")
    fun process_sameSourceTimeDifferentAmount_recordsConflictWithoutOverwrite() {
        val initialRunId = insertCollectionRun()
        val conflictRunId = insertCollectionRun()
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
        val initialKey = "base-amount-initial-${UUID.randomUUID()}"
        val conflictKey = "base-amount-conflict-${UUID.randomUUID()}"

        ingestionService.ingest(command(initialKey, initialRunId, payloadJson = successPayload()))
        coordinator.process(findJobId(initialKey))
        ingestionService.ingest(command(conflictKey, conflictRunId, payloadJson = conflictingAmountPayload()))
        val conflictJobId = findJobId(conflictKey)
        coordinator.process(conflictJobId)

        assertThat(findBaseAmount(bidNoticeId)).isEqualTo(1_000_000L)
        assertThat(findJobCount(conflictJobId, "succeeded_item_count")).isZero()
        assertThat(findJobCount(conflictJobId, "failed_item_count")).isOne()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT error_code FROM bid_notice_base_amount_source_payload_failures WHERE source_payload_id = ?",
                String::class.java,
                findSourcePayloadId(conflictKey),
            ),
        ).isEqualTo("BASE_AMOUNT_SOURCE_TIME_CONFLICT")
    }

    @Test
    @DisplayName("기초금액과 A 재조회가 동시에 도래하면 서로 다른 대상 유형으로 모두 반환한다")
    fun findTargets_dueBaseAmountAndAValue_returnsBothTargetTypes() {
        val bidNoticeId = insertBidNotice()
        insertInitialStates(bidNoticeId)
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
            .containsExactly("A_VALUE", "BASE_AMOUNT")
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

    private fun command(
        requestKey: String,
        collectionRunId: Long,
        requestScope: BidNoticeBaseAmountRequestScope = BidNoticeBaseAmountRequestScope.WINDOW,
        pageNo: Int? = 1,
        targetBidNoticeId: Long? = null,
        requestedBidNtceNo: String? = null,
        requestedBidNtceOrd: String? = null,
        fetchedAt: OffsetDateTime = SAVED_AT,
        payloadJson: JsonNode,
    ) = BidNoticeBaseAmountSourcePayloadIngestCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
        sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
        requestScope = requestScope,
        pageNo = pageNo,
        targetBidNoticeId = targetBidNoticeId,
        requestedBidNtceNo = requestedBidNtceNo,
        requestedBidNtceOrd = requestedBidNtceOrd,
        nextCheckAt = if (requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE) SAVED_AT else null,
        requestParams = jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""),
        fetchedAt = fetchedAt,
        payloadJson = payloadJson,
    )

    private fun automaticRequestKey(
        collectionRunId: Long,
        bidNoticeId: Long,
    ): String =
        BidNoticeBaseAmountAutomaticRequestKey.create(
            collectionRunId = collectionRunId,
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            bidNoticeId = bidNoticeId,
            nextCheckAt = SAVED_AT,
        )

    private fun insertAutomaticSnapshot(
        collectionRunId: Long,
        bidNoticeId: Long,
        requestKey: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets (
                collection_run_id, bid_notice_id, target_type, selected_next_check_at, request_key
            ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?)
            """.trimIndent(),
            collectionRunId,
            bidNoticeId,
            SAVED_AT,
            requestKey,
        )
    }

    private fun insertCollectionRun(): Long {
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
                SAVED_AT.minusMinutes(30),
                SAVED_AT,
                SAVED_AT.minusMinutes(30),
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

    private fun insertBidNotice(bidEndAt: OffsetDateTime = SAVED_AT.plusDays(1)): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date)
            VALUES ('R26BK000001', '000', '기초금액 통합 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidEndAt,
        ) ?: error("공고 테스트 데이터를 만들 수 없습니다.")

    private fun insertInitialStates(bidNoticeId: Long) {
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
            INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, calculation_status)
            VALUES (?, 'WAITING_BASE_AMOUNT', 'NOT_REQUESTED')
            """.trimIndent(),
            bidNoticeId,
        )
    }

    private fun successPayload(): JsonNode =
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

    private fun emptyPayload(): JsonNode =
        jsonMapper.readTree(
            """
            {"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[]}}}}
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
