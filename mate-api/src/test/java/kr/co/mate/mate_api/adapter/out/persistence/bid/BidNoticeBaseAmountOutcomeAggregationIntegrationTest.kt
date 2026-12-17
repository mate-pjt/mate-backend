package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BidNoticeBaseAmountOutcomeAggregationIntegrationTest {
    @Autowired
    private lateinit var collectionRunPort: NaraCollectionRunPort

    @Autowired
    private lateinit var completeUseCase: NaraCollectionRunOperationCompleteUseCase

    @Autowired
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    @Autowired
    private lateinit var runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort

    @Autowired
    private lateinit var technicalFailureService: BidNoticeBaseAmountTechnicalFailureService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("자동 대상 100개의 성공 원문과 Job이 모두 성공하면 COMPLETED다")
    fun complete_hundredSuccessfulTargets_completes() {
        val runId = createRun("outcome-100-success")
        repeat(100) { index -> insertSourceOutcome(runId, index, status = "PROCESSED") }

        val result = complete(runId)

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.targetSummary?.selectedTargetCount).isEqualTo(100)
        assertThat(operationSnapshot(runId)).isEqualTo(OperationSnapshot("COMPLETED", 100, 100, 100, null, null))
    }

    @Test
    @DisplayName("성공 원문 99개와 외부 실패 1개면 PARTIALLY_FAILED다")
    fun complete_ninetyNineSuccessAndOneExternalFailure_partiallyFails() {
        val runId = createRun("outcome-99-1")
        repeat(99) { index -> insertSourceOutcome(runId, index, status = "PROCESSED") }
        insertExternalFailureOutcome(runId, 99)

        val result = complete(runId)

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.targetSummary?.externalCallFailedTargetCount).isEqualTo(1)
        assertThat(operationSnapshot(runId).sourcePayloadCount).isEqualTo(99)
    }

    @Test
    @DisplayName("자동 대상이 모두 외부 호출 실패면 원문 0건을 유지하고 고정 오류로 FAILED다")
    fun complete_allExternalFailures_failsWithAggregateError() {
        val runId = createRun("outcome-all-external")
        repeat(100) { index -> insertExternalFailureOutcome(runId, index) }

        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))
        val result = complete(runId)

        assertThat(readiness.readyToComplete).isTrue()
        assertThat(readiness.sourcePayloadCount).isZero()
        assertThat(readiness.targetSummary?.selectedTargetCount).isEqualTo(100)
        assertThat(readiness.targetSummary?.externalCallFailedTargetCount).isEqualTo(100)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(operationSnapshot(runId))
            .isEqualTo(
                OperationSnapshot(
                    status = "FAILED",
                    totalCount = 0,
                    fetchedCount = 0,
                    sourcePayloadCount = 0,
                    errorCode = "BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED",
                    errorMessage = "기초금액 자동 재확인 대상의 나라장터 호출이 모두 실패했습니다.",
                ),
            )
    }

    @Test
    @DisplayName("snapshot 한 행에는 성공 원문과 외부 실패 event를 동시에 저장할 수 없다")
    fun snapshot_sourcePayloadAndExternalFailure_rejectsMutualOutcome() {
        val runId = createRun("constraint-mutual-outcome")
        val noticeId = insertNotice(runId, 0)
        val requestKey = requestKey(runId, 0)
        val jobId = insertJob(runId, requestKey, "PROCESSED", 1, 1, 0)
        val sourcePayloadId = insertSourcePayload(runId, noticeId, jobId, requestKey, 1)
        val eventId = insertFailureEvent(runId, noticeId, requestKey)

        assertThatThrownBy {
            insertSnapshot(runId, noticeId, requestKey, sourcePayloadId, eventId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("같은 성공 원문은 둘 이상의 snapshot 대상에 연결할 수 없다")
    fun snapshot_duplicateSourcePayload_rejectsPartialUniqueViolation() {
        val runId = createRun("constraint-source-unique")
        val firstNoticeId = insertNotice(runId, 0)
        val secondNoticeId = insertNotice(runId, 1)
        val firstRequestKey = requestKey(runId, 0)
        val jobId = insertJob(runId, firstRequestKey, "PROCESSED", 1, 1, 0)
        val sourcePayloadId = insertSourcePayload(runId, firstNoticeId, jobId, firstRequestKey, 1)
        insertSnapshot(runId, firstNoticeId, firstRequestKey, sourcePayloadId = sourcePayloadId)

        assertThatThrownBy {
            insertSnapshot(runId, secondNoticeId, requestKey(runId, 1), sourcePayloadId = sourcePayloadId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("같은 외부 실패 event는 둘 이상의 snapshot 대상에 연결할 수 없다")
    fun snapshot_duplicateExternalFailure_rejectsPartialUniqueViolation() {
        val runId = createRun("constraint-external-unique")
        val firstNoticeId = insertNotice(runId, 0)
        val secondNoticeId = insertNotice(runId, 1)
        val firstRequestKey = requestKey(runId, 0)
        val eventId = insertFailureEvent(runId, firstNoticeId, firstRequestKey)
        insertSnapshot(runId, firstNoticeId, firstRequestKey, externalFailureEventId = eventId)

        assertThatThrownBy {
            insertSnapshot(runId, secondNoticeId, requestKey(runId, 1), externalFailureEventId = eventId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("원문 내부 item 부분 실패와 외부 실패는 함께 PARTIALLY_FAILED 요약으로 보존한다")
    fun complete_internalPartialAndExternalFailure_partiallyFailsWithSeparatedSummary() {
        val runId = createRun("outcome-internal-external")
        insertSourceOutcome(runId, 0, status = "PARTIALLY_PROCESSED", itemCount = 2, succeededItemCount = 1, failedItemCount = 1)
        insertExternalFailureOutcome(runId, 1)

        val result = complete(runId)
        val snapshot = operationSnapshot(runId)

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(snapshot.errorCode).isNull()
        assertThat(snapshot.errorMessage).contains("externalCallFailedTargetCount=1", "failedItemCount=1")
    }

    @Test
    @DisplayName("snapshot 미도착 대상이 있으면 readiness false이고 완료를 거부한다")
    fun complete_missingTarget_rejects() {
        val runId = createRun("outcome-missing")
        insertSourceOutcome(runId, 0, status = "PROCESSED")
        insertMissingOutcome(runId, 1)

        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))

        assertThat(readiness.readyToComplete).isFalse()
        assertThat(readiness.targetSummary?.missingTargetCount).isEqualTo(1)
        assertInvalidInput { complete(runId) }
        assertThat(operationSnapshot(runId).status).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("도착 원문의 Job이 non-terminal이면 readiness false이고 완료를 거부한다")
    fun complete_nonTerminalPayload_rejects() {
        val runId = createRun("outcome-pending")
        insertSourceOutcome(runId, 0, status = "RECEIVED")

        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))

        assertThat(readiness.readyToComplete).isFalse()
        assertThat(readiness.pendingPayloadCount).isEqualTo(1)
        assertInvalidInput { complete(runId) }
    }

    @Test
    @DisplayName("SOURCE_PAYLOAD_JOB 실패 event는 snapshot 외부 호출 실패 outcome으로 집계하지 않는다")
    fun sourcePayloadJobFailure_doesNotLinkExternalFailureOutcome() {
        val runId = createRun("outcome-job-failure")
        val jobId = insertSourceOutcome(runId, 0, status = "FAILED", succeededItemCount = 0)
        val target = requireNotNull(runTargetPort.findTargetForUpdate(requestKey(runId, 0)))

        technicalFailureService.recordFailure(
            BidNoticeBaseAmountTechnicalFailureCommand(
                requestKey = target.requestKey,
                collectionRunId = runId,
                bidNoticeId = target.bidNoticeId,
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                failureSource = BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
                processingJobId = jobId,
                errorCode = "JOB_FAILED",
                errorMessage = "원문 처리 실패",
            ),
        )

        val summary = requireNotNull(runTargetPort.findOutcomeSummary(runId))
        assertThat(summary.sourcePayloadReceivedTargetCount).isEqualTo(1)
        assertThat(summary.externalCallFailedTargetCount).isZero()
        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))
        assertThat(readiness.readyToComplete).isTrue()
        assertThat(readiness.failedPayloadCount).isEqualTo(1)
        assertInvalidInput { complete(runId) }
        assertThat(operationSnapshot(runId).status).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("원문 item이 모두 데이터 이유로 실패한 Job은 처리 실패가 아니라 부분 실패로 집계하고 완료한다")
    fun complete_allItemsDataFailedPayload_partiallyFails() {
        val runId = createRun("outcome-data-failed")
        insertSourceOutcome(runId, 0, status = "PROCESSED")
        insertSourceOutcome(runId, 1, status = "FAILED", itemCount = 1, succeededItemCount = 0, failedItemCount = 1)

        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))
        val result = complete(runId)

        assertThat(readiness.readyToComplete).isTrue()
        assertThat(readiness.failedPayloadCount).isZero()
        assertThat(readiness.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(operationSnapshot(runId).errorMessage).contains("partiallyProcessedCount=1", "failedItemCount=1")
    }

    @Test
    @DisplayName("오류 메시지가 남은 원문 처리 실패 Job은 지금처럼 실패로 집계하고 완료를 거부한다")
    fun complete_processingErrorPayload_stillRejects() {
        val runId = createRun("outcome-processing-error")
        insertSourceOutcome(runId, 0, status = "PROCESSED")
        insertSourceOutcome(
            runId,
            1,
            status = "FAILED",
            itemCount = 1,
            succeededItemCount = 0,
            failedItemCount = 1,
            errorMessage = "원문 JSON을 해석할 수 없습니다.",
        )

        val readiness = readinessUseCase.getReadiness(readinessQuery(runId))

        assertThat(readiness.failedPayloadCount).isEqualTo(1)
        assertThat(readiness.partiallyProcessedPayloadCount).isZero()
        assertInvalidInput { complete(runId) }
        assertThat(operationSnapshot(runId).status).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("구간 수집 Run도 item이 모두 데이터 이유로 실패한 Job이 있으면 PARTIALLY_FAILED로 완료한다")
    fun complete_windowRunWithAllItemsDataFailedPayload_partiallyFails() {
        val runId = createRun("outcome-window-data-failed")
        insertJob(runId, "WINDOW:$runId:0", "PROCESSED", itemCount = 3, succeededItemCount = 3, failedItemCount = 0)
        insertJob(runId, "WINDOW:$runId:1", "FAILED", itemCount = 2, succeededItemCount = 0, failedItemCount = 2)

        val result = complete(runId)

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(operationSnapshot(runId).sourcePayloadCount).isEqualTo(2)
    }

    private fun createRun(key: String): Long =
        collectionRunPort
            .saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = key,
                    collectionMode = NaraCollectionMode.INCREMENTAL,
                    windowStart = NOW.minusMinutes(5),
                    windowEnd = NOW,
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                    startedAt = NOW,
                ),
            ).collectionRunId

    private fun insertSourceOutcome(
        runId: Long,
        index: Int,
        status: String,
        itemCount: Int = 1,
        succeededItemCount: Int = itemCount,
        failedItemCount: Int = 0,
        errorMessage: String? = null,
    ): Long {
        val noticeId = insertNotice(runId, index)
        val requestKey = requestKey(runId, index)
        val jobId = insertJob(runId, requestKey, status, itemCount, succeededItemCount, failedItemCount, errorMessage)
        val sourcePayloadId = insertSourcePayload(runId, noticeId, jobId, requestKey, itemCount)
        insertSnapshot(runId, noticeId, requestKey, sourcePayloadId = sourcePayloadId)
        return jobId
    }

    private fun insertExternalFailureOutcome(
        runId: Long,
        index: Int,
    ) {
        val noticeId = insertNotice(runId, index)
        val requestKey = requestKey(runId, index)
        val eventId = insertFailureEvent(runId, noticeId, requestKey)
        insertSnapshot(runId, noticeId, requestKey, externalFailureEventId = eventId)
    }

    private fun insertMissingOutcome(
        runId: Long,
        index: Int,
    ) {
        val noticeId = insertNotice(runId, index)
        insertSnapshot(runId, noticeId, requestKey(runId, index))
    }

    private fun insertNotice(
        runId: Long,
        index: Int,
    ): Long {
        val noticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                    VALUES (?, '00', '자동 outcome 테스트', 'CONSTRUCTION', 'NORMAL')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "OUTCOME-$runId-$index",
                ),
            )
        jdbcTemplate.batchUpdate(
            "INSERT INTO bid_notice_user_publication_requirements(bid_notice_id, requirement_type) VALUES (?, ?)",
            listOf("LICENSE_LIMIT", "PARTICIPATION_REGION", "BASE_AMOUNT").map { arrayOf<Any>(noticeId, it) },
        )
        return noticeId
    }

    private fun insertJob(
        runId: Long,
        requestKey: String,
        status: String,
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
        errorMessage: String? = null,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation, business_type, status,
                    item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at, error_message
                ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', ?, ?, ?, ?, 0, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                runId,
                status,
                itemCount,
                succeededItemCount,
                failedItemCount,
                if (status == "RECEIVED") null else NOW,
                errorMessage,
            ),
        )

    private fun insertSourcePayload(
        runId: Long,
        noticeId: Long,
        jobId: Long,
        requestKey: String,
        itemCount: Int,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_source_payloads (
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', 'CONSTRUCTION', 'BID_NOTICE', ?, '{}'::jsonb, ?, 'OUTCOME', '00', ?, '{}'::jsonb, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                runId,
                requestKey,
                noticeId,
                itemCount,
                NOW,
            ),
        )

    private fun insertFailureEvent(
        runId: Long,
        noticeId: Long,
        requestKey: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_collection_failure_events (
                    request_key, collection_run_id, bid_notice_id, target_type, failure_source,
                    error_code, error_message, failed_at
                ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'NARA_CALL', 'NARA-500', '외부 호출 실패', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                runId,
                noticeId,
                NOW,
            ),
        )

    private fun insertSnapshot(
        runId: Long,
        noticeId: Long,
        requestKey: String,
        sourcePayloadId: Long? = null,
        externalFailureEventId: Long? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets (
                collection_run_id, bid_notice_id, target_type, business_type, selected_next_check_at, request_key,
                source_payload_id, external_failure_event_id
            ) VALUES (?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            NOW.minusMinutes(10),
            requestKey,
            sourcePayloadId,
            externalFailureEventId,
        )
    }

    private fun complete(runId: Long): NaraCollectionRunOperationCompleteResult =
        completeUseCase.complete(
            NaraCollectionRunOperationCompleteCommand(runId, NaraCollectionRunOperation.BASE_AMOUNT),
        )

    private fun readinessQuery(runId: Long): NaraCollectionRunOperationReadinessQuery =
        NaraCollectionRunOperationReadinessQuery(runId, NaraCollectionRunOperation.BASE_AMOUNT)

    private fun operationSnapshot(runId: Long): OperationSnapshot =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT status, total_count, fetched_count, source_payload_count, error_code, error_message
                FROM nara_collection_run_operations
                WHERE collection_run_id = ? AND operation = 'BASE_AMOUNT'
                """.trimIndent(),
                { rs, _ ->
                    OperationSnapshot(
                        status = rs.getString("status"),
                        totalCount = rs.getInt("total_count"),
                        fetchedCount = rs.getInt("fetched_count"),
                        sourcePayloadCount = rs.getInt("source_payload_count"),
                        errorCode = rs.getString("error_code"),
                        errorMessage = rs.getString("error_message"),
                    )
                },
                runId,
            ),
        )

    private fun requestKey(
        runId: Long,
        index: Int,
    ) = "OUTCOME:$runId:$index"

    private fun assertInvalidInput(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private data class OperationSnapshot(
        val status: String,
        val totalCount: Int,
        val fetchedCount: Int,
        val sourcePayloadCount: Int,
        val errorCode: String?,
        val errorMessage: String?,
    )

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-05T01:00:00Z")
    }
}
