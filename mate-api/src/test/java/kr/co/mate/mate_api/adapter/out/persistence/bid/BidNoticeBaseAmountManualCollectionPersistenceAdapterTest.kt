package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionStaleRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeBaseAmountManualCollectionPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeBaseAmountManualCollectionPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_manual_collection_requests
            WHERE idempotency_key LIKE 'manual-persistence-test-%'
            """.trimIndent(),
        )
        jdbcTemplate.update(
            "DELETE FROM nara_source_payload_processing_jobs WHERE request_key LIKE 'manual-persistence-test-job-%'",
        )
        jdbcTemplate.update(
            """
            DELETE FROM nara_collection_run_operations
            WHERE collection_run_id IN (
                SELECT id FROM nara_collection_runs
                WHERE collection_run_key LIKE 'manual-persistence-test-%'
            )
            """.trimIndent(),
        )
        jdbcTemplate.update(
            "DELETE FROM nara_collection_runs WHERE collection_run_key LIKE 'manual-persistence-test-%'",
        )
        jdbcTemplate.update("DELETE FROM bid_notices WHERE bid_ntce_no LIKE 'MP%'")
        jdbcTemplate.update("DELETE FROM platform_operators WHERE login_id LIKE 'manual-persistence-test-%'")
    }

    @DisplayName("동시에 같은 PENDING 요청을 claim해도 한 worker만 processing token을 획득한다")
    @Test
    fun claim_samePendingRequestConcurrently_onlyOneWorkerWins() {
        val requestId = insertPendingRequest()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                (1..2).map {
                    executor.submit<BidNoticeBaseAmountManualCollectionRecord?> {
                        start.await(5, TimeUnit.SECONDS)
                        TransactionTemplate(transactionManager).execute {
                            port.claim(requestId, UUID.randomUUID(), NOW)
                        }
                    }
                }
            start.countDown()
            val results = futures.map(Future<BidNoticeBaseAmountManualCollectionRecord?>::get)
            val winner = results.filterNotNull().single()

            assertThat(results.count { it == null }).isOne()
            assertThat(winner.processingToken).isNotNull()
            val row = findRequest(requestId)
            assertThat(row["status"]).isEqualTo("PROCESSING")
            assertThat(row["processing_token"]).isEqualTo(winner.processingToken)
            assertThat((row["processing_started_at"] as Timestamp).toInstant()).isEqualTo(NOW.toInstant())
        } finally {
            executor.shutdownNow()
        }
    }

    @DisplayName("processingStartedAt이 30분 경계와 같거나 이전인 요청만 stale 후보가 된다")
    @Test
    fun findStaleProcessing_atExactBoundary_isInclusive() {
        val beforeId = insertProcessingRequest(NOW.minusMinutes(30).minusNanos(1_000))
        val exactId = insertProcessingRequest(NOW.minusMinutes(30))
        insertProcessingRequest(NOW.minusMinutes(30).plusNanos(1_000))

        val candidates = port.findStaleProcessing(NOW.minusMinutes(30), 100)

        assertThat(candidates.map { it.requestId }).containsExactly(beforeId, exactId)
    }

    @DisplayName("PENDING 조회는 상태를 필터링하고 생성 순서와 limit을 적용해 ID와 생성 시각을 반환한다")
    @Test
    fun findPending_mixedStatusesAndTiedCreatedAt_filtersOrdersLimitsAndMapsFields() {
        val processingId = insertPendingRequest(createdAt = NOW.minusHours(4))
        port.claim(processingId, UUID.randomUUID(), NOW.minusMinutes(10))
        val oldestId = insertPendingRequest(createdAt = NOW.minusHours(3))
        val tiedFirstId = insertPendingRequest(createdAt = NOW.minusHours(2))
        insertPendingRequest(createdAt = NOW.minusHours(2))

        val candidates = port.findPending(2)

        assertThat(candidates.map { it.requestId }).containsExactly(oldestId, tiedFirstId)
        assertThat(candidates.map { it.createdAt.toInstant() })
            .containsExactly(NOW.minusHours(3).toInstant(), NOW.minusHours(2).toInstant())
    }

    @DisplayName("stale 조회는 상태와 시작 시각을 필터링하고 정렬·limit 후 Job ID와 token을 반환한다")
    @Test
    fun findStaleProcessing_mixedCandidates_filtersOrdersLimitsAndMapsFields() {
        insertPendingRequest(createdAt = NOW.minusDays(1))
        val oldestId = insertPendingRequest()
        val oldestToken = UUID.fromString("212187fd-6d2e-45f0-b0c8-535449466c7f")
        val oldestJobId = insertProcessingJob()
        port.claim(oldestId, oldestToken, NOW.minusMinutes(32))
        port.linkProcessingJob(oldestId, oldestToken, oldestJobId, NOW.minusMinutes(32))
        val nextId = insertPendingRequest()
        val nextToken = UUID.fromString("4bc43219-4ef4-4720-a321-b1541fbbc3bc")
        val nextJobId = insertProcessingJob()
        port.claim(nextId, nextToken, NOW.minusMinutes(31))
        port.linkProcessingJob(nextId, nextToken, nextJobId, NOW.minusMinutes(31))
        insertProcessingRequest(NOW.minusMinutes(30))
        insertProcessingRequest(NOW.minusMinutes(29))

        val candidates = port.findStaleProcessing(NOW.minusMinutes(30), 2)

        assertThat(candidates)
            .containsExactly(
                BidNoticeBaseAmountManualCollectionStaleRecord(oldestId, oldestJobId, oldestToken),
                BidNoticeBaseAmountManualCollectionStaleRecord(nextId, nextJobId, nextToken),
            )
    }

    @DisplayName("stale 복구는 현재 token만 PENDING으로 되돌리고 이전 token은 no-op이다")
    @Test
    fun recoverPending_staleAndCurrentTokens_onlyCurrentTokenChangesState() {
        val requestId = insertPendingRequest()
        val currentToken = UUID.fromString("5ff00d11-33c8-4cc6-a16c-31c506bfa8ba")
        TransactionTemplate(transactionManager).execute {
            port.claim(requestId, currentToken, NOW.minusMinutes(31))
        }

        val staleResult =
            TransactionTemplate(transactionManager).execute {
                port.recoverPending(requestId, UUID.randomUUID(), NOW)
            }
        val currentResult =
            TransactionTemplate(transactionManager).execute {
                port.recoverPending(requestId, currentToken, NOW)
            }

        assertThat(staleResult).isFalse()
        assertThat(currentResult).isTrue()
        val row = findRequest(requestId)
        assertThat(row["status"]).isEqualTo("PENDING")
        assertThat(row["processing_token"]).isNull()
        assertThat(row["processing_started_at"]).isNull()
    }

    @DisplayName("신규 요청 저장은 공고와 요청 식별 정보를 보존하고 활성·PENDING 조회에서 같은 행을 반환한다")
    @Test
    fun insertAndQueries_validRequest_roundTripAllIdentityFields() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()
        val idempotencyKey = "manual-persistence-test-${UUID.randomUUID()}"
        val requestKey = "BASE_AMOUNT_MANUAL:$collectionRunId:BASE_AMOUNT:$bidNoticeId"
        val manualExecutionId = UUID.randomUUID()
        val operatorId = insertPlatformOperator()

        val notice = TransactionTemplate(transactionManager).execute { port.lockActiveNotice(bidNoticeId) }
        port.lockIdempotencyKey(idempotencyKey)
        port.lockRequestKey(requestKey)
        val inserted =
            port.insert(
                BidNoticeBaseAmountManualCollectionInsertCommand(
                    manualExecutionId = manualExecutionId,
                    idempotencyKey = idempotencyKey,
                    bidNoticeId = bidNoticeId,
                    targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                    businessType = BidType.CONSTRUCTION,
                    collectionRunId = collectionRunId,
                    requestKey = requestKey,
                    requestedByPrincipal = "operator",
                    requestedByOperatorId = operatorId,
                    createdAt = NOW,
                ),
            )

        assertThat(notice?.bidNoticeId).isEqualTo(bidNoticeId)
        assertThat(inserted.manualExecutionId).isEqualTo(manualExecutionId)
        assertThat(inserted.status).isEqualTo(BidNoticeBaseAmountManualCollectionStatus.PENDING)
        assertThat(port.findByIdempotencyKey(idempotencyKey)).isEqualTo(inserted)
        assertThat(port.findActive(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)).isEqualTo(inserted)
        assertThat(port.findPending(1).map { it.requestId }).contains(inserted.requestId)
        assertThat(port.findByIdForUpdate(inserted.requestId)).isEqualTo(inserted)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT requested_by_operator_id FROM bid_notice_base_amount_manual_collection_requests WHERE id = ?",
                Long::class.java,
                inserted.requestId,
            ),
        ).isEqualTo(operatorId)
    }

    @DisplayName("현재 token만 처리 Job을 연결하고 해당 Job으로 요청을 잠금 조회할 수 있다")
    @Test
    fun linkProcessingJob_currentToken_linksExactlyOnce() {
        val requestId = insertPendingRequest()
        val token = UUID.randomUUID()
        val claimed = requireNotNull(port.claim(requestId, token, NOW))
        val jobId = insertProcessingJob()

        val staleTokenResult = port.linkProcessingJob(requestId, UUID.randomUUID(), jobId, NOW.plusSeconds(1))
        val linked = port.linkProcessingJob(requestId, token, jobId, NOW.plusSeconds(1))
        val duplicate = port.linkProcessingJob(requestId, token, jobId, NOW.plusSeconds(2))

        assertThat(staleTokenResult).isFalse()
        assertThat(linked).isTrue()
        assertThat(duplicate).isFalse()
        assertThat(port.findByProcessingJobIdForUpdate(jobId)?.requestId).isEqualTo(claimed.requestId)
    }

    @DisplayName("연결된 Job의 PROCESSING 요청은 SUCCEEDED로 한 번만 완료된다")
    @Test
    fun complete_matchingJob_succeedsExactlyOnce() {
        val requestId = insertPendingRequest()
        val token = UUID.randomUUID()
        port.claim(requestId, token, NOW)
        val jobId = insertProcessingJob()
        assertThat(port.linkProcessingJob(requestId, token, jobId, NOW)).isTrue()
        val command =
            BidNoticeBaseAmountManualCollectionCompleteCommand(
                requestId,
                jobId,
                BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
                NOW.plusMinutes(1),
            )

        assertThat(port.complete(command)).isTrue()
        assertThat(port.complete(command)).isFalse()
        assertThat(findRequest(requestId)["status"]).isEqualTo("SUCCEEDED")
    }

    @DisplayName("성공 완료 API는 SUCCEEDED와 NO_DATA 외 상태를 받지 않는다")
    @Test
    fun complete_invalidTerminalStatus_rejectsBeforeDatabaseUpdate() {
        assertThatThrownBy {
            port.complete(
                BidNoticeBaseAmountManualCollectionCompleteCommand(
                    1,
                    1,
                    BidNoticeBaseAmountManualCollectionStatus.FAILED,
                    NOW,
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @DisplayName("나라장터 호출 단계 실패는 Job 없이 오류 감사 정보를 저장하고 중복 확정은 no-op이다")
    @Test
    fun fail_withoutJob_savesErrorAuditExactlyOnce() {
        val requestId = insertPendingRequest()
        port.claim(requestId, UUID.randomUUID(), NOW)
        val command =
            BidNoticeBaseAmountManualCollectionFailCommand(
                requestId,
                null,
                "NARA-500",
                "일시 장애",
                NOW.plusMinutes(1),
            )

        assertThat(port.fail(command)).isTrue()
        assertThat(port.fail(command)).isFalse()
        val row =
            jdbcTemplate.queryForMap(
                """
                SELECT status, last_error_code, last_error_message, completed_at
                FROM bid_notice_base_amount_manual_collection_requests
                WHERE id = ?
                """.trimIndent(),
                requestId,
            )
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["last_error_code"]).isEqualTo("NARA-500")
        assertThat(row["last_error_message"]).isEqualTo("일시 장애")
        assertThat((row["completed_at"] as Timestamp).toInstant()).isEqualTo(NOW.plusMinutes(1).toInstant())
    }

    @DisplayName("같은 공고와 대상에는 PENDING 또는 PROCESSING 수동 요청을 둘 이상 만들 수 없다")
    @Test
    fun insert_secondActiveRequestForSameTarget_rejectsByDatabaseConstraint() {
        val firstRequestId = insertPendingRequest()
        val bidNoticeId =
            jdbcTemplate.queryForObject(
                "SELECT bid_notice_id FROM bid_notice_base_amount_manual_collection_requests WHERE id = ?",
                Long::class.java,
                firstRequestId,
            ) ?: error("수동 요청 공고를 찾을 수 없습니다.")

        assertThatThrownBy { insertPendingRequest(bidNoticeId) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @DisplayName("PROCESSING 상태인데 token과 시작 시각이 없는 행은 DB lifecycle 제약이 거부한다")
    @Test
    fun insert_invalidProcessingLifecycle_rejectsByDatabaseConstraint() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amount_manual_collection_requests (
                    manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type, status,
                    collection_run_id, request_key, requested_by_principal
                ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'PROCESSING', ?, ?, 'internal-api')
                """.trimIndent(),
                UUID.randomUUID(),
                "manual-persistence-test-${UUID.randomUUID()}",
                bidNoticeId,
                collectionRunId,
                "BASE_AMOUNT_MANUAL:$collectionRunId:BASE_AMOUNT:$bidNoticeId",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertProcessingRequest(processingStartedAt: OffsetDateTime): Long {
        val requestId = insertPendingRequest()
        val claimed =
            TransactionTemplate(transactionManager).execute {
                port.claim(requestId, UUID.randomUUID(), processingStartedAt)
            }
        assertThat(claimed).isNotNull()
        return requestId
    }

    private fun insertPendingRequest(
        bidNoticeId: Long = insertBidNotice(),
        createdAt: OffsetDateTime = NOW.minusHours(1),
    ): Long {
        val collectionRunId = insertCollectionRun()
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_base_amount_manual_collection_requests (
                manual_execution_id,
                idempotency_key,
                bid_notice_id,
                target_type,
                business_type,
                status,
                collection_run_id,
                request_key,
                requested_by_principal,
                created_at,
                updated_at
            ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'PENDING', ?, ?, 'internal-api', ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            UUID.randomUUID(),
            "manual-persistence-test-${UUID.randomUUID()}",
            bidNoticeId,
            collectionRunId,
            "BASE_AMOUNT_MANUAL:$collectionRunId:${BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT}:$bidNoticeId",
            createdAt,
            createdAt,
        ) ?: error("수동 요청 테스트 데이터를 저장할 수 없습니다.")
    }

    private fun insertBidNotice(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date)
            VALUES (?, '000', '수동 요청 persistence 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "MP${UUID.randomUUID().toString().replace("-", "").take(12)}",
            NOW.plusDays(1),
        ) ?: error("공고 테스트 데이터를 저장할 수 없습니다.")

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
                ) VALUES (?, 'MANUAL_REPAIR', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "manual-persistence-test-${UUID.randomUUID()}",
                NOW,
                NOW,
                NOW,
            ) ?: error("Collection Run 테스트 데이터를 저장할 수 없습니다.")
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            collectionRunId,
        )
        return collectionRunId
    }

    private fun insertProcessingJob(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, business_type, status)
            VALUES ('BASE_AMOUNT', ?, 'CONSTRUCTION', 'RECEIVED')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "manual-persistence-test-job-${UUID.randomUUID()}",
        ) ?: error("Job 테스트 데이터를 저장할 수 없습니다.")

    private fun insertPlatformOperator(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO platform_operators (login_id, password_hash, name)
            VALUES (?, 'encoded-password', '수동 요청 운영자')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "manual-persistence-test-${UUID.randomUUID()}",
        ) ?: error("수동 요청 PlatformOperator 테스트 데이터를 저장할 수 없습니다.")

    private fun findRequest(requestId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT status, processing_token, processing_started_at
            FROM bid_notice_base_amount_manual_collection_requests
            WHERE id = ?
            """.trimIndent(),
            requestId,
        )

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-07-29T06:00:00Z")
    }
}
