package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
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
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BidNoticeBaseAmountRecheckRunConcurrencyTest {
    @Autowired
    private lateinit var service: BidNoticeBaseAmountRecheckRunService

    @Autowired
    private lateinit var collectionRunPort: NaraCollectionRunPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    private val executor = Executors.newFixedThreadPool(2)

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        executor.awaitTermination(2, TimeUnit.SECONDS)
    }

    @Test
    @DisplayName("generic saveIfAbsent는 정규화한 collectionRunKey로 잠그고 저장한다")
    fun saveIfAbsent_sameKey_waitsForAdvisoryLock() {
        val lockAcquired = CountDownLatch(1)
        val releaseLock = CountDownLatch(1)
        val holder =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    collectionRunPort.lockCollectionRunKey("generic-lock-key")
                    lockAcquired.countDown()
                    releaseLock.await(2, TimeUnit.SECONDS)
                }
            }
        assertThat(lockAcquired.await(2, TimeUnit.SECONDS)).isTrue()

        val contenderStarted = CountDownLatch(1)
        val contender =
            executor.submit(
                Callable<NaraCollectionRunSaveResult> {
                    contenderStarted.countDown()
                    collectionRunPort.saveIfAbsent(saveCommand("  generic-lock-key  "))
                },
            )
        assertThat(contenderStarted.await(2, TimeUnit.SECONDS)).isTrue()
        assertThatThrownBy { contender.get(200, TimeUnit.MILLISECONDS) }
            .isInstanceOf(TimeoutException::class.java)

        releaseLock.countDown()
        holder.get(2, TimeUnit.SECONDS)
        val result = contender.get(2, TimeUnit.SECONDS)
        assertThat(result.duplicate).isFalse()
        assertThat(result.collectionRunKey).isEqualTo("generic-lock-key")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT collection_run_key FROM nara_collection_runs WHERE id = ?",
                String::class.java,
                result.collectionRunId,
            ),
        ).isEqualTo("generic-lock-key")
    }

    @Test
    @DisplayName("서로 다른 Run key가 동시에 같은 후보를 선택해도 snapshot은 한 Run에만 저장한다")
    fun create_differentKeysCompeteForSameTarget_savesSingleSnapshot() {
        insertEligibleTarget()
        val start = CountDownLatch(1)
        val ready = CountDownLatch(2)
        val futures =
            listOf("recheck-race-a", "recheck-race-b").map { key ->
                executor.submit(
                    Callable<BidNoticeBaseAmountRecheckRunCreateResult> {
                        ready.countDown()
                        start.await(2, TimeUnit.SECONDS)
                        service.create(createCommand(key))
                    },
                )
            }
        assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue()
        start.countDown()

        val results = futures.map { it.get(5, TimeUnit.SECONDS) }

        assertThat(results.map { it.targets.size }.sorted()).containsExactly(0, 1)
        assertThat(count("bid_notice_base_amount_collection_run_targets")).isEqualTo(1)
        assertThat(count("nara_collection_runs")).isEqualTo(1)
    }

    @Test
    @DisplayName("같은 정규화 Run key의 동시 요청은 한 snapshot을 만들고 둘 다 같은 대상을 반환한다")
    fun create_sameNormalizedKeyConcurrently_returnsSingleImmutableSnapshot() {
        insertEligibleTarget()
        val start = CountDownLatch(1)
        val ready = CountDownLatch(2)
        val futures =
            listOf("recheck-same-key", "  recheck-same-key  ").map { key ->
                executor.submit(
                    Callable<BidNoticeBaseAmountRecheckRunCreateResult> {
                        ready.countDown()
                        start.await(2, TimeUnit.SECONDS)
                        service.create(createCommand(key))
                    },
                )
            }
        assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue()
        start.countDown()

        val results = futures.map { it.get(5, TimeUnit.SECONDS) }

        assertThat(results.map { it.collectionRunId }.distinct()).hasSize(1)
        assertThat(results.map { it.targets.single().requestKey }.distinct()).hasSize(1)
        assertThat(results.map { it.duplicate }).containsExactlyInAnyOrder(false, true)
        assertThat(count("bid_notice_base_amount_collection_run_targets")).isEqualTo(1)
        assertThat(count("nara_collection_runs")).isEqualTo(1)
    }

    @Test
    @DisplayName("snapshot은 Run 대상과 requestKey를 각각 unique로 보존한다")
    fun create_snapshot_rejectsDuplicateRunTargetAndRequestKey() {
        val bidNoticeId = insertEligibleTarget()
        val created = service.create(createCommand("recheck-unique-source"))
        val collectionRunId = requireNotNull(created.collectionRunId)
        val requestKey = created.targets.single().requestKey

        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amount_collection_run_targets (
                    collection_run_id, bid_notice_id, target_type, selected_next_check_at, request_key
                ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?)
                """.trimIndent(),
                collectionRunId,
                bidNoticeId,
                ELIGIBLE_NEXT_CHECK_AT,
                "$requestKey:duplicate-target",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val otherRun = collectionRunPort.saveIfAbsent(saveCommand("recheck-unique-other"))
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amount_collection_run_targets (
                    collection_run_id, bid_notice_id, target_type, selected_next_check_at, request_key
                ) VALUES (?, ?, 'BASE_AMOUNT', ?, ?)
                """.trimIndent(),
                otherRun.collectionRunId,
                bidNoticeId,
                ELIGIBLE_NEXT_CHECK_AT,
                requestKey,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertEligibleTarget(): Long {
        val bidNoticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date)
                    VALUES ('R26BK-RACE', '00', '자동 재확인 경쟁 테스트', 'CONSTRUCTION', 'NORMAL', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    ELIGIBLE_BID_END_AT,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status, next_check_at)
            VALUES (?, 'UNCHECKED', ?)
            """.trimIndent(),
            bidNoticeId,
            ELIGIBLE_NEXT_CHECK_AT,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, calculation_status)
            VALUES (?, 'WAITING_BASE_AMOUNT', 'NOT_REQUESTED')
            """.trimIndent(),
            bidNoticeId,
        )
        return bidNoticeId
    }

    private fun createCommand(key: String) =
        BidNoticeBaseAmountRecheckRunCreateCommand(
            collectionRunKey = key,
            windowStart = NOW.minusMinutes(5),
            windowEnd = NOW,
            limit = 100,
        )

    private fun saveCommand(key: String) =
        NaraCollectionRunSaveCommand(
            collectionRunKey = key,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = NOW.minusMinutes(5),
            windowEnd = NOW,
            operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
            startedAt = NOW,
        )

    private fun count(table: String): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-05T01:00:00Z")
        private val ELIGIBLE_BID_END_AT = OffsetDateTime.parse("2099-01-01T00:00:00Z")
        private val ELIGIBLE_NEXT_CHECK_AT = OffsetDateTime.parse("2020-01-01T00:00:00Z")
    }
}
