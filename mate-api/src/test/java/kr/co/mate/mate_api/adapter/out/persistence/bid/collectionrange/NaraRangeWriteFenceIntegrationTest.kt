package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeLockedWriteContext
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWritePurpose
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource

@SpringBootTest(properties = ["mate.nara.range-collection.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NaraRangeWriteFenceIntegrationTest.TimeConfiguration::class)
class NaraRangeWriteFenceIntegrationTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    // DB 접수·예약 계약은 허용된 실행 조건으로 검증하고 비활성 경계는 별도 회귀에서 검사한다.
    @MockitoBean private lateinit var collectionAvailability: ManualCollectionAvailabilityPort

    @Autowired private lateinit var create: NaraRangeCollectionCreateUseCase

    @Autowired private lateinit var preview: NaraRangeCollectionPreviewUseCase

    @Autowired private lateinit var query: NaraRangeCollectionQueryUseCase

    @Autowired private lateinit var prepare: NaraRangeAttemptPreparationUseCase

    @Autowired private lateinit var claim: NaraRangeAttemptClaimUseCase

    @Autowired private lateinit var runs: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var jobs: NaraSourcePayloadProcessingJobPort

    @Autowired private lateinit var fence: NaraRangeWriteFenceService

    @Autowired private lateinit var links: NaraRangeWriteLinkagePort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var json: JsonMapper

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var clock: TestClock

    @Autowired private lateinit var dataSource: DataSource

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun fenceTestClock(): TestClock = TestClock()
    }

    class TestClock : Clock() {
        val current = AtomicReference(Instant.parse("2026-09-10T00:00:00Z"))

        override fun instant(): Instant = current.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
    }

    @BeforeEach fun clean() {
        jdbc.execute(
            "TRUNCATE nara_range_collection_requests, nara_range_collection_policy_events, " +
                "nara_collection_coverage_managed_scopes, nara_collection_runs, " +
                "nara_source_payload_processing_jobs RESTART IDENTITY CASCADE",
        )
        jdbc.execute("UPDATE nara_range_collection_group_guards SET policy_sequence=0")
        clock.current.set(now)
    }

    @Test fun `actual default RC succeeds while no TX readonly RR and serializable refuse`() {
        assertThrows<IllegalTransactionStateException> { fence.beginForRun(null, null) }
        TransactionTemplate(transactions).executeWithoutResult {
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isNull()
            assertThat(links.transactionMode().readCommitted).isTrue()
            fence.verifyBeforeFinish(fence.beginForRun(null, null))
        }
        for (isolation in listOf(TransactionDefinition.ISOLATION_REPEATABLE_READ, TransactionDefinition.ISOLATION_SERIALIZABLE)) {
            assertThat(error { tx().apply { isolationLevel = isolation }.executeWithoutResult { fence.beginForRun(null, null) } })
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
        assertThat(error { tx().apply { isReadOnly = true }.executeWithoutResult { fence.beginForRun(null, null) } })
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
    }

    @Test fun `requires new suspension rejects outer marker and restores it only to outer transaction`() {
        lateinit var outer: NaraRangeLockedWriteContext
        lateinit var inner: NaraRangeLockedWriteContext
        tx().executeWithoutResult {
            outer = fence.beginForRun(null, null)
            val outerPid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)
            assertThat(
                error {
                    tx().apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }.executeWithoutResult {
                        assertThat(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)).isNotEqualTo(outerPid)
                        fence.verifyBeforeFinish(outer)
                    }
                },
            ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
            tx().apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }.executeWithoutResult {
                inner = fence.beginForRun(null, null)
                fence.verifyBeforeFinish(inner)
            }
            fence.verifyBeforeFinish(outer)
        }
        for (context in listOf(outer, inner)) {
            assertThat(error { tx().executeWithoutResult { fence.verifyBeforeFinish(context) } })
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
    }

    @Test fun `separate real autocommit connection is rejected even while Spring transaction is active`() {
        tx().executeWithoutResult {
            dataSource.connection.use { connection ->
                assertThat(connection.autoCommit).isTrue()
                val isolated = NaraRangeWriteLinkagePersistenceAdapter(DSL.using(connection, SQLDialect.POSTGRES))
                assertThat(isolated.transactionMode().autoCommit).isTrue()
                val unsafe =
                    NaraRangeWriteFenceService(
                        isolated,
                        mock(NaraRangeAttemptPort::class.java),
                        mock(NaraRangeReservationPort::class.java),
                        mock(NaraCollectionRunOperationAcceptancePort::class.java),
                        mock(NaraCollectionCoveragePort::class.java),
                        clock,
                    )
                assertThat(error { unsafe.beginForRun(null, null) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
            }
        }
    }

    @Test fun `bound run requires owner and changed deterministic keys cannot become legacy`() {
        val bound = bound()
        assertThat(error { tx().executeWithoutResult { fence.beginForRun(bound.runId, null) } })
            .isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
        for (changedKey in listOf("ordinary-bound", "mate-range-attempt:999")) {
            assertThat(
                error {
                    tx().executeWithoutResult {
                        jdbc.update("UPDATE nara_collection_runs SET collection_run_key=? WHERE id=?", changedKey, bound.runId)
                        fence.beginForRun(bound.runId, owner(bound))
                    }
                },
            ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        tx().executeWithoutResult { fence.verifyBeforeFinish(fence.beginForRun(bound.runId, owner(bound))) }
        val orphan = legacyRun("mate-range-attempt:orphan")
        assertThat(error { tx().executeWithoutResult { fence.beginForRun(orphan, null) } })
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        val legacy = legacyRun(UUID.randomUUID().toString())
        tx().executeWithoutResult {
            val context = fence.beginForRun(legacy, null)
            assertThat(context.ownership).isNull()
            fence.verifyBeforeFinish(context)
        }
    }

    @Test fun `server job claim issues real owner and actual returned claim is verified without fence locking job`() {
        val bound = bound()
        val job = accept(bound)
        tx().executeWithoutResult {
            val context = fence.beginForJob(job, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)
            assertThat(context.ownership).isEqualTo(owner(bound))
            // 다른 연결의 NOWAIT job 잠금 성공은 fence가 job row lock을 취하지 않았다는 실제 DB 근거다.
            tx().apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }.executeWithoutResult {
                assertThat(
                    jdbc.queryForObject(
                        "SELECT id FROM nara_source_payload_processing_jobs WHERE id=? FOR UPDATE NOWAIT",
                        Long::class.java,
                        job,
                    ),
                ).isEqualTo(job)
            }
            val actual = claimJob(job)
            fence.verifyLockedJob(context, actual)
            fence.verifyBeforeFinish(context)
        }
        assertThat(
            jdbc.queryForObject(
                "SELECT processing_attempt_count FROM nara_source_payload_processing_jobs WHERE id=?",
                Int::class.java,
                job,
            ),
        ).isEqualTo(1)
    }

    @Test fun `post conditional claim rejection rolls back processing token status and attempt count`() {
        val bound = bound()
        val job = accept(bound)
        val before = jobState(job)
        assertThat(
            error {
                tx().executeWithoutResult {
                    val context = fence.beginForJob(job, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)
                    val actual = claimJob(job)
                    assertThat(actual.processingAttemptCount).isEqualTo(1)
                    clock.current.set(now.plusSeconds(120))
                    fence.verifyLockedJob(context, actual)
                }
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
        assertThat(jobState(job)).isEqualTo(before)
    }

    @Test fun `actual job mismatch and skipped verification rollback conditional update`() {
        val bound = bound()
        val job = accept(bound)
        val before = jobState(job)
        for (skip in listOf(false, true)) {
            assertThat(
                error {
                    tx().executeWithoutResult {
                        val context = fence.beginForJob(job, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)
                        val actual = claimJob(job)
                        if (!skip) fence.verifyLockedJob(context, actual.copy(collectionRunId = 999))
                        fence.verifyBeforeFinish(context)
                    }
                },
            ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            assertThat(jobState(job)).isEqualTo(before)
        }
    }

    @Test fun `deleted missing cross-linked raw and deleted run never become normal legacy`() {
        val bound = bound()
        val job = accept(bound)
        for (sql in listOf(
            "UPDATE bid_notice_source_payloads SET deleted_at=now() WHERE processing_job_id=$job",
            "DELETE FROM bid_notice_source_payloads WHERE processing_job_id=$job",
            "UPDATE bid_notice_source_payloads SET collection_run_id=NULL WHERE processing_job_id=$job",
            "UPDATE nara_collection_runs SET deleted_at=now() WHERE id=${bound.runId}",
        )) {
            assertThat(
                error {
                    tx().executeWithoutResult {
                        val valid = fence.beginForJob(job, owner(bound), NaraRangeWritePurpose.OWNED_WRITE)
                        assertThat(valid.ownership).isEqualTo(owner(bound))
                        if (sql.startsWith("DELETE FROM bid_notice_source_payloads")) {
                            // 기존 FK를 존중하며 이 테스트 transaction의 metadata만 먼저 제거한다.
                            jdbc.update("DELETE FROM nara_collection_coverage_pages WHERE processing_job_id=?", job)
                        }
                        jdbc.execute(sql)
                        fence.beginForJob(job, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)
                    }
                },
            ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
    }

    @Test fun `missing LIST operation is corruption while normal own transaction terminal is fenced and rolled back`() {
        val bound = bound()
        assertThat(
            error {
                tx().executeWithoutResult {
                    jdbc.update("DELETE FROM nara_collection_run_operations WHERE collection_run_id=?", bound.runId)
                    fence.beginForRun(bound.runId, owner(bound))
                }
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(
            error {
                tx().executeWithoutResult {
                    val context = fence.beginForRun(bound.runId, owner(bound))
                    jdbc.update("UPDATE nara_collection_run_operations SET status='COMPLETED' WHERE collection_run_id=?", bound.runId)
                    fence.verifyBeforeFinish(context)
                }
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM nara_collection_run_operations WHERE collection_run_id=?",
                String::class.java,
                bound.runId,
            ),
        ).isEqualTo("PENDING")
    }

    @Test fun `same transaction current pointer and reset changes cannot pass final verification`() {
        val bound = bound()
        assertThat(
            error {
                tx().executeWithoutResult {
                    val context = fence.beginForRun(bound.runId, owner(bound))
                    jdbc.update(
                        "UPDATE nara_range_collection_targets SET status='QUEUED',current_attempt_id=NULL WHERE id=?",
                        bound.targetId,
                    )
                    fence.verifyBeforeFinish(context)
                }
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
        assertThat(
            error {
                tx().executeWithoutResult {
                    val context = fence.beginForRun(bound.runId, owner(bound))
                    jdbc.update(
                        "INSERT INTO nara_range_collection_policy_events " +
                            "(event_id,source_operation,query_type,window_start,window_end_exclusive," +
                            "event_type,policy_sequence,confirmed_at) " +
                            "VALUES (?,?,'REGISTERED_AT',?,?,'ADMIN_RESUMED',1,?)",
                        UUID.randomUUID().toString(),
                        group.sourceOperation.name,
                        bound.coveragePlan.windowStart.atOffset(ZoneOffset.UTC),
                        bound.coveragePlan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                        now.atOffset(ZoneOffset.UTC),
                    )
                    fence.verifyBeforeFinish(context)
                }
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
    }

    @Test fun `group and run lock wait observe fresh expiry and terminal without corrupt-history classification`() {
        for (resource in listOf("group", "run")) {
            val bound = bound()
            race(bound, resource) { clock.current.set(now.plusSeconds(120)) }
            clock.current.set(now)
            jdbc.update("UPDATE nara_range_collection_target_groups SET reservation_status='RELEASED'")
        }
    }

    @Test fun `normal terminal committed during group wait is fenced not corrupt identity`() {
        val bound = bound()
        race(bound, "group") {
            jdbc.update("UPDATE nara_collection_run_operations SET status='COMPLETED' WHERE collection_run_id=?", bound.runId)
            jdbc.update("UPDATE nara_collection_runs SET status='COMPLETED' WHERE id=?", bound.runId)
        }
    }

    @Test fun `advisory wait after actual job claim expires and rolls back all job changes`() {
        val bound = bound()
        val job = accept(bound)
        val before = jobState(job)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        val blocker =
            pool.submit(
                Callable {
                    tx().executeWithoutResult {
                        jdbc.execute("SELECT pg_advisory_xact_lock(914225)")
                        locked.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                    }
                },
            )
        try {
            check(locked.await(10, TimeUnit.SECONDS))
            val worker =
                pool.submit(
                    Callable {
                        error {
                            tx().executeWithoutResult {
                                val context = fence.beginForJob(job, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)
                                fence.verifyLockedJob(context, claimJob(job))
                                pid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                                entered.countDown()
                                jdbc.execute("SELECT pg_advisory_xact_lock(914225)")
                                fence.verifyBeforeFinish(context)
                            }
                        }
                    },
                )
            check(entered.await(10, TimeUnit.SECONDS))
            awaitBlocked(pid.get())
            clock.current.set(now.plusSeconds(120))
            release.countDown()
            blocker.get(10, TimeUnit.SECONDS)
            assertThat(worker.get(10, TimeUnit.SECONDS)).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
            assertThat(jobState(job)).isEqualTo(before)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    private fun race(
        bound: NaraRangeAttemptResult,
        resource: String,
        change: () -> Unit,
    ) {
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        val blocker =
            pool.submit(
                Callable {
                    tx().executeWithoutResult {
                        if (resource == "group") {
                            jdbc.queryForList("SELECT * FROM nara_range_collection_group_guards FOR UPDATE")
                        } else {
                            jdbc.queryForList("SELECT id FROM nara_collection_runs WHERE id=? FOR UPDATE", bound.runId)
                        }
                        locked.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                        change()
                    }
                },
            )
        try {
            check(locked.await(10, TimeUnit.SECONDS))
            val worker =
                pool.submit(
                    Callable {
                        error {
                            tx().executeWithoutResult {
                                pid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                                entered.countDown()
                                fence.beginForRun(bound.runId, owner(bound))
                            }
                        }
                    },
                )
            check(entered.await(10, TimeUnit.SECONDS))
            awaitBlocked(pid.get())
            release.countDown()
            blocker.get(10, TimeUnit.SECONDS)
            assertThat(worker.get(10, TimeUnit.SECONDS)).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    private fun awaitBlocked(pid: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?))>0", Boolean::class.java, pid) == true) return
            Thread.sleep(20)
        }
        error("worker PID $pid did not enter a real database lock wait")
    }

    private fun bound(): NaraRangeAttemptResult {
        val selection = NaraRangeSelection(now.minusSeconds(3600), now.minusSeconds(1800), setOf(group))
        val plan = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "쓰기 검산 테스트",
                    true,
                    NaraRangePreviewConfirmation(plan.previewedAt, plan.plan.stateFingerprint),
                    "fence-test",
                ),
            )
        val target =
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        val ready = prepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
        return claim.claim(
            NaraRangeAttemptClaimCommand(ready.requestId, ready.targetId, ready.attemptId, ready.dagRunId, UUID.randomUUID()),
        )
    }

    private fun owner(bound: NaraRangeAttemptResult) =
        NaraRangeWriteOwnership(bound.attemptId, bound.runId!!, bound.claim!!.claimKey, bound.claim!!.generation)

    private fun accept(bound: NaraRangeAttemptResult): Long {
        val date = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneId.of("Asia/Seoul"))
        val start = date.format(bound.coveragePlan.windowStart)
        val end = date.format(bound.coveragePlan.windowEndExclusive.minusSeconds(60))
        val key = UUID.randomUUID().toString()
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                group.sourceOperation,
                SourceCollectionMode.BACKFILL,
                key,
                json.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":100,"inqryBgnDt":"$start","inqryEndDt":"$end"}"""),
                json.readTree("""{"response":{"header":{"resultCode":"03"}}}"""),
                now.atOffset(ZoneOffset.UTC),
                bound.runId,
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                rangeOwnership = owner(bound),
            ),
        )
        return jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?", Long::class.java, key)!!
    }

    private fun legacyRun(key: String) =
        runs
            .create(
                NaraCollectionRunCreateCommand(
                    key,
                    NaraCollectionMode.BACKFILL,
                    now.minusSeconds(3600).atOffset(ZoneOffset.UTC),
                    now.minusSeconds(1801).atOffset(ZoneOffset.UTC),
                    listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                ),
            ).collectionRunId

    private fun claimJob(job: Long) =
        jobs.claim(
            NaraSourcePayloadJobClaimCommand(
                job,
                UUID.randomUUID(),
                now.atOffset(ZoneOffset.UTC),
                now.minusSeconds(600).atOffset(ZoneOffset.UTC),
                4,
            ),
        )!!

    private fun jobState(job: Long) =
        jdbc.queryForMap("SELECT status,processing_token,processing_attempt_count FROM nara_source_payload_processing_jobs WHERE id=?", job)

    private fun tx() = TransactionTemplate(transactions).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun error(action: () -> Unit) = assertThrows<MateException> { action() }.errorCode
}
