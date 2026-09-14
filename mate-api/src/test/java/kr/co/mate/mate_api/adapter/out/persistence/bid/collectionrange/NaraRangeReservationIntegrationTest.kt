package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(
    properties = [
        "mate.nara.range-collection.enabled=true",
        "mate.nara.range-collection.max-requests-per-minute=2", "mate.nara.range-collection.max-active-requests-per-actor=3",
    ],
)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NaraRangeReservationIntegrationTest.TimeConfiguration::class)
class NaraRangeReservationIntegrationTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    // DB 접수·예약 계약은 허용된 실행 조건으로 검증하고 비활성 경계는 별도 회귀에서 검사한다.
    @MockitoBean private lateinit var collectionAvailability: ManualCollectionAvailabilityPort

    @Autowired private lateinit var create: NaraRangeCollectionCreateUseCase

    @Autowired private lateinit var prepare: NaraRangeAttemptPreparationUseCase

    @Autowired private lateinit var preview: NaraRangeCollectionPreviewUseCase

    @Autowired private lateinit var query: NaraRangeCollectionQueryUseCase

    @Autowired private lateinit var admission: kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var clock: TestClock

    @Autowired private lateinit var runCreate: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var runFailure: NaraCollectionRunOperationFailureUseCase

    @Autowired private lateinit var worker: NaraSourcePayloadJobCoordinator

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val start = Instant.parse("2026-09-08T15:00:00Z")
    private val source = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK
    private val registered = NaraCollectionCoverageGroup(source, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = registered.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
    private val selection = NaraRangeSelection(start, start.plusSeconds(1800), setOf(registered))
    private val json = JsonMapper.builder().build()

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun rangeTestClock(): TestClock = TestClock()
    }

    class TestClock : Clock() {
        val current = AtomicReference(Instant.parse("2026-09-10T00:00:00Z"))

        override fun instant(): Instant = current.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
    }

    @BeforeEach fun clean() {
        jdbc.execute(
            "TRUNCATE TABLE nara_range_collection_requests, nara_range_collection_policy_events, " +
                "nara_collection_coverage_managed_scopes, nara_collection_runs, nara_source_payload_processing_jobs, bid_notices RESTART IDENTITY CASCADE",
        )
        clock.current.set(now)
    }

    @Test fun `same body restores original response and immutable pages without extending queue deadline`() {
        val command = command()
        val first = create.create(command)
        val detail = query.find(NaraRangeDetailQuery(first.requestId, NaraRangePageQuery(0, 1), NaraRangePageQuery(1, 1)))
        assertThat(detail.targets.totalElements).isEqualTo(1)
        assertThat(
            detail.targets.items
                .single()
                .queueDeadlineAt,
        ).isEqualTo(now.plusSeconds(7L * 86400))
        assertThat(detail.intervals.totalElements).isEqualTo(2)
        assertThat(detail.intervals.totalPages).isEqualTo(2)
        assertThat(
            detail.intervals.items
                .single()
                .kind,
        ).isEqualTo(NaraRangeIntervalKind.ACCEPTED)
        clock.current.set(now.plusSeconds(8L * 86400))
        assertThat(create.create(command.copy(actor = "other-service"))).isEqualTo(first)
        assertThat(query.findByKey(command.requestKey)).isEqualTo(first)
        assertThat(query.list(NaraRangePageQuery()).items).containsExactly(first)
        assertThat(
            query
                .find(NaraRangeDetailQuery(first.requestId))
                .targets.items
                .single()
                .queueDeadlineAt,
        ).isEqualTo(
            detail.targets.items
                .single()
                .queueDeadlineAt,
        )
        assertCounts(1)
        assertThat(count("nara_collection_runs")).isZero()
        assertThat(assertThrows<MateException> { create.create(command.copy(reason = "변경 사유")) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.REQUEST_KEY_CONFLICT)
        val blocked = command(actor = "fresh-service")
        assertThat(assertThrows<MateException> { create.create(blocked) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.NO_EXECUTABLE_TARGETS)
    }

    @Test fun `ordinary transaction rollback removes request target intervals reservation and managed scope together`() {
        val command = command()
        assertThrows<IllegalStateException> {
            transaction().executeWithoutResult {
                create.create(command)
                assertCounts(1)
                error("fixture failure after all writes")
            }
        }
        assertCounts(0)
        assertThat(count("nara_range_collection_request_intervals")).isZero()
        assertThat(assertThrows<MateException> { query.findByKey(command.requestKey) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.NOT_FOUND)
        assertThat(create.create(command).requestId).isPositive()
        assertCounts(1)
    }

    @Test fun `active count uses all targets not current page and unprepared review releases admission quota`() {
        val request = create.create(command(selection.copy(windowEndExclusive = start.plusSeconds(86400 + 1800))))
        assertThat(request.activeTargetCount).isEqualTo(2)
        val ids =
            jdbc.queryForList(
                "SELECT id FROM nara_range_collection_targets WHERE request_id=? ORDER BY ordinal",
                Long::class.java,
                request.requestId,
            )
        jdbc.update("UPDATE nara_range_collection_targets SET status='NEEDS_REVIEW' WHERE id=?", ids.first())
        val partial = query.find(NaraRangeDetailQuery(request.requestId, NaraRangePageQuery(0, 1)))
        assertThat(
            partial.targets.items
                .single()
                .status.name,
        ).isEqualTo("NEEDS_REVIEW")
        assertThat(
            partial.targets.items
                .single()
                .attemptId,
        ).isNull()
        assertThat(
            partial.targets.items
                .single()
                .runId,
        ).isNull()
        assertThat(partial.request.activeTargetCount).isEqualTo(1)
        assertThat(transaction().execute { admission.countAdmission(request.actor, now).activeRequests }).isEqualTo(1)
        jdbc.update("UPDATE nara_range_collection_targets SET status='NEEDS_REVIEW' WHERE id=?", ids.last())
        assertThat(query.findByKey(request.requestKey).activeTargetCount).isZero()
        assertThat(
            query
                .list(NaraRangePageQuery())
                .items
                .single()
                .activeTargetCount,
        ).isZero()
        assertThat(transaction().execute { admission.countAdmission(request.actor, now).activeRequests }).isZero()
    }

    @Test fun `different actors competing same group see first committed reservation after observed database lock wait`() {
        val first = command(actor = "actor-a")
        val second = command(actor = "actor-b")
        val results = race(first, second)
        assertThat(results.first.isSuccess).isTrue()
        assertThat((results.second.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.STALE_PLAN)
        assertCounts(1)
    }

    @Test fun `different actors same key restore committed winner after observed group lock wait`() {
        val first = command(actor = "actor-a")
        val results = race(first, first.copy(actor = "actor-b")) { clock.current.set(now.plusSeconds(121)) }
        assertThat(results.second.getOrThrow()).isEqualTo(results.first.getOrThrow())
        assertThat(results.second.getOrThrow().acceptedAt).isEqualTo(now)
        assertThat(results.second.getOrThrow().actor).isEqualTo("actor-a")
        assertCounts(1)
        assertThat(count("nara_range_collection_request_intervals")).isEqualTo(2)
    }

    @Test fun `preview expires during actual group lock wait using server clock acquired after lock`() {
        val results = race(command(actor = "actor-a"), command(actor = "actor-b")) { clock.current.set(now.plusSeconds(121)) }
        assertThat((results.second.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.PREVIEW_EXPIRED)
        assertCounts(1)
    }

    @Test fun `same actor quota serializes different group requests and duplicate recovery is free`() {
        val seed = command(selection.copy(windowStart = start.minusSeconds(60), windowEndExclusive = start), actor = "quota-actor")
        create.create(seed)
        val first = command(actor = "quota-actor")
        val second = command(selection.copy(expectedGroups = setOf(changed)), actor = "quota-actor")
        val results = race(first, second)
        assertThat(results.first.isSuccess).isTrue()
        assertThat((results.second.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.RATE_LIMITED)
        assertThat(create.create(first)).isEqualTo(results.first.getOrThrow())
        clock.current.set(now.plusSeconds(61))
        create.create(command(selection.copy(expectedGroups = setOf(changed)), actor = "quota-actor"))
        val fourth =
            command(
                selection.copy(windowStart = start.plusSeconds(1800), windowEndExclusive = start.plusSeconds(1860)),
                actor = "quota-actor",
            )
        assertThat(assertThrows<MateException> { create.create(fourth) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.RATE_LIMITED)
        assertCounts(3)
    }

    @Test fun `actual processed group in failed run permits no action only for certified selection`() {
        val run = certifyRegisteredGroupOfFailedRun()
        assertThat(jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, run)).isEqualTo("FAILED")
        val first = create.create(command())
        assertThat(first.status).isEqualTo(NaraRangeRequestStatus.NO_ACTION)
        assertThat(first.summary.targetCount).isZero()
        val detail = query.find(NaraRangeDetailQuery(first.requestId))
        assertThat(detail.targets.items).isEmpty()
        assertThat(detail.targets.totalElements).isZero()
        assertThat(detail.intervals.items.map { it.kind }).containsExactly(NaraRangeIntervalKind.SELECTED, NaraRangeIntervalKind.EXCLUDED)
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='BACKFILL_REQUEST'")).isOne()
        assertThat(create.create(command()).status).isEqualTo(NaraRangeRequestStatus.NO_ACTION)
        assertThat(assertThrows<MateException> { create.create(command()) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.RATE_LIMITED)
        val force = create.create(command(mode = NaraRangeRequestMode.FORCE, actor = "force-service"))
        assertThat(force.status).isEqualTo(NaraRangeRequestStatus.ACCEPTED)
        assertThat(force.summary.acceptedGroupDurationSeconds).isEqualTo(1800)
    }

    @Test fun `partial group evidence stores original selection with separate accepted and excluded intervals`() {
        certifyRegisteredGroupOfFailedRun()
        val selected = selection.copy(expectedGroups = setOf(registered, changed))
        val accepted = create.create(command(selected))
        assertThat(accepted.summary.selectionFullyScheduled).isFalse()
        assertThat(accepted.summary.selectedGroupDurationSeconds).isEqualTo(3600)
        assertThat(accepted.summary.acceptedGroupDurationSeconds).isEqualTo(1800)
        assertThat(accepted.summary.excludedGroupDurationSeconds).isEqualTo(1800)
        val before = query.find(NaraRangeDetailQuery(accepted.requestId))
        assertThat(
            before.targets.items
                .single()
                .expectedGroups,
        ).containsExactly(changed)
        assertThat(before.intervals.totalElements).isEqualTo(4)
        jdbc.execute("DELETE FROM nara_collection_coverage_verifications")
        assertThat(query.find(NaraRangeDetailQuery(accepted.requestId))).isEqualTo(before)
        assertThat(query.findByKey(accepted.requestKey).selection.expectedGroups).containsExactlyInAnyOrder(registered, changed)
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='BACKFILL_REQUEST'")).isEqualTo(2)
    }

    @Test fun `migration rejects mismatched target window invalid interval reason and duplicate attempt terminal`() {
        val accepted = create.create(command())
        assertThrows<DataIntegrityViolationException> {
            jdbc.execute("UPDATE nara_range_collection_target_groups SET window_start=window_start + INTERVAL '1 minute'")
        }
        assertThrows<DataIntegrityViolationException> {
            jdbc.execute("UPDATE nara_range_collection_request_intervals SET kind='EXCLUDED',reason=NULL WHERE kind='ACCEPTED'")
        }
        insertEvents(1, "FAILED")
        assertThrows<DataIntegrityViolationException> {
            jdbc.execute(
                "INSERT INTO nara_range_collection_policy_events SELECT 'other-id',source_operation,query_type,2," +
                    "window_start,window_end_exclusive,event_type,confirmed_at,attempt_id,verification_run_id FROM nara_range_collection_policy_events",
            )
        }
        assertThat(query.findByKey(accepted.requestKey).requestId).isEqualTo(accepted.requestId)
        assertThat(count("nara_range_collection_policy_events")).isOne()
    }

    @Test fun `policy history limit plus one fails whole preview without writing a request`() {
        insertEvents(10001, "ADMIN_RESUMED")
        assertThat(assertThrows<MateException> { command() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        assertCounts(0)
    }

    @Test fun `reservation limit plus one independently fails whole snapshot`() {
        create.create(command())
        jdbc.execute(
            """
            INSERT INTO nara_range_collection_targets(request_id,ordinal,window_start,window_end_exclusive,status,queue_deadline_at)
            SELECT request_id,n,window_start,window_end_exclusive,status,queue_deadline_at
            FROM nara_range_collection_targets CROSS JOIN generate_series(1,10000) n WHERE ordinal=0
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_range_collection_target_groups(target_id,source_operation,query_type,window_start,window_end_exclusive,reservation_status)
            SELECT id,'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT',window_start,window_end_exclusive,'HELD'
            FROM nara_range_collection_targets WHERE ordinal>0
            """.trimIndent(),
        )
        assertThat(count("nara_range_collection_policy_events")).isZero()
        assertThat(count("nara_collection_coverage_verifications")).isZero()
        assertThat(assertThrows<MateException> { command() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        assertThat(count("nara_range_collection_requests")).isOne()
    }

    @Test fun `invalid page offset and unsafe calendar input fail before database coercion`() {
        for (page in listOf(NaraRangePageQuery(-1, 20), NaraRangePageQuery(0, 101), NaraRangePageQuery(Int.MAX_VALUE, 100))) {
            assertThat(assertThrows<MateException> { query.list(page) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        assertThat(assertThrows<MateException> { command(selection.copy(windowStart = Instant.MIN)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertThat(assertThrows<MateException> { query.find(NaraRangeDetailQuery(0)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertCounts(0)
    }

    @Test fun `verification limit plus one independently fails before planning without reservations or events`() {
        jdbc.execute(
            """
            INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at,created_at,updated_at)
            SELECT 'bulk-proof-'||n,'INCREMENTAL','2026-09-08 15:00Z'::timestamptz,'2026-09-08 15:29:59Z'::timestamptz,
                'FAILED','2026-09-08 16:00Z'::timestamptz,'2026-09-08 16:00Z'::timestamptz,'2026-09-08 16:00Z'::timestamptz
            FROM generate_series(1,10001) n
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_plans(collection_run_id,version,window_start,window_end_exclusive,page_size)
            SELECT id,1,'2026-09-08 15:00Z'::timestamptz,'2026-09-08 15:30Z'::timestamptz,100 FROM nara_collection_runs
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_groups(collection_run_id,source_operation,query_type)
            SELECT id,'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT' FROM nara_collection_runs
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_verifications(collection_run_id,source_operation,query_type,verified_at,page_count,total_count)
            SELECT collection_run_id,source_operation,query_type,'2026-09-08 16:00Z'::timestamptz,1,0 FROM nara_collection_coverage_groups
            """.trimIndent(),
        )
        assertThat(count("nara_range_collection_target_groups")).isZero()
        assertThat(count("nara_range_collection_policy_events")).isZero()
        assertThat(assertThrows<MateException> { command() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        assertCounts(0)
    }

    private fun command(
        selected: NaraRangeSelection = selection,
        mode: NaraRangeRequestMode = NaraRangeRequestMode.MISSING_ONLY,
        actor: String = "test-service",
    ): NaraRangeCreateCommand {
        val result = preview.preview(NaraRangePreviewCommand(selected, mode, 100))
        return NaraRangeCreateCommand(
            UUID.randomUUID().toString(),
            selected,
            mode,
            100,
            "검증 요청",
            mode == NaraRangeRequestMode.FORCE,
            NaraRangePreviewConfirmation(result.previewedAt, result.plan.stateFingerprint),
            actor,
        )
    }

    private fun transaction() = TransactionTemplate(transactions).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun count(
        table: String,
        condition: String = "TRUE",
    ): Long = jdbc.queryForObject("SELECT count(*) FROM $table WHERE $condition", Long::class.java)!!

    private fun assertCounts(expected: Long) {
        for (table in listOf("requests", "targets", "target_groups")) assertThat(count("nara_range_collection_$table")).isEqualTo(expected)
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='BACKFILL_REQUEST'")).isEqualTo(expected)
    }

    private fun race(
        first: NaraRangeCreateCommand,
        second: NaraRangeCreateCommand,
        whileBlocked: () -> Unit = {},
    ): Pair<Result<NaraRangeRequestResult>, Result<NaraRangeRequestResult>> {
        val pool = Executors.newFixedThreadPool(2)
        val firstStored = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val secondPid = AtomicInteger()
        val firstError = AtomicReference<Throwable?>()
        try {
            val a =
                pool.submit(
                    Callable {
                        runCatching {
                            transaction().execute {
                                val result = create.create(first)
                                firstStored.countDown()
                                check(release.await(15, TimeUnit.SECONDS))
                                result
                            }!!
                        }.onFailure {
                            firstError.set(it)
                            firstStored.countDown()
                        }
                    },
                )
            check(firstStored.await(15, TimeUnit.SECONDS)) { "first transaction did not reach stored barrier" }
            firstError.get()?.let { throw it }
            val b =
                pool.submit(
                    Callable {
                        runCatching {
                            transaction().execute {
                                secondPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                                secondEntered.countDown()
                                create.create(second)
                            }!!
                        }
                    },
                )
            check(secondEntered.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked = jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, secondPid.get())!!
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).describedAs("second worker entered and PostgreSQL reports a blocking transaction").isTrue()
            whileBlocked()
            release.countDown()
            return a.get(15, TimeUnit.SECONDS) to b.get(15, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    private fun certifyRegisteredGroupOfFailedRun(): Long {
        val offset = OffsetDateTime.ofInstant(start, ZoneOffset.UTC)
        val operation = NaraCollectionRunOperation.BID_NOTICE_LIST
        val groups = listOf(registered, changed).map { NaraCollectionCoverageGroupCommand(it.sourceOperation, it.queryType) }
        val run =
            runCreate
                .create(
                    NaraCollectionRunCreateCommand(
                        "range-partial-proof",
                        NaraCollectionMode.BACKFILL,
                        offset,
                        offset.plusMinutes(30).minusSeconds(1),
                        listOf(operation),
                        NaraCollectionCoveragePlanCommand(1, offset, offset.plusMinutes(30), 2, groups),
                    ),
                ).collectionRunId
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                source,
                SourceCollectionMode.BACKFILL,
                "range-proof-page",
                json.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":2,"inqryBgnDt":"202609090000","inqryEndDt":"202609090029"}"""),
                json.readTree("""{"response":{"header":{"resultCode":"03"}}}"""),
                offset.plusHours(1),
                run,
                operation,
            ),
        )
        worker.process(
            jdbc.queryForObject(
                "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key='range-proof-page'",
                Long::class.java,
            )!!,
        )
        runFailure.fail(NaraCollectionRunOperationFailureCommand(run, operation, "SOURCE_FAILED", "다른 그룹 원천 실패"))
        assertThat(count("nara_collection_coverage_verifications")).isOne()
        return run
    }

    private fun insertEvents(
        rows: Int,
        type: String,
    ) {
        val attempt =
            if (type == "FAILED") {
                check(rows == 1)
                val targetId = jdbc.queryForObject("SELECT id FROM nara_range_collection_targets", Long::class.java)!!
                prepare.prepare(NaraRangeAttemptPrepareCommand(targetId)).attemptId.toString()
            } else {
                "NULL"
            }
        jdbc.execute(
            """
            INSERT INTO nara_range_collection_policy_events(event_id,source_operation,query_type,policy_sequence,
                window_start,window_end_exclusive,event_type,confirmed_at,attempt_id)
            SELECT 'event-'||n,'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT',n,'2026-09-08 15:00Z'::timestamptz,
                '2026-09-08 15:30Z'::timestamptz,'$type','2026-09-09 23:00Z'::timestamptz,$attempt FROM generate_series(1,$rows) n
            """.trimIndent(),
        )
    }
}
