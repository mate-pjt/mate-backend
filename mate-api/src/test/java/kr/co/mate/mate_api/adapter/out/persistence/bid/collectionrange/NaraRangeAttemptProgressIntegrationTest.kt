package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressValidity
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(properties = ["mate.nara.range-collection.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NaraRangeAttemptProgressIntegrationTest.TimeConfiguration::class)
class NaraRangeAttemptProgressIntegrationTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    // DB 접수·예약 계약은 허용된 실행 조건으로 검증하고 비활성 경계는 별도 회귀에서 검사한다.
    @MockitoBean private lateinit var collectionAvailability: ManualCollectionAvailabilityPort

    @Autowired private lateinit var create: NaraRangeCollectionCreateUseCase

    @Autowired private lateinit var preview: NaraRangeCollectionPreviewUseCase

    @Autowired private lateinit var query: NaraRangeCollectionQueryUseCase

    @Autowired private lateinit var prepare: NaraRangeAttemptPreparationUseCase

    @Autowired private lateinit var claim: NaraRangeAttemptClaimUseCase

    @Autowired private lateinit var renew: NaraRangeLeaseRenewalUseCase

    @Autowired private lateinit var progress: NaraRangeAttemptProgressUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var json: JsonMapper

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var clock: TestClock

    @MockitoSpyBean private lateinit var attempts: NaraRangeAttemptPort

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun progressTestClock(): TestClock = TestClock()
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
                "nara_collection_coverage_managed_scopes, nara_collection_runs, nara_source_payload_processing_jobs RESTART IDENTITY CASCADE",
        )
        jdbc.execute("UPDATE nara_range_collection_group_guards SET policy_sequence=0")
        clock.current.set(now)
    }

    @Test fun `prepared has no fake run and reads do not change stored target attempt or reservation`() {
        val prepared = prepared()
        val before = state()
        val result = progress.getProgress(input(prepared))
        assertThat(result.runId).isNull()
        assertThat(result.claim).isNull()
        assertThat(result.lease).isNull()
        assertThat(result.acceptedPageSnapshot).isNull()
        assertThat(result.currentValidity).isEqualTo(NaraRangeProgressValidity.NOT_CLAIMED)
        assertThat(state()).isEqualTo(before)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_runs", Long::class.java)).isZero()
    }

    @Test fun `bound actual accepted no data and failed normalization remain readable without replaying source`() {
        val bound = bound()
        accept(bound)
        jdbc.update("UPDATE nara_source_payload_processing_jobs SET status='FAILED'")
        val before = state()
        val result = progress.getProgress(input(bound))
        val snapshot = result.acceptedPageSnapshot!!
        assertThat(snapshot.runId).isEqualTo(bound.runId)
        assertThat(snapshot.coveragePlan).isEqualTo(bound.coveragePlan)
        val page =
            snapshot.groups
                .single()
                .pages
                .single()
        assertThat(page.pageNo).isEqualTo(1)
        assertThat(page.totalCount).isZero()
        assertThat(page.itemCount).isZero()
        assertThat(page.normalizationStatus).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
        assertThat(result.lease!!.lastRenewalSequence).isZero()
        assertThat(result.lease!!.nextRenewalSequence).isEqualTo(1)
        assertThat(state()).isEqualTo(before)
    }

    @Test fun `expired released and historical pointer still return immutable binding`() {
        val bound = bound()
        clock.current.set(now.plusSeconds(120))
        assertThat(progress.getProgress(input(bound)).currentValidity).isEqualTo(NaraRangeProgressValidity.LEASE_EXPIRED)
        jdbc.update("UPDATE nara_range_collection_target_groups SET reservation_status='RELEASED' WHERE target_id=?", bound.targetId)
        assertThat(progress.getProgress(input(bound)).currentValidity).isEqualTo(NaraRangeProgressValidity.INACTIVE)
        jdbc.update("UPDATE nara_range_collection_targets SET status='QUEUED',current_attempt_id=NULL WHERE id=?", bound.targetId)
        val result = progress.getProgress(input(bound))
        assertThat(result.isCurrentAttempt).isFalse()
        assertThat(result.currentValidity).isEqualTo(NaraRangeProgressValidity.INACTIVE)
        assertThat(result.runId).isEqualTo(bound.runId)
        assertThat(result.claim).isEqualTo(bound.claim)
    }

    @Test fun `absent and mismatched context are separate from stored plan corruption`() {
        val bound = bound()
        val other = prepared(group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT))
        assertThat(
            error { progress.getProgress(input(bound).copy(attemptId = Long.MAX_VALUE)) },
        ).isEqualTo(NaraRangeCollectionErrorCode.NOT_FOUND)
        assertThat(
            error {
                progress.getProgress(input(bound).copy(targetId = other.targetId))
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        assertThat(
            error {
                progress.getProgress(input(bound).copy(requestId = other.requestId))
            },
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        jdbc.update("UPDATE nara_collection_coverage_plans SET page_size=200 WHERE collection_run_id=?", bound.runId)
        assertThat(error { progress.getProgress(input(bound)) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    @Test fun `missing raw linkage is an integrity error not an unaccepted page`() {
        val bound = bound()
        accept(bound)
        jdbc.update("UPDATE bid_notice_source_payloads SET deleted_at=CURRENT_TIMESTAMP")
        assertThat(error { progress.getProgress(input(bound)) }).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    @Test fun `outer read committed cannot lower independent read only repeatable read`() {
        val bound = bound()
        val observed = AtomicReference<List<String>>()
        doAnswer {
            observed.set(
                listOf(
                    jdbc.queryForObject("SHOW transaction_isolation", String::class.java)!!,
                    jdbc.queryForObject("SHOW transaction_read_only", String::class.java)!!,
                    jdbc.queryForObject("SELECT pg_backend_pid()::text", String::class.java)!!,
                ),
            )
            it.callRealMethod()
        }.`when`(AopTestUtils.getUltimateTargetObject<NaraRangeAttemptPort>(attempts)).findTarget(bound.targetId)
        transaction().executeWithoutResult {
            val outerPid = jdbc.queryForObject("SELECT pg_backend_pid()::text", String::class.java)
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String::class.java)).isEqualTo("read committed")
            progress.getProgress(input(bound))
            assertThat(observed.get().take(2)).containsExactly("repeatable read", "on")
            assertThat(observed.get()[2]).isNotEqualTo(outerPid)
            assertThat(jdbc.queryForObject("SHOW transaction_isolation", String::class.java)).isEqualTo("read committed")
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String::class.java)).isEqualTo("off")
        }
    }

    @Test fun `renewal and ingress commit after first read never produce a half snapshot or acquire row locks`() {
        val bound = bound()
        val read = CountDownLatch(1)
        val committed = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val writerError = AtomicReference<Throwable?>()
        val pool = Executors.newSingleThreadExecutor()
        doAnswer {
            val result = it.callRealMethod()
            if (first.compareAndSet(true, false)) {
                read.countDown()
                check(committed.await(15, TimeUnit.SECONDS))
                writerError.get()?.let { failure -> throw failure }
            }
            result
        }.`when`(AopTestUtils.getUltimateTargetObject<NaraRangeAttemptPort>(attempts)).findTarget(bound.targetId)
        val writer =
            pool.submit(
                Callable {
                    check(read.await(10, TimeUnit.SECONDS))
                    runCatching {
                        clock.current.set(now.plusSeconds(60))
                        transaction().executeWithoutResult {
                            jdbc.execute("SET LOCAL lock_timeout='2s'")
                            renew.renew(
                                NaraRangeLeaseRenewalCommand(
                                    bound.requestId,
                                    bound.targetId,
                                    bound.attemptId,
                                    bound.dagRunId,
                                    bound.claim!!.claimKey,
                                    bound.claim!!.generation,
                                    1,
                                    UUID.randomUUID(),
                                ),
                            )
                            accept(bound)
                        }
                    }.onFailure { writerError.set(it) }
                    committed.countDown()
                },
            )
        try {
            val before = progress.getProgress(input(bound))
            writer.get(1, TimeUnit.SECONDS)
            assertThat(writerError.get()).isNull()
            assertThat(before.lease!!.lastRenewalSequence).isZero()
            assertThat(before.lease!!.currentLeaseExpiresAt).isEqualTo(now.plusSeconds(120))
            assertThat(
                before.acceptedPageSnapshot!!
                    .groups
                    .single()
                    .pages,
            ).isEmpty()
            val after = progress.getProgress(input(bound))
            assertThat(after.lease!!.lastRenewalSequence).isEqualTo(1)
            assertThat(after.lease!!.currentLeaseExpiresAt).isEqualTo(now.plusSeconds(180))
            assertThat(
                after.acceptedPageSnapshot!!
                    .groups
                    .single()
                    .pages,
            ).hasSize(1)
        } finally {
            read.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    private fun prepared(selected: NaraCollectionCoverageGroup = group): NaraRangeAttemptResult {
        val selection = NaraRangeSelection(now.minusSeconds(3600), now.minusSeconds(1800), setOf(selected))
        val plan = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.MISSING_ONLY, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.MISSING_ONLY,
                    100,
                    "연결 현황 조회 검증",
                    false,
                    NaraRangePreviewConfirmation(plan.previewedAt, plan.plan.stateFingerprint),
                    "progress-test",
                ),
            )
        val target =
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        return prepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
    }

    private fun bound(): NaraRangeAttemptResult {
        val prepared = prepared()
        return claim.claim(
            NaraRangeAttemptClaimCommand(
                prepared.requestId,
                prepared.targetId,
                prepared.attemptId,
                prepared.dagRunId,
                UUID.randomUUID(),
            ),
        )
    }

    private fun input(bound: NaraRangeAttemptResult) = NaraRangeAttemptProgressQuery(bound.requestId, bound.targetId, bound.attemptId)

    private fun accept(bound: NaraRangeAttemptResult) {
        val date = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneId.of("Asia/Seoul"))
        val start = date.format(bound.coveragePlan.windowStart)
        val end = date.format(bound.coveragePlan.windowEndExclusive.minusSeconds(60))
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                group.sourceOperation,
                SourceCollectionMode.BACKFILL,
                UUID.randomUUID().toString(),
                json.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":100,"inqryBgnDt":"$start","inqryEndDt":"$end"}"""),
                json.readTree("""{"response":{"header":{"resultCode":"03"}}}"""),
                now.atOffset(ZoneOffset.UTC),
                bound.runId,
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                rangeOwnership =
                    kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership(
                        bound.attemptId,
                        bound.runId!!,
                        bound.claim!!.claimKey,
                        bound.claim!!.generation,
                    ),
            ),
        )
    }

    private fun state() =
        listOf(
            "nara_range_collection_targets",
            "nara_range_collection_attempts",
            "nara_range_collection_target_groups",
            "nara_collection_runs",
            "nara_source_payload_processing_jobs",
        ).associateWith { jdbc.queryForList("SELECT * FROM $it ORDER BY 1") }

    private fun transaction() = TransactionTemplate(transactions).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun error(action: () -> Unit) = assertThrows<MateException> { action() }.errorCode
}
