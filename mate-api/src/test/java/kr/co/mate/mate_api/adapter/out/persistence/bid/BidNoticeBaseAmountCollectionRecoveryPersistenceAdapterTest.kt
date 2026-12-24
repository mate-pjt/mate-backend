package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureResult
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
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
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeBaseAmountCollectionRecoveryPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeBaseAmountCollectionRecoveryPort

    @Autowired
    private lateinit var service: BidNoticeBaseAmountTechnicalFailureService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_collection_failure_events
            WHERE request_key LIKE 'technical-failure-test-%'
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_collection_target_states
            WHERE bid_notice_id IN (
                SELECT id FROM bid_notices WHERE bid_ntce_no LIKE 'TF%'
            )
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            DELETE FROM nara_collection_run_operations
            WHERE collection_run_id IN (
                SELECT id FROM nara_collection_runs
                WHERE collection_run_key LIKE 'technical-failure-test-%'
            )
            """.trimIndent(),
        )
        jdbcTemplate.update(
            "DELETE FROM nara_collection_runs WHERE collection_run_key LIKE 'technical-failure-test-%'",
        )
        jdbcTemplate.update("DELETE FROM bid_notices WHERE bid_ntce_no LIKE 'TF%'")
    }

    @DisplayName("같은 requestKey의 동시 실패 보고는 실패 이력 한 건과 실패 횟수 한 번으로 수렴한다")
    @Test
    fun recordFailure_sameRequestKeyConcurrently_incrementsExactlyOnce() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()
        val command = command(collectionRunId, bidNoticeId, "technical-failure-test-concurrent-${UUID.randomUUID()}")
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                (1..2).map {
                    executor.submit<BidNoticeBaseAmountTechnicalFailureResult?> {
                        start.await(5, TimeUnit.SECONDS)
                        TransactionTemplate(transactionManager).execute { service.recordFailure(command) }
                    }
                }
            start.countDown()
            val results = futures.map(Future<BidNoticeBaseAmountTechnicalFailureResult?>::get).map(::requireNotNull)

            assertThat(results.map { it.duplicate }).containsExactlyInAnyOrder(false, true)
            assertThat(results.map { it.consecutiveFailureCount }).containsOnly(1)
            assertThat(countFailureEvents(command.requestKey)).isOne()
            assertThat(findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)["consecutive_failure_count"])
                .isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @DisplayName("정상 관찰 초기화는 현재 기술 lifecycle만 초기화하고 마지막 실패 정보와 이력은 보존한다")
    @Test
    fun reset_existingFailure_preservesFailureAuditFields() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()
        val requestKey = "technical-failure-test-reset-${UUID.randomUUID()}"
        val command = command(collectionRunId, bidNoticeId, requestKey)
        TransactionTemplate(transactionManager).execute { service.recordFailure(command) }
        val before = findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)

        TransactionTemplate(transactionManager).execute {
            service.reset(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        }

        val after = findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        assertThat(after["technical_status"]).isEqualTo("ACTIVE")
        assertThat(after["consecutive_failure_count"]).isEqualTo(0)
        assertThat(after["technical_retry_at"]).isNull()
        assertThat(after["needs_review_at"]).isNull()
        assertThat(after["last_failure_at"]).isEqualTo(before["last_failure_at"])
        assertThat(after["last_failure_code"]).isEqualTo("NARA_TIMEOUT")
        assertThat(after["last_failure_message"]).isEqualTo("나라장터 호출 시간이 초과됐습니다.")
        assertThat(after["last_failure_request_key"]).isEqualTo(requestKey)
        assertThat(countFailureEvents(requestKey)).isOne()
    }

    @DisplayName("ACTIVE 상태의 실패 횟수 4회처럼 불가능한 lifecycle은 DB가 거부한다")
    @Test
    fun insert_invalidTechnicalLifecycle_rejectsByDatabaseConstraint() {
        val bidNoticeId = insertBidNotice()

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amount_collection_target_states (
                    bid_notice_id, target_type, technical_status, consecutive_failure_count,
                    last_failure_at, last_failure_code, last_failure_message, last_failure_request_key
                ) VALUES (?, 'BASE_AMOUNT', 'ACTIVE', 4, ?, 'E500', '실패', ?)
                """.trimIndent(),
                bidNoticeId,
                SAVED_AT,
                "technical-failure-test-invalid-${UUID.randomUUID()}",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @DisplayName("자동 실패 문맥은 활성 공고와 해당 Run의 BASE_AMOUNT operation이 함께 있을 때만 존재한다")
    @Test
    fun existsAutomaticFailureContext_requiresNoticeAndBaseAmountOperation() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()

        assertThat(port.existsAutomaticFailureContext(collectionRunId, bidNoticeId)).isTrue()
        assertThat(port.existsAutomaticFailureContext(collectionRunId, Long.MAX_VALUE)).isFalse()
        assertThat(port.existsAutomaticFailureContext(Long.MAX_VALUE, bidNoticeId)).isFalse()

        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = ? WHERE id = ?", SAVED_AT, bidNoticeId)
        assertThat(port.existsAutomaticFailureContext(collectionRunId, bidNoticeId)).isFalse()
    }

    @DisplayName("4회 실패로 NEEDS_REVIEW가 된 상태는 잠금 조회 후 ACTIVE로 재개할 수 있다")
    @Test
    fun resumeTechnicalState_needsReview_resetsLifecycleAndPreservesFailureAudit() {
        val bidNoticeId = insertBidNotice()
        repeat(4) { index ->
            val collectionRunId = insertCollectionRun()
            service.recordFailure(
                command(
                    collectionRunId,
                    bidNoticeId,
                    "technical-failure-test-resume-$index-${UUID.randomUUID()}",
                ),
            )
        }
        val before = findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        val target =
            TransactionTemplate(transactionManager).execute {
                port.findResumeTargetForUpdate(
                    bidNoticeId,
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                )
            }

        port.resumeTechnicalState(
            BidNoticeBaseAmountTechnicalStateResumeCommand(
                bidNoticeId,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                SAVED_AT.plusHours(1),
            ),
        )

        val after = findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        assertThat(target?.technicalStatus?.name).isEqualTo("NEEDS_REVIEW")
        assertThat(target?.consecutiveFailureCount).isEqualTo(4)
        assertThat(after["technical_status"]).isEqualTo("ACTIVE")
        assertThat(after["consecutive_failure_count"]).isEqualTo(0)
        assertThat(after["last_resumed_at"]).isNotNull()
        assertThat(after["last_failure_code"]).isEqualTo(before["last_failure_code"])
        assertThat(after["last_failure_request_key"]).isEqualTo(before["last_failure_request_key"])
    }

    @DisplayName("재개 기준일은 마감일이고, 마감일이 없으면 개찰일이며, 둘 다 없으면 비어 있다")
    @Test
    fun findResumeTargetForUpdate_recheckBaseDate_fallsBackToOpenDate() {
        val openAt = OffsetDateTime.parse("2026-09-02T11:00:00+09:00")
        val bidNoticeId = insertBidNotice()

        fun baseDate() =
            TransactionTemplate(transactionManager)
                .execute { port.findResumeTargetForUpdate(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT) }
                ?.recheckBaseDate
                ?.toInstant()

        jdbcTemplate.update("UPDATE bid_notices SET open_date = ? WHERE id = ?", openAt, bidNoticeId)
        assertThat(baseDate()).isEqualTo(OffsetDateTime.parse("2026-08-30T10:00:00+09:00").toInstant())
        jdbcTemplate.update("UPDATE bid_notices SET bid_end_date = NULL WHERE id = ?", bidNoticeId)
        assertThat(baseDate()).isEqualTo(openAt.toInstant())
        jdbcTemplate.update("UPDATE bid_notices SET open_date = NULL WHERE id = ?", bidNoticeId)
        assertThat(baseDate()).isNull()
    }

    @DisplayName("재개하는 동안에는 다른 처리가 공고 날짜를 정정할 수 없다")
    @Test
    fun findResumeTargetForUpdate_locksNotice() {
        val bidNoticeId = insertBidNotice()
        val correction =
            TransactionTemplate(transactionManager).apply {
                propagationBehavior =
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW
            }

        TransactionTemplate(transactionManager).executeWithoutResult {
            port.findResumeTargetForUpdate(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)

            assertThatThrownBy {
                correction.executeWithoutResult {
                    jdbcTemplate.execute("SET LOCAL lock_timeout = '200ms'")
                    jdbcTemplate.update("UPDATE bid_notices SET open_date = now() WHERE id = ?", bidNoticeId)
                }
            }.hasStackTraceContaining("lock timeout")
        }
    }

    @DisplayName("같은 공고의 BASE_AMOUNT와 A_VALUE 실패 상태는 실제 DB에서도 서로 독립적이다")
    @Test
    fun recordFailure_differentTargetTypes_createIndependentRows() {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()

        TransactionTemplate(transactionManager).execute {
            service.recordFailure(
                command(
                    collectionRunId,
                    bidNoticeId,
                    "technical-failure-test-base-${UUID.randomUUID()}",
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                ),
            )
            service.recordFailure(
                command(
                    collectionRunId,
                    bidNoticeId,
                    "technical-failure-test-a-${UUID.randomUUID()}",
                    BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                ),
            )
        }

        assertThat(findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)["consecutive_failure_count"])
            .isEqualTo(1)
        assertThat(findState(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.A_VALUE)["consecutive_failure_count"])
            .isEqualTo(1)
        assertThat(countStates(bidNoticeId)).isEqualTo(2)
    }

    private fun command(
        collectionRunId: Long,
        bidNoticeId: Long,
        requestKey: String,
        targetType: BidNoticeBaseAmountCollectionTargetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
    ) = BidNoticeBaseAmountTechnicalFailureCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        failureSource = BidNoticeBaseAmountCollectionFailureSource.NARA_CALL,
        processingJobId = null,
        errorCode = "NARA_TIMEOUT",
        errorMessage = "나라장터 호출 시간이 초과됐습니다.",
    )

    private fun insertBidNotice(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                bid_end_date
            ) VALUES (?, '000', '기술 실패 persistence 테스트 공고', 'CONSTRUCTION', 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "TF${UUID.randomUUID().toString().replace("-", "").take(12)}",
            OffsetDateTime.parse("2026-08-30T10:00:00+09:00"),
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
                ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "technical-failure-test-${UUID.randomUUID()}",
                SAVED_AT.minusMinutes(30),
                SAVED_AT,
                SAVED_AT.minusMinutes(30),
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

    private fun findState(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): Map<String, Any?> =
        requireNotNull(
            jdbcTemplate.queryForMap(
                """
                SELECT *
                FROM bid_notice_base_amount_collection_target_states
                WHERE bid_notice_id = ?
                  AND target_type = ?
                """.trimIndent(),
                bidNoticeId,
                targetType.name,
            ),
        )

    private fun countFailureEvents(requestKey: String): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bid_notice_base_amount_collection_failure_events
                WHERE request_key = ?
                """.trimIndent(),
                Int::class.java,
                requestKey,
            ),
        )

    private fun countStates(bidNoticeId: Long): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bid_notice_base_amount_collection_target_states
                WHERE bid_notice_id = ?
                """.trimIndent(),
                Int::class.java,
                bidNoticeId,
            ),
        )

    private companion object {
        private val SAVED_AT = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
    }
}
