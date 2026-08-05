package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraCollectionRunReadinessConsistencyTest {
    @Autowired
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    @MockitoSpyBean
    private lateinit var sourcePayloadJobReadinessPort: NaraSourcePayloadJobReadinessPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("준비 상태 조회 중 원문이 커밋돼도 Job과 대상 집계는 같은 DB snapshot을 사용한다")
    fun getReadiness_sourcePayloadCommittedBetweenAggregates_returnsConsistentSnapshot() {
        val runId = insertRunWithMissingTarget()
        val jobAggregateRead = CountDownLatch(1)
        val releaseReadiness = CountDownLatch(1)
        val blockFirstRead = AtomicBoolean(true)
        val executor = Executors.newSingleThreadExecutor()
        val readinessPortSpy =
            AopTestUtils.getUltimateTargetObject<NaraSourcePayloadJobReadinessPort>(sourcePayloadJobReadinessPort)
        doAnswer { invocation ->
            val result = invocation.callRealMethod() as NaraSourcePayloadJobReadinessResult
            if (blockFirstRead.compareAndSet(true, false)) {
                jobAggregateRead.countDown()
                check(releaseReadiness.await(2, TimeUnit.SECONDS)) {
                    "준비 상태 조회 대기가 시간 내에 해제되지 않았습니다."
                }
            }
            result
        }.`when`(readinessPortSpy).findReadiness(anyReadinessQuery())

        try {
            val readiness =
                executor.submit(
                    Callable {
                        readinessUseCase.getReadiness(readinessQuery(runId))
                    },
                )
            assertThat(jobAggregateRead.await(2, TimeUnit.SECONDS)).isTrue()

            TransactionTemplate(transactionManager).executeWithoutResult {
                insertSourceOutcome(runId)
            }
            releaseReadiness.countDown()

            val beforeCommitSnapshot = readiness.get(2, TimeUnit.SECONDS)
            assertThat(beforeCommitSnapshot.sourcePayloadCount).isZero()
            assertThat(beforeCommitSnapshot.targetSummary?.sourcePayloadReceivedTargetCount).isZero()
            assertThat(beforeCommitSnapshot.targetSummary?.missingTargetCount).isOne()
            assertThat(beforeCommitSnapshot.readyToComplete).isFalse()

            val afterCommitSnapshot = readinessUseCase.getReadiness(readinessQuery(runId))
            assertThat(afterCommitSnapshot.sourcePayloadCount).isOne()
            assertThat(afterCommitSnapshot.targetSummary?.sourcePayloadReceivedTargetCount).isOne()
            assertThat(afterCommitSnapshot.targetSummary?.missingTargetCount).isZero()
            assertThat(afterCommitSnapshot.readyToComplete).isTrue()
        } finally {
            releaseReadiness.countDown()
            executor.shutdownNow()
            executor.awaitTermination(2, TimeUnit.SECONDS)
        }
    }

    private fun insertRunWithMissingTarget(): Long {
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status
                    ) VALUES ('readiness-consistency', 'INCREMENTAL', ?, ?, 'RUNNING')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    NOW.minusMinutes(5),
                    NOW,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            runId,
        )
        val noticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                    VALUES ('READINESS-1', '00', '준비 상태 일관성 테스트', 'CONSTRUCTION', 'NORMAL')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets (
                collection_run_id, bid_notice_id, target_type, selected_next_check_at, request_key
            ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            NOW.minusMinutes(10),
            requestKey(runId),
        )
        return runId
    }

    private fun insertSourceOutcome(runId: Long) {
        val noticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT bid_notice_id FROM bid_notice_base_amount_collection_run_targets WHERE collection_run_id = ?",
                    Long::class.java,
                    runId,
                ),
            )
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation, status,
                        item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at
                    ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', 'PROCESSED', 1, 1, 0, 0, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey(runId),
                    runId,
                    NOW,
                ),
            )
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_base_amount_source_payloads (
                        processing_job_id, collection_run_id, collection_operation, source_operation,
                        request_scope, request_key, request_params, target_bid_notice_id,
                        requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                    ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', 'BID_NOTICE', ?, '{}'::jsonb, ?,
                              'READINESS-1', '00', 1, '{}'::jsonb, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    runId,
                    requestKey(runId),
                    noticeId,
                    NOW,
                ),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_base_amount_collection_run_targets
            SET source_payload_id = ?, updated_at = ?
            WHERE collection_run_id = ?
            """.trimIndent(),
            sourcePayloadId,
            NOW,
            runId,
        )
    }

    private fun readinessQuery(runId: Long) = NaraCollectionRunOperationReadinessQuery(runId, NaraCollectionRunOperation.BASE_AMOUNT)

    @Suppress("UNCHECKED_CAST")
    private fun anyReadinessQuery(): NaraSourcePayloadJobReadinessQuery =
        any(NaraSourcePayloadJobReadinessQuery::class.java)
            ?: NaraSourcePayloadJobReadinessQuery(1L, NaraCollectionRunOperation.BASE_AMOUNT)

    private fun requestKey(runId: Long) = "READINESS:$runId:BASE_AMOUNT"

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-05T01:00:00Z")
    }
}
