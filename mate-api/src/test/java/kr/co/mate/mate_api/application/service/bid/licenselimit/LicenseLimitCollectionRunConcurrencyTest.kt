package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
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
class LicenseLimitCollectionRunConcurrencyTest {
    @Autowired
    private lateinit var ingestionService: BidNoticeLicenseLimitSourcePayloadIngestionService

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
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
    }

    @Test
    @DisplayName("원문 접수가 잠금을 먼저 가지면 완료 요청은 기다린 뒤 pending Job을 포함해 거부된다")
    fun ingestLocksFirst_completionWaitsAndSeesPendingJob() {
        val runId = createRun("license-ingest-first")
        val lockAcquired = CountDownLatch(1)
        val releaseIngestion = CountDownLatch(1)
        val ingestion =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    operationAcceptancePort.lockForPayloadIngestion(runId, NaraCollectionRunOperation.LICENSE_LIMIT)
                    lockAcquired.countDown()
                    releaseIngestion.await(2, TimeUnit.SECONDS)
                    ingestionService.ingest(ingestCommand(runId, "license-late-page"))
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
        assertThat(licenseJobCount(runId)).isOne()
    }

    @Test
    @DisplayName("완료가 잠금을 먼저 가지면 terminal 상태의 신규 requestKey 접수는 기다린 뒤 거부된다")
    fun completionLocksFirst_newRequestWaitsAndIsRejected() {
        val runId = createRun("license-completion-first-new")
        val existing = ingestCommand(runId, "license-existing")
        ingestionService.ingest(existing)
        markLicenseJobProcessed(existing.requestKey)
        val completionLocked = CountDownLatch(1)
        val releaseCompletion = CountDownLatch(1)
        val completion = submitHeldCompletion(runId, completionLocked, releaseCompletion)
        assertThat(completionLocked.await(2, TimeUnit.SECONDS)).isTrue()

        val ingestionStarted = CountDownLatch(1)
        val ingestion =
            executor.submit {
                ingestionStarted.countDown()
                ingestionService.ingest(ingestCommand(runId, "license-new-after-complete"))
            }
        assertBlocked(ingestion, ingestionStarted)
        releaseCompletion.countDown()
        completion.get(2, TimeUnit.SECONDS)

        assertThatThrownBy { ingestion.get(2, TimeUnit.SECONDS) }
            .hasCauseInstanceOf(MateException::class.java)
        assertThat(licenseJobCount(runId)).isOne()
    }

    @Test
    @DisplayName("완료가 잠금을 먼저 가져도 기존 requestKey 재요청은 duplicate로 반환한다")
    fun completionLocksFirst_existingRequestReturnsDuplicate() {
        val runId = createRun("license-completion-first-duplicate")
        val existing = ingestCommand(runId, "license-existing-retry")
        ingestionService.ingest(existing)
        markLicenseJobProcessed(existing.requestKey)
        val completionLocked = CountDownLatch(1)
        val releaseCompletion = CountDownLatch(1)
        val completion = submitHeldCompletion(runId, completionLocked, releaseCompletion)
        assertThat(completionLocked.await(2, TimeUnit.SECONDS)).isTrue()

        val duplicateStarted = CountDownLatch(1)
        val duplicate: Future<BidNoticeLicenseLimitSourcePayloadIngestResult> =
            executor.submit<BidNoticeLicenseLimitSourcePayloadIngestResult> {
                duplicateStarted.countDown()
                ingestionService.ingest(existing)
            }
        assertBlocked(duplicate, duplicateStarted)
        releaseCompletion.countDown()
        completion.get(2, TimeUnit.SECONDS)

        assertThat(duplicate.get(2, TimeUnit.SECONDS).duplicate).isTrue()
        assertThat(licenseJobCount(runId)).isOne()
    }

    @Test
    @DisplayName("같은 수집 실행의 같은 pageNo를 다른 requestKey로 접수하면 두 번째 Job을 만들지 않는다")
    fun ingest_sameRunAndPageWithDifferentRequestKey_rejectsDuplicatePage() {
        val runId = createRun("license-duplicate-page")

        ingestionService.ingest(ingestCommand(runId, "license-duplicate-page-first"))

        assertThatThrownBy {
            ingestionService.ingest(ingestCommand(runId, "license-duplicate-page-second"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(licenseJobCount(runId)).isOne()
    }

    private fun createRun(key: String): Long {
        val runId =
            collectionRunPort
                .saveIfAbsent(
                    NaraCollectionRunSaveCommand(
                        collectionRunKey = key,
                        collectionMode = NaraCollectionMode.INCREMENTAL,
                        windowStart = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
                        windowEnd = OffsetDateTime.parse("2026-07-15T09:29:59+09:00"),
                        operations =
                            listOf(
                                NaraCollectionRunOperation.BID_NOTICE_LIST,
                                NaraCollectionRunOperation.LICENSE_LIMIT,
                            ),
                        startedAt = OffsetDateTime.parse("2026-07-15T09:30:00+09:00"),
                    ),
                ).collectionRunId
        val bidNoticeId = insertBidNotice()
        insertBidNoticeListPayload(runId)
        insertRunNotice(runId, bidNoticeId)
        collectionRunPort.completeOperation(completeCommand(runId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        return runId
    }

    private fun insertBidNotice(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES ('RUN-NOTICE', '00', '테스트 공고', 'CONSTRUCTION', 'NORMAL') RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertBidNoticeListPayload(runId: Long) {
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation,
                        business_type, query_type, page_no, status, item_count, succeeded_item_count, processed_at
                    ) VALUES (
                        'BID_NOTICE_LIST', ?, ?, 'BID_NOTICE_LIST',
                        'CONSTRUCTION', 'REGISTERED_AT', 1, 'PROCESSED', 1, 1, ?
                    ) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "bid-list-$runId",
                    runId,
                    COMPLETED_AT,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_source_payloads (
                processing_job_id, source, operation, collection_mode, request_key,
                request_params, payload_json, fetched_at, item_count, collection_run_id, collection_operation
            ) VALUES (?, 'NARA', 'GET_BID_PBLANC_LIST_INFO_CNSTWK', 'INCREMENTAL', ?,
                CAST('{}' AS jsonb), CAST('{}' AS jsonb), ?, 1, ?, 'BID_NOTICE_LIST')
            """.trimIndent(),
            jobId,
            "bid-list-payload-$runId",
            COMPLETED_AT,
            runId,
        )
    }

    private fun insertRunNotice(
        runId: Long,
        bidNoticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices (collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord)
            VALUES (?, ?, 'RUN-NOTICE', '00')
            """.trimIndent(),
            runId,
            bidNoticeId,
        )
    }

    private fun ingestCommand(
        runId: Long,
        requestKey: String,
    ) = BidNoticeLicenseLimitSourcePayloadIngestCommand(
        source = "NARA",
        operation = "getBidPblancListInfoLicenseLimit",
        requestKey = requestKey,
        bidNtceNo = null,
        bidNtceOrd = null,
        requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
        payloadJson =
            jsonMapper.readTree(
                """
                {"response":{"header":{"resultCode":"00"},"body":{"items":{"item":{
                  "bidNtceNo":"RUN-NOTICE","bidNtceOrd":"00","lmtGrpNo":"1","lmtSno":"1"
                }}}}}
                """.trimIndent(),
            ),
        fetchedAt = COMPLETED_AT.minusMinutes(1),
        requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
        collectionRunId = runId,
        collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
    )

    private fun markLicenseJobProcessed(requestKey: String) {
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET status = 'PROCESSED', succeeded_item_count = 1, processed_at = ?, updated_at = ?
            WHERE request_key = ?
            """.trimIndent(),
            COMPLETED_AT,
            COMPLETED_AT,
            requestKey,
        )
    }

    private fun submitCompletion(
        runId: Long,
        started: CountDownLatch,
    ): Future<*> =
        executor.submit {
            started.countDown()
            collectionRunPort.completeOperation(completeCommand(runId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }

    private fun submitHeldCompletion(
        runId: Long,
        locked: CountDownLatch,
        release: CountDownLatch,
    ): Future<*> =
        executor.submit {
            TransactionTemplate(transactionManager).executeWithoutResult {
                collectionRunPort.completeOperation(completeCommand(runId, NaraCollectionRunOperation.LICENSE_LIMIT))
                locked.countDown()
                release.await(2, TimeUnit.SECONDS)
            }
        }

    private fun completeCommand(
        runId: Long,
        operation: NaraCollectionRunOperation,
    ) = NaraCollectionRunOperationCompleteSaveCommand(runId, operation, COMPLETED_AT)

    private fun assertBlocked(
        future: Future<*>,
        started: CountDownLatch,
    ) {
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue()
        assertThatThrownBy { future.get(200, TimeUnit.MILLISECONDS) }
            .isInstanceOf(TimeoutException::class.java)
    }

    private fun operationStatus(runId: Long): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT status FROM nara_collection_run_operations
                WHERE collection_run_id = ? AND operation = 'LICENSE_LIMIT'
                """.trimIndent(),
                String::class.java,
                runId,
            ),
        )

    private fun licenseJobCount(runId: Long): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM nara_source_payload_processing_jobs
                WHERE collection_run_id = ? AND collection_operation = 'LICENSE_LIMIT'
                """.trimIndent(),
                Int::class.java,
                runId,
            ),
        )

    private companion object {
        private val COMPLETED_AT = OffsetDateTime.parse("2026-07-15T10:00:00+09:00")
    }
}
