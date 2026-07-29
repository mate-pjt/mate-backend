package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadCollectionRunConcurrencyTest {
    @Autowired
    private lateinit var ingestionService: BidNoticeListSourcePayloadIngestionService

    @Autowired
    private lateinit var collectionRunPort: NaraCollectionRunPort

    @Autowired
    private lateinit var operationAcceptancePort: NaraCollectionRunOperationAcceptancePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    private val jsonMapper = JsonMapper.builder().build()
    private val executor = Executors.newFixedThreadPool(2)

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_operations RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
    }

    @Test
    @DisplayName("원문 접수가 operation 잠금을 먼저 가지면 완료 요청은 기다린 뒤 새 Job을 readiness에 포함한다")
    fun ingestLocksFirst_completionWaitsAndSeesNewJob() {
        val runId = createRun("ingest-first")
        val lockAcquired = CountDownLatch(1)
        val releaseIngestion = CountDownLatch(1)
        val ingestion =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    operationAcceptancePort.lockForPayloadIngestion(runId, NaraCollectionRunOperation.BID_NOTICE_LIST)
                    lockAcquired.countDown()
                    releaseIngestion.await(2, TimeUnit.SECONDS)
                    ingestionService.ingest(ingestCommand(runId, "ingest-first-page"))
                }
            }
        assertThat(lockAcquired.await(2, TimeUnit.SECONDS)).isTrue()

        val completionStarted = CountDownLatch(1)
        val completion = submitCompletion(runId, completionStarted)
        assertBlocked(completion, completionStarted)
        releaseIngestion.countDown()
        ingestion.get(2, TimeUnit.SECONDS)

        assertThatThrownBy { completion.get(2, TimeUnit.SECONDS) }
            .hasCauseInstanceOf(MateException::class.java)
        assertThat(operationStatus(runId)).isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(jobCount(runId)).isOne()
    }

    @Test
    @DisplayName("완료가 operation 잠금을 먼저 가지면 이후 신규 requestKey 접수는 기다린 뒤 거부된다")
    fun completionLocksFirst_newRequestWaitsAndIsRejected() {
        val runId = createRun("completion-first-new")
        val existingCommand = ingestCommand(runId, "existing-page")
        ingestionService.ingest(existingCommand)
        markJobProcessed(existingCommand.requestKey)
        val completionLocked = CountDownLatch(1)
        val releaseCompletion = CountDownLatch(1)
        val completion = submitHeldCompletion(runId, completionLocked, releaseCompletion)
        assertThat(completionLocked.await(2, TimeUnit.SECONDS)).isTrue()

        val ingestionStarted = CountDownLatch(1)
        val ingestion =
            executor.submit {
                ingestionStarted.countDown()
                ingestionService.ingest(ingestCommand(runId, "late-new-page"))
            }
        assertBlocked(ingestion, ingestionStarted)
        releaseCompletion.countDown()
        completion.get(2, TimeUnit.SECONDS)

        assertThatThrownBy { ingestion.get(2, TimeUnit.SECONDS) }
            .hasCauseInstanceOf(MateException::class.java)
        assertThat(jobCount(runId)).isOne()
    }

    @Test
    @DisplayName("완료가 operation 잠금을 먼저 가져도 기존 requestKey 재요청은 기다린 뒤 duplicate로 반환된다")
    fun completionLocksFirst_existingRequestWaitsAndReturnsDuplicate() {
        val runId = createRun("completion-first-duplicate")
        val existingCommand = ingestCommand(runId, "existing-retry-page")
        ingestionService.ingest(existingCommand)
        markJobProcessed(existingCommand.requestKey)
        val completionLocked = CountDownLatch(1)
        val releaseCompletion = CountDownLatch(1)
        val completion = submitHeldCompletion(runId, completionLocked, releaseCompletion)
        assertThat(completionLocked.await(2, TimeUnit.SECONDS)).isTrue()

        val duplicateStarted = CountDownLatch(1)
        val duplicate: Future<BidNoticeListSourcePayloadIngestResult> =
            executor.submit<BidNoticeListSourcePayloadIngestResult> {
                duplicateStarted.countDown()
                ingestionService.ingest(existingCommand)
            }
        assertBlocked(duplicate, duplicateStarted)
        releaseCompletion.countDown()
        completion.get(2, TimeUnit.SECONDS)

        assertThat(duplicate.get(2, TimeUnit.SECONDS).duplicate).isTrue()
        assertThat(jobCount(runId)).isOne()
    }

    @Test
    @DisplayName("실패 종료가 operation 잠금을 먼저 가지면 신규 원문 접수는 기다린 뒤 terminal 상태로 거부된다")
    fun failureLocksFirst_newRequestWaitsAndIsRejected() {
        val runId = createRun("failure-first-new")
        val failureLocked = CountDownLatch(1)
        val releaseFailure = CountDownLatch(1)
        val failure =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    collectionRunPort.failOperation(failureCommand(runId))
                    failureLocked.countDown()
                    releaseFailure.await(2, TimeUnit.SECONDS)
                }
            }
        assertThat(failureLocked.await(2, TimeUnit.SECONDS)).isTrue()

        val ingestionStarted = CountDownLatch(1)
        val ingestion =
            executor.submit {
                ingestionStarted.countDown()
                ingestionService.ingest(ingestCommand(runId, "late-after-failure"))
            }
        assertBlocked(ingestion, ingestionStarted)
        releaseFailure.countDown()
        failure.get(2, TimeUnit.SECONDS)

        assertThatThrownBy { ingestion.get(2, TimeUnit.SECONDS) }
            .hasCauseInstanceOf(MateException::class.java)
        assertThat(operationStatus(runId)).isEqualTo(NaraCollectionRunOperationStatus.FAILED.name)
        assertThat(jobCount(runId)).isZero()
    }

    @Test
    @DisplayName("같은 수집 실행의 같은 pageNo를 다른 requestKey로 접수하면 두 번째 Job을 만들지 않는다")
    fun ingest_sameRunAndPageWithDifferentRequestKey_rejectsDuplicatePage() {
        val runId = createRun("duplicate-page")

        ingestionService.ingest(ingestCommand(runId, "duplicate-page-first"))

        assertThatThrownBy {
            ingestionService.ingest(ingestCommand(runId, "duplicate-page-second"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(jobCount(runId)).isOne()
    }

    @Test
    @DisplayName("같은 수집 실행과 pageNo라도 공식 조회 기준이 다르면 각각의 Job으로 접수한다")
    fun ingest_sameRunAndPageWithDifferentQueryTypes_createsSeparateJobs() {
        val runId = createRun("same-page-different-query-types")

        ingestionService.ingest(ingestCommand(runId, "registered-page", inqryDiv = "1"))
        ingestionService.ingest(ingestCommand(runId, "notice-number-page", inqryDiv = "2"))
        ingestionService.ingest(ingestCommand(runId, "changed-page", inqryDiv = "3"))

        assertThat(jobCount(runId)).isEqualTo(3)
        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT query_type
                FROM nara_source_payload_processing_jobs
                WHERE collection_run_id = ?
                ORDER BY query_type
                """.trimIndent(),
                String::class.java,
                runId,
            ),
        ).containsExactly("BID_NOTICE_NO", "CHANGED_AT", "REGISTERED_AT")
    }

    private fun submitCompletion(
        runId: Long,
        completionStarted: CountDownLatch,
    ): Future<*> =
        executor.submit {
            completionStarted.countDown()
            collectionRunPort.completeOperation(completeCommand(runId))
        }

    private fun submitHeldCompletion(
        runId: Long,
        completionLocked: CountDownLatch,
        releaseCompletion: CountDownLatch,
    ): Future<*> =
        executor.submit {
            TransactionTemplate(transactionManager).executeWithoutResult {
                collectionRunPort.completeOperation(completeCommand(runId))
                completionLocked.countDown()
                releaseCompletion.await(2, TimeUnit.SECONDS)
            }
        }

    private fun assertBlocked(
        future: Future<*>,
        callStarted: CountDownLatch,
    ) {
        assertThat(callStarted.await(2, TimeUnit.SECONDS)).isTrue()
        assertThatThrownBy { future.get(200, TimeUnit.MILLISECONDS) }
            .isInstanceOf(TimeoutException::class.java)
    }

    private fun createRun(key: String): Long =
        collectionRunPort
            .saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    collectionRunKey = key,
                    collectionMode = NaraCollectionMode.INCREMENTAL,
                    windowStart = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-15T09:29:59+09:00"),
                    operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                    startedAt = OffsetDateTime.parse("2026-07-15T09:30:00+09:00"),
                ),
            ).also { result -> assertThat(result.status).isEqualTo(NaraCollectionRunStatus.RUNNING) }
            .collectionRunId

    private fun ingestCommand(
        runId: Long,
        requestKey: String,
        inqryDiv: String = "1",
    ): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = SourceCollectionMode.INCREMENTAL,
            requestKey = requestKey,
            requestParams = jsonMapper.readTree("""{"inqryDiv":"$inqryDiv","pageNo":1,"numOfRows":100}"""),
            payloadJson =
                jsonMapper.readTree(
                    """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[]}}}}""",
                ),
            fetchedAt = OffsetDateTime.parse("2026-07-15T09:31:00+09:00"),
            collectionRunId = runId,
            collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
        )

    private fun completeCommand(runId: Long): NaraCollectionRunOperationCompleteSaveCommand =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = runId,
            operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            completedAt = OffsetDateTime.parse("2026-07-15T09:32:00+09:00"),
        )

    private fun failureCommand(runId: Long): NaraCollectionRunOperationFailureSaveCommand =
        NaraCollectionRunOperationFailureSaveCommand(
            collectionRunId = runId,
            operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            errorCode = "AIRFLOW_TASK_FAILED",
            errorMessage = "공고 목록 수집 실패",
            failedAt = OffsetDateTime.parse("2026-07-15T09:32:00+09:00"),
        )

    private fun markJobProcessed(requestKey: String) {
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET status = 'PROCESSED', processed_at = ?, updated_at = ?
            WHERE request_key = ?
            """.trimIndent(),
            OffsetDateTime.parse("2026-07-15T09:31:30+09:00"),
            OffsetDateTime.parse("2026-07-15T09:31:30+09:00"),
            requestKey,
        )
    }

    private fun operationStatus(runId: Long): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT status FROM nara_collection_run_operations
                WHERE collection_run_id = ? AND operation = 'BID_NOTICE_LIST'
                """.trimIndent(),
                String::class.java,
                runId,
            ),
        )

    private fun jobCount(runId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM nara_source_payload_processing_jobs WHERE collection_run_id = ?",
            Int::class.java,
            runId,
        ) ?: 0
}
