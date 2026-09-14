package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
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
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeAttemptService
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(properties = ["mate.nara.range-collection.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NaraRangeAttemptBindingIntegrationTest.TimeConfiguration::class)
class NaraRangeAttemptBindingIntegrationTest {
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

    @Autowired private lateinit var attempts: NaraRangeAttemptPort

    @Autowired private lateinit var reservations: NaraRangeReservationPort

    @Autowired private lateinit var runCreate: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var runLocks: NaraCollectionRunPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var clock: TestClock
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun attemptTestClock(): TestClock = TestClock()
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
                "nara_collection_coverage_managed_scopes, nara_collection_runs RESTART IDENTITY CASCADE",
        )
        jdbc.execute("UPDATE nara_range_collection_group_guards SET policy_sequence=0")
        clock.current.set(now)
    }

    @Test fun `prepare persists real attempt without run then early claim atomically binds strict run and pending operation`() {
        val target = accepted()
        val before =
            query
                .find(NaraRangeDetailQuery(target.first))
                .targets.items
                .single()
        assertThat(before.attemptId).isNull()
        assertThat(before.runId).isNull()
        val prepared = prepare.prepare(NaraRangeAttemptPrepareCommand(target.second))
        assertThat(prepared.attemptStatus).isEqualTo(NaraRangeAttemptStatus.PREPARED)
        assertThat(prepared.runId).isNull()
        assertThat(prepared.currentLeaseExpiresAt).isNull()
        val queued =
            query
                .find(NaraRangeDetailQuery(target.first))
                .targets.items
                .single()
        assertThat(queued.status).isEqualTo(NaraRangeTargetStatus.QUEUED)
        assertThat(queued.attemptId).isEqualTo(prepared.attemptId)
        assertThat(queued.runId).isNull()
        assertThat(count("nara_collection_runs")).isZero()
        val bound = claim.claim(command(prepared))
        assertThat(bound.attemptStatus).isEqualTo(NaraRangeAttemptStatus.CLAIMED)
        assertThat(bound.claimValidity).isEqualTo(NaraRangeClaimValidity.VALID)
        assertThat(bound.coveragePlan).isEqualTo(prepared.coveragePlan)
        assertThat(bound.claim!!.generation).isEqualTo(1)
        assertThat(bound.claim!!.leaseExpiresAt).isEqualTo(now.plusSeconds(120))
        assertThat(bound.currentLeaseExpiresAt).isEqualTo(bound.claim!!.leaseExpiresAt)
        val leaseState = transaction().execute { attempts.lockAttempt(bound.attemptId) }!!.leaseRenewal!!
        assertThat(leaseState.sequence).isZero()
        assertThat(leaseState.lastKey).isNull()
        assertThat(leaseState.lastRenewedAt).isNull()
        assertThat(bound.claim!!.processingDeadlineAt).isEqualTo(now.plusSeconds(1800))
        val running =
            query
                .find(NaraRangeDetailQuery(target.first))
                .targets.items
                .single()
        assertThat(running.status).isEqualTo(NaraRangeTargetStatus.RUNNING)
        assertThat(running.attemptId).isEqualTo(prepared.attemptId)
        assertThat(running.runId).isEqualTo(bound.runId)
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM nara_collection_run_operations WHERE collection_run_id=?",
                String::class.java,
                bound.runId,
            ),
        ).isEqualTo("PENDING")
        assertThat(count("nara_collection_coverage_plans")).isOne()
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='DIRECT_BACKFILL_RUN'")).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM nara_range_collection_attempt_groups WHERE claim_reset_watermark=0",
                Long::class.java,
            ),
        ).isEqualTo(2)
    }

    @Test fun `same claim after response loss restores original times even with disabled changed settings and expiry`() {
        val prepared = prepared()
        val input = command(prepared)
        val first = claim.claim(input)
        clock.current.set(now.plusSeconds(90000))
        val changedSettings =
            NaraRangeAttemptService(
                attempts,
                reservations,
                runCreate,
                runLocks,
                NaraRangeCollectionProperties(enabled = false, processingTimeoutSeconds = 60, leaseSeconds = 30),
                clock,
            )
        val restored = transaction().execute { changedSettings.claim(input) }!!
        assertThat(restored.claim).isEqualTo(first.claim)
        assertThat(restored.runId).isEqualTo(first.runId)
        assertThat(restored.claimValidity).isEqualTo(NaraRangeClaimValidity.PROCESSING_DEADLINE_EXCEEDED)
        assertThat(count("nara_collection_runs")).isOne()
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='DIRECT_BACKFILL_RUN'")).isEqualTo(2)
        assertThat(assertThrows<MateException> { claim.claim(input.copy(claimKey = UUID.randomUUID())) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
    }

    @Test fun `claim replay preserves original lease while renewed current lease is still valid`() {
        val prepared = prepared()
        val input = command(prepared)
        val first = claim.claim(input)
        clock.current.set(now.plusSeconds(60))
        renew.renew(
            NaraRangeLeaseRenewalCommand(
                first.requestId,
                first.targetId,
                first.attemptId,
                first.dagRunId,
                input.claimKey,
                first.claim!!.generation,
                1,
                UUID.randomUUID(),
            ),
        )
        clock.current.set(now.plusSeconds(150))
        val restored = claim.claim(input)
        assertThat(restored.claim).isEqualTo(first.claim)
        assertThat(restored.claim!!.leaseExpiresAt).isEqualTo(now.plusSeconds(120))
        assertThat(restored.currentLeaseExpiresAt).isEqualTo(now.plusSeconds(180))
        assertThat(restored.claimValidity).isEqualTo(NaraRangeClaimValidity.VALID)
        assertThat(restored.runId).isEqualTo(first.runId)
    }

    @Test fun `first claim rollback removes run strict plan scope and binding together`() {
        val prepared = prepared()
        assertThrows<IllegalStateException> {
            transaction().executeWithoutResult {
                claim.claim(command(prepared))
                assertThat(count("nara_collection_runs")).isOne()
                error("failure after all binding writes")
            }
        }
        assertThat(count("nara_collection_runs")).isZero()
        assertThat(count("nara_collection_coverage_plans")).isZero()
        assertThat(count("nara_collection_coverage_managed_scopes", "origin_kind='DIRECT_BACKFILL_RUN'")).isZero()
        assertThat(prepare.prepare(NaraRangeAttemptPrepareCommand(prepared.targetId))).isEqualTo(prepared)
        assertThat(claim.claim(command(prepared)).runId).isNotNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["ACTIVE", "COMPLETED", "DELETED"])
    fun `first binding rejects deterministic orphan including terminal or deleted run`(state: String) {
        val prepared = prepared()
        val plan = prepared.coveragePlan
        val key =
            jdbc.queryForObject(
                "SELECT collection_run_key FROM nara_range_collection_attempts WHERE id=?",
                String::class.java,
                prepared.attemptId,
            )!!
        val orphan =
            runCreate.create(
                NaraCollectionRunCreateCommand(
                    key,
                    NaraCollectionMode.BACKFILL,
                    plan.windowStart.atOffset(ZoneOffset.UTC),
                    plan.windowEndExclusive.minusSeconds(1).atOffset(ZoneOffset.UTC),
                    listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                    NaraCollectionCoveragePlanCommand(
                        1,
                        plan.windowStart.atOffset(ZoneOffset.UTC),
                        plan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                        plan.pageSize,
                        plan.expectedGroups.map { NaraCollectionCoverageGroupCommand(it.sourceOperation, it.queryType) },
                    ),
                ),
            )
        if (state == "COMPLETED") jdbc.update("UPDATE nara_collection_runs SET status='COMPLETED' WHERE id=?", orphan.collectionRunId)
        if (state == "DELETED") jdbc.update("UPDATE nara_collection_runs SET deleted_at=now() WHERE id=?", orphan.collectionRunId)
        assertThat(
            assertThrows<MateException> { claim.claim(command(prepared)) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(count("nara_collection_runs")).isOne()
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_range_collection_attempts WHERE id=?", String::class.java, prepared.attemptId),
        ).isEqualTo("PREPARED")
    }

    @Test fun `simultaneous identical prepare restores one attempt after proven DB wait`() {
        val target = accepted().second
        val results =
            race({ prepare.prepare(NaraRangeAttemptPrepareCommand(target)) }, { prepare.prepare(NaraRangeAttemptPrepareCommand(target)) })
        assertThat(results.first.getOrThrow()).isEqualTo(results.second.getOrThrow())
        assertThat(count("nara_range_collection_attempts")).isOne()
        assertThat(count("nara_collection_runs")).isZero()
    }

    @Test fun `simultaneous same claim restores first committed binding after proven DB wait`() {
        val input = command(prepared())
        val results = race({ claim.claim(input) }, { claim.claim(input) })
        assertThat(results.first.getOrThrow()).isEqualTo(results.second.getOrThrow())
        assertThat(count("nara_collection_runs")).isOne()
    }

    @Test fun `simultaneous different claim conflicts after first committed binding`() {
        val input = command(prepared())
        val results = race({ claim.claim(input) }, { claim.claim(input.copy(claimKey = UUID.randomUUID())) })
        assertThat(results.first.getOrThrow().runId).isNotNull()
        assertThat((results.second.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        assertThat(count("nara_collection_runs")).isOne()
    }

    @Test fun `clock is read after run key advisory wait and expired queue does not create a run`() {
        val prepared = prepared()
        val key =
            jdbc.queryForObject(
                "SELECT collection_run_key FROM nara_range_collection_attempts WHERE id=?",
                String::class.java,
                prepared.attemptId,
            )!!
        val results =
            race({
                runLocks.lockCollectionRunKey(key)
                prepared
            }, { claim.claim(command(prepared)) }, {
                clock.current.set(prepared.queueDeadlineAt)
            })
        results.first.getOrThrow()
        assertThat(
            (results.second.exceptionOrNull() as MateException).errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.QUEUE_DEADLINE_EXCEEDED)
        assertThat(count("nara_collection_runs")).isZero()
    }

    @Test fun `prepared missing group cannot be restored or claimed and all writes stay absent`() {
        val prepared = prepared()
        jdbc.update("DELETE FROM nara_range_collection_attempt_groups WHERE attempt_id=? AND query_type='CHANGED_AT'", prepared.attemptId)
        assertThat(assertThrows<MateException> { prepare.prepare(NaraRangeAttemptPrepareCommand(prepared.targetId)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(
            assertThrows<MateException> { claim.claim(command(prepared)) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(count("nara_collection_runs")).isZero()
    }

    @ParameterizedTest
    @ValueSource(strings = ["WINDOW", "GROUP", "DAY"])
    fun `target outside parent selection or selected groups is not executable`(kind: String) {
        val target = accepted().second
        if (kind == "DAY") {
            transaction().executeWithoutResult {
                jdbc.execute("UPDATE nara_range_collection_requests SET window_start=window_start-INTERVAL '1 day'")
                jdbc.execute("DELETE FROM nara_range_collection_target_groups")
                jdbc.execute("UPDATE nara_range_collection_targets SET window_start=window_start-INTERVAL '1 day'")
                jdbc.execute(
                    "INSERT INTO nara_range_collection_target_groups(target_id,source_operation,query_type,window_start,w" +
                        "indow_end_exclusive,reservation_status) SELECT " +
                        "id,'GET_BID_PBLANC_LIST_INFO_CNSTWK',q,window_start,window_end_exclusive,'HELD' FROM " +
                        "nara_range_collection_targets CROSS JOIN (VALUES ('REGISTERED_AT'),('CHANGED_AT')) x(q)",
                )
            }
        } else if (kind == "WINDOW") {
            jdbc.execute("UPDATE nara_range_collection_requests SET window_start=window_start + INTERVAL '1 minute'")
        } else {
            jdbc.execute("DELETE FROM nara_range_collection_request_intervals WHERE kind='SELECTED' AND query_type='CHANGED_AT'")
        }
        assertThat(assertThrows<MateException> { prepare.prepare(NaraRangeAttemptPrepareCommand(target)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(count("nara_range_collection_attempts")).isZero()
    }

    @Test fun `migration prohibits rewriting fixed claim identity times or run`() {
        val prepared = prepared()
        claim.claim(command(prepared))
        for (change in listOf(
            "claim_key='00000000-0000-0000-0000-000000000001'",
            "claim_generation=2",
            "lease_expires_at=lease_expires_at+INTERVAL '1 second'",
            "prepared_at=prepared_at-INTERVAL '1 second'",
            "page_size=200",
            "window_start=window_start+INTERVAL '1 minute'",
            "queue_deadline_at=queue_deadline_at+INTERVAL '1 day'",
        )) {
            assertThrows<DataIntegrityViolationException> { jdbc.execute("UPDATE nara_range_collection_attempts SET $change") }
        }
        for (change in listOf("claim_reset_watermark=1", "claim_reset_watermark=NULL", "query_type='CHANGED_AT'")) {
            assertThrows<DataIntegrityViolationException> {
                jdbc.execute("UPDATE nara_range_collection_attempt_groups SET $change WHERE query_type='REGISTERED_AT'")
            }
        }
        assertThat(count("nara_collection_runs")).isOne()
    }

    @ParameterizedTest
    @ValueSource(strings = ["PREPARED_PAGE", "CLAIMED_PAGE", "PREPARED_WINDOW", "CLAIMED_WINDOW", "PREPARED_QUEUE", "CLAIMED_QUEUE"])
    fun `immutable attempt snapshot rejects later parent or target changes in preparation and same claim`(scenario: String) {
        val prepared = prepared()
        val input = command(prepared)
        val claimed = scenario.startsWith("CLAIMED")
        val original = if (claimed) claim.claim(input) else prepared
        val before =
            jdbc.queryForMap(
                "SELECT request_id,window_start,window_end_exclusive,page_size,queue_deadline_at,claim_key,claimed_at" +
                    ",lease_expires_at,processing_deadline_at,collection_run_id FROM nara_range_collection_attempts WHERE id=?",
                prepared.attemptId,
            )
        when {
            scenario.endsWith(
                "PAGE",
            ) -> jdbc.update("UPDATE nara_range_collection_requests SET page_size=200 WHERE id=?", prepared.requestId)
            scenario.endsWith(
                "QUEUE",
            ) ->
                jdbc.update(
                    "UPDATE nara_range_collection_targets SET queue_deadline_at=queue_deadline_at+INTERVAL '1 day' WHERE id=?",
                    prepared.targetId,
                )
            else ->
                transaction().executeWithoutResult {
                    // FK를 끄지 않고 현재 target 쪽 자식만 재구성해 최초 attempt window와 다른 저장 상태를 만든다.
                    jdbc.update("DELETE FROM nara_range_collection_attempt_groups WHERE attempt_id=?", prepared.attemptId)
                    jdbc.update("DELETE FROM nara_range_collection_target_groups WHERE target_id=?", prepared.targetId)
                    jdbc.update(
                        "UPDATE nara_range_collection_targets SET window_start=window_start+INTERVAL '1 minute' WHERE id=?",
                        prepared.targetId,
                    )
                    jdbc.update(
                        "INSERT INTO nara_range_collection_target_groups(target_id,source_operation,query_type,window_start,w" +
                            "indow_end_exclusive,reservation_status) SELECT " +
                            "t.id,i.source_operation,i.query_type,t.window_start,t.window_end_exclusive,'HELD' FROM " +
                            "nara_range_collection_targets t JOIN nara_range_collection_request_intervals i ON " +
                            "i.request_id=t.request_id AND i.kind='SELECTED' WHERE t.id=?",
                        prepared.targetId,
                    )
                    jdbc.update(
                        "INSERT INTO nara_range_collection_attempt_groups(attempt_id,target_id,source_operation,query_type,cl" +
                            "aim_reset_watermark) SELECT ?,target_id,source_operation,query_type,? FROM " +
                            "nara_range_collection_target_groups WHERE target_id=?",
                        prepared.attemptId,
                        if (claimed) 0L else null,
                        prepared.targetId,
                    )
                }
        }
        assertThat(assertThrows<MateException> { prepare.prepare(NaraRangeAttemptPrepareCommand(prepared.targetId)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(assertThrows<MateException> { claim.claim(input) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        assertThat(
            jdbc.queryForMap(
                "SELECT request_id,window_start,window_end_exclusive,page_size,queue_deadline_at,claim_key,claimed_at" +
                    ",lease_expires_at,processing_deadline_at,collection_run_id FROM nara_range_collection_attempts WHERE id=?",
                prepared.attemptId,
            ),
        ).isEqualTo(before)
        assertThat(count("nara_collection_runs")).isEqualTo(if (claimed) 1 else 0)
        if (claimed) {
            assertThat(
                jdbc.queryForObject(
                    "SELECT page_size FROM nara_collection_coverage_plans WHERE collection_run_id=?",
                    Int::class.java,
                    original.runId,
                ),
            ).isEqualTo(100)
        }
    }

    @Test
    fun `detail purpose persists through preparation claim and replay without changing legacy defaults`() {
        val target = accepted(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
        val prepared = prepare.prepare(NaraRangeAttemptPrepareCommand(target.second))
        assertThat(prepared.collectionProfile).isEqualTo(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
        val owner = command(prepared)
        val first = claim.claim(owner)
        val replay = claim.claim(owner)
        assertThat(first.runId).isEqualTo(replay.runId)
        assertThat(replay.collectionProfile).isEqualTo(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
        assertThat(
            query
                .find(NaraRangeDetailQuery(target.first))
                .request.selection.collectionProfile,
        ).isEqualTo(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
        assertThat(
            jdbc.queryForList(
                "SELECT operation FROM nara_collection_run_operations WHERE collection_run_id=?",
                String::class.java,
                first.runId,
            ),
        ).containsExactlyInAnyOrder("BID_NOTICE_LIST", "LICENSE_LIMIT", "PARTICIPATION_REGION", "BASE_AMOUNT", "BID_RESULT")
        assertThrows<DataIntegrityViolationException> {
            jdbc.update("UPDATE nara_range_collection_attempts SET collection_profile='LIST_ONLY' WHERE id=?", prepared.attemptId)
        }
        assertThat(transaction().execute { attempts.findAttempt(prepared.attemptId)!!.targetIdentity.collectionProfile })
            .isEqualTo(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
    }

    private fun accepted(profile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY): Pair<Long, Long> {
        val mode = if (profile == NaraRangeCollectionProfile.LIST_ONLY) NaraRangeRequestMode.MISSING_ONLY else NaraRangeRequestMode.FORCE
        val selection = NaraRangeSelection(now.minusSeconds(3600), now.minusSeconds(1800), setOf(group, changed), profile)
        val previewed = preview.preview(NaraRangePreviewCommand(selection, mode, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    mode,
                    100,
                    "실제 시도 연결 검증",
                    mode == NaraRangeRequestMode.FORCE,
                    NaraRangePreviewConfirmation(previewed.previewedAt, previewed.plan.stateFingerprint),
                    "service-test",
                ),
            )
        return request.requestId to
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
                .targetId
    }

    private fun prepared() = prepare.prepare(NaraRangeAttemptPrepareCommand(accepted().second))

    private fun command(result: NaraRangeAttemptResult) =
        NaraRangeAttemptClaimCommand(result.requestId, result.targetId, result.attemptId, result.dagRunId, UUID.randomUUID())

    private fun transaction() = TransactionTemplate(transactions).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun count(
        table: String,
        condition: String = "TRUE",
    ): Long = jdbc.queryForObject("SELECT count(*) FROM $table WHERE $condition", Long::class.java)!!

    private fun race(
        first: () -> NaraRangeAttemptResult,
        second: () -> NaraRangeAttemptResult,
        whileBlocked: () -> Unit = {},
    ): Pair<Result<NaraRangeAttemptResult>, Result<NaraRangeAttemptResult>> {
        val pool = Executors.newFixedThreadPool(2)
        val stored = CountDownLatch(1)
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        val firstError = AtomicReference<Throwable?>()
        try {
            val a =
                pool.submit(
                    Callable {
                        runCatching {
                            transaction().execute {
                                val result = first()
                                stored.countDown()
                                check(release.await(15, TimeUnit.SECONDS))
                                result
                            }!!
                        }.onFailure {
                            firstError.set(it)
                            stored.countDown()
                        }
                    },
                )
            check(stored.await(15, TimeUnit.SECONDS))
            firstError.get()?.let { throw it }
            val b =
                pool.submit(
                    Callable {
                        runCatching {
                            transaction().execute {
                                pid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                                entered.countDown()
                                second()
                            }!!
                        }
                    },
                )
            check(entered.await(5, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked = jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, pid.get())!!
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).describedAs("worker entered and PostgreSQL confirms actual lock wait").isTrue()
            whileBlocked()
            release.countDown()
            return a.get(15, TimeUnit.SECONDS) to b.get(15, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }
}
