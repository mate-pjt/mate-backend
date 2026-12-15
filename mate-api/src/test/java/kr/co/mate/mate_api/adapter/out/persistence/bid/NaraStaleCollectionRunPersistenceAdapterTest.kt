package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunOperation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunPort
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
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(NaraStaleCollectionRunPersistenceAdapter::class, TestcontainersConfiguration::class)
class NaraStaleCollectionRunPersistenceAdapterTest {
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var port: NaraStaleCollectionRunPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs, nara_range_collection_requests RESTART IDENTITY CASCADE")
    }

    @DisplayName("기준 시각보다 먼저 만든 삭제되지 않은 실행의 대기·진행 중 작업만 찾는다")
    @Test
    fun findOpenOperations_returnsOnlyOpenOperationsOfOldRuns() {
        val oldRun = insertRun("old", CUTOFF.minusHours(1))
        insertOperation(oldRun, "BID_NOTICE_LIST", "COMPLETED")
        insertOperation(oldRun, "LICENSE_LIMIT", "RUNNING")
        insertOperation(oldRun, "PURCHASE_ITEM", "PENDING")
        val recentRun = insertRun("recent", CUTOFF.plusMinutes(1))
        insertOperation(recentRun, "BASE_AMOUNT", "PENDING")
        val deletedRun = insertRun("deleted", CUTOFF.minusHours(1), deletedAt = CUTOFF)
        insertOperation(deletedRun, "BASE_AMOUNT", "PENDING")
        val finishedRun = insertRun("finished", CUTOFF.minusHours(1))
        insertOperation(finishedRun, "BID_RESULT", "SKIPPED")

        val operations = port.findOpenOperations(CUTOFF, 100)

        assertThat(operations).containsExactly(
            NaraStaleCollectionRunOperation(oldRun, NaraCollectionRunOperation.LICENSE_LIMIT),
            NaraStaleCollectionRunOperation(oldRun, NaraCollectionRunOperation.PURCHASE_ITEM),
        )
    }

    @DisplayName("범위 수집 시도와 수동 수집 요청에 연결된 실행은 전용 복구에 맡기고 찾지 않는다")
    @Test
    fun findOpenOperations_excludesRunsOwnedByDedicatedRecovery() {
        val plainRun = insertRun("plain", CUTOFF.minusHours(1))
        insertOperation(plainRun, "BASE_AMOUNT", "PENDING")

        val (requestId, targetId) = insertRangeTarget()
        val boundRun = insertRun("range-bound", CUTOFF.minusHours(1))
        insertOperation(boundRun, "BID_NOTICE_LIST", "RUNNING")
        insertClaimedAttempt(requestId, targetId, attemptNumber = 1, collectionRunId = boundRun)
        val preparedAttemptId = insertPreparedAttempt(requestId, targetId, attemptNumber = 2)
        val keyOnlyRun = insertRun(CUTOFF.minusHours(1), collectionRunKey = "mate-range-attempt:$preparedAttemptId")
        insertOperation(keyOnlyRun, "BID_NOTICE_LIST", "PENDING")

        val baseAmountManualRun = insertRun("base-amount-manual", CUTOFF.minusHours(1))
        insertOperation(baseAmountManualRun, "BASE_AMOUNT", "PENDING")
        insertBaseAmountManualRequest(baseAmountManualRun, insertNotice("STALE-BA"))
        val purchaseItemManualRun = insertRun("purchase-item-manual", CUTOFF.minusHours(1))
        insertOperation(purchaseItemManualRun, "PURCHASE_ITEM", "PENDING")
        insertPurchaseItemManualRequest(purchaseItemManualRun, insertNotice("STALE-PI"))

        val operations = port.findOpenOperations(CUTOFF, 100)

        assertThat(operations).containsExactly(
            NaraStaleCollectionRunOperation(plainRun, NaraCollectionRunOperation.BASE_AMOUNT),
        )
    }

    private fun insertRangeTarget(): Pair<Long, Long> {
        jdbcTemplate.update("INSERT INTO nara_range_collection_actor_guards(actor) VALUES ('stale-test') ON CONFLICT DO NOTHING")
        val requestId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_range_collection_requests
                    (request_key,body_fingerprint,actor,accepted_at,status,mode,page_size,reason,force_confirmed,
                     window_start,window_end_exclusive,selected_seconds,accepted_seconds,excluded_seconds,conflicting_seconds,
                     selected_interval_count,accepted_interval_count,excluded_interval_count,conflicting_interval_count,
                     target_count,selection_fully_scheduled)
                    VALUES ('00000000-0000-0000-0000-000000000001',repeat('a',64),'stale-test',now(),'ACCEPTED',
                     'FORCE',10,'stale',true,'2026-09-01 01:00Z','2026-09-01 01:30Z',1800,1800,0,0,1,1,0,0,1,true)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                ),
            )
        val targetId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_range_collection_targets
                    (request_id,ordinal,window_start,window_end_exclusive,status,queue_deadline_at)
                    VALUES (?,0,'2026-09-01 01:00Z','2026-09-01 01:30Z','QUEUED',now()+interval '1 day') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestId,
                ),
            )
        return requestId to targetId
    }

    private fun insertPreparedAttempt(
        requestId: Long,
        targetId: Long,
        attemptNumber: Int,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_range_collection_attempts
                (request_id,target_id,window_start,window_end_exclusive,page_size,queue_deadline_at,attempt_number,prepared_at,status)
                VALUES (?,?,'2026-09-01 01:00Z','2026-09-01 01:30Z',10,now()+interval '1 day',?,now(),'PREPARED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestId,
                targetId,
                attemptNumber,
            ),
        )

    private fun insertClaimedAttempt(
        requestId: Long,
        targetId: Long,
        attemptNumber: Int,
        collectionRunId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_range_collection_attempts
            (request_id,target_id,window_start,window_end_exclusive,page_size,queue_deadline_at,attempt_number,prepared_at,status,
             claim_key,claim_generation,claimed_at,lease_expires_at,current_lease_expires_at,processing_deadline_at,collection_run_id)
            VALUES (?,?,'2026-09-01 01:00Z','2026-09-01 01:30Z',10,now()+interval '1 day',?,now(),'CLAIMED',
             gen_random_uuid(),1,now(),now()+interval '1 hour',now()+interval '1 hour',now()+interval '2 hour',?)
            """.trimIndent(),
            requestId,
            targetId,
            attemptNumber,
            collectionRunId,
        )
    }

    private fun insertNotice(bidNtceNo: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date)
                VALUES (?, '000', '오래된 수집 실행 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "$bidNtceNo-${UUID.randomUUID().toString().take(8)}",
                CUTOFF.plusDays(1),
            ),
        )

    private fun insertBaseAmountManualRequest(
        runId: Long,
        bidNoticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_manual_collection_requests (
                manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type, status,
                collection_run_id, request_key, requested_by_principal
            ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'PENDING', ?, ?, 'internal-api')
            """.trimIndent(),
            UUID.randomUUID(),
            "stale-test-${UUID.randomUUID()}",
            bidNoticeId,
            runId,
            "BASE_AMOUNT_MANUAL:$runId:BASE_AMOUNT:$bidNoticeId",
        )
    }

    private fun insertPurchaseItemManualRequest(
        runId: Long,
        bidNoticeId: Long,
    ) {
        val targetId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_targets(
                        collection_run_id, bid_notice_id, business_type, direct_request_key
                    ) VALUES (?, ?, 'GOODS', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    bidNoticeId,
                    "stale-test-target-$runId",
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_purchase_item_manual_collection_requests (
                manual_execution_id, idempotency_key, bid_notice_id, business_type,
                collection_run_id, collection_target_id, requested_by_principal
            ) VALUES (gen_random_uuid(), ?, ?, 'GOODS', ?, ?, 'internal-api')
            """.trimIndent(),
            "stale-test-${UUID.randomUUID()}",
            bidNoticeId,
            runId,
            targetId,
        )
    }

    private fun insertRun(
        key: String,
        createdAt: OffsetDateTime,
        deletedAt: OffsetDateTime? = null,
    ): Long = insertRun(createdAt, "stale-test:$key", deletedAt)

    private fun insertRun(
        createdAt: OffsetDateTime,
        collectionRunKey: String,
        deletedAt: OffsetDateTime? = null,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs
                    (collection_run_key, collection_mode, window_start, window_end, status, started_at, created_at, updated_at, deleted_at)
                VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                collectionRunKey,
                createdAt,
                createdAt.plusMinutes(5),
                createdAt,
                createdAt,
                createdAt,
                deletedAt,
            ),
        )

    private fun insertOperation(
        runId: Long,
        operation: String,
        status: String,
    ) {
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, ?, ?)",
            runId,
            operation,
            status,
        )
    }

    private companion object {
        private val CUTOFF = OffsetDateTime.of(2026, 12, 14, 4, 0, 0, 0, ZoneOffset.UTC)
    }
}
