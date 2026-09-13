package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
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
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeLeaseRenewalService
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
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
import org.springframework.jdbc.datasource.DriverManagerDataSource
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
@Import(TestcontainersConfiguration::class, NaraRangeLeaseRenewalIntegrationTest.TimeConfiguration::class)
class NaraRangeLeaseRenewalIntegrationTest {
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

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var clock: TestClock
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun renewalTestClock(): TestClock = TestClock()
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

    @Test fun `last replay preserves grant after configuration change and expiration`() {
        val bound = bound()
        val input = command(bound)
        clock.current.set(now.plusSeconds(60))
        val first = renew.renew(input)
        assertThat(first.currentLeaseExpiresAt).isEqualTo(now.plusSeconds(180))
        clock.current.set(now.plusSeconds(180))
        val disabled =
            NaraRangeLeaseRenewalService(
                attempts,
                reservations,
                NaraRangeCollectionProperties(enabled = false, processingTimeoutSeconds = 60, leaseSeconds = 30),
                clock,
            )
        val replay = transaction().execute { disabled.renew(input) }!!
        assertThat(replay.grantedAt).isEqualTo(first.grantedAt)
        assertThat(replay.grantedLeaseExpiresAt).isEqualTo(first.grantedLeaseExpiresAt)
        assertThat(replay.replay).isTrue()
        assertThat(replay.currentValidity).isEqualTo(NaraRangeLeaseCurrentValidity.LEASE_EXPIRED)
        assertThat(sequence(bound)).isEqualTo(1)
        assertThat(error { renew.renew(input.copy(renewalSequence = 2, renewalKey = UUID.randomUUID())) })
            .isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
    }

    @Test fun `unchanged expiry still accepts sequence and only last response remains replayable`() {
        val bound = bound()
        val first = command(bound)
        val shorter =
            NaraRangeLeaseRenewalService(
                attempts,
                reservations,
                NaraRangeCollectionProperties(enabled = true, leaseSeconds = 30),
                clock,
            )
        clock.current.set(now.plusSeconds(10))
        val a = transaction().execute { shorter.renew(first) }!!
        clock.current.set(now.plusSeconds(20))
        val b = transaction().execute { shorter.renew(first.copy(renewalSequence = 2, renewalKey = UUID.randomUUID())) }!!
        assertThat(a.grantedLeaseExpiresAt).isEqualTo(bound.claim!!.leaseExpiresAt)
        assertThat(b.grantedLeaseExpiresAt).isEqualTo(a.grantedLeaseExpiresAt)
        assertThat(b.renewalSequence).isEqualTo(2)
        assertThat(error { renew.renew(first) }).isEqualTo(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
        assertThat(error { renew.renew(first.copy(renewalSequence = 2)) }).isEqualTo(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
    }

    @ParameterizedTest
    @ValueSource(strings = ["RELEASED", "POINTER"])
    fun `inactive current target does not erase last accepted response`(kind: String) {
        val bound = bound()
        val input = command(bound)
        clock.current.set(now.plusSeconds(60))
        val first = renew.renew(input)
        if (kind == "RELEASED") {
            jdbc.update("UPDATE nara_range_collection_target_groups SET reservation_status='RELEASED' WHERE target_id=?", bound.targetId)
        } else {
            jdbc.update("UPDATE nara_range_collection_targets SET status='QUEUED',current_attempt_id=NULL WHERE id=?", bound.targetId)
        }
        val replay = renew.renew(input)
        assertThat(replay.replay).isTrue()
        assertThat(replay.grantedAt).isEqualTo(first.grantedAt)
        assertThat(replay.currentValidity).isEqualTo(NaraRangeLeaseCurrentValidity.INACTIVE)
        assertThat(error { renew.renew(input.copy(renewalSequence = 2, renewalKey = UUID.randomUUID())) })
            .isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        if (kind == "RELEASED") {
            assertThat(error { prepare.prepare(NaraRangeAttemptPrepareCommand(bound.targetId)) })
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
    }

    @Test fun `overlap reset blocks new renewal but unrelated group and adjacent range do not`() {
        val bound = bound()
        val input = command(bound)
        val plan = bound.coveragePlan
        reset(group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT), plan.windowStart, plan.windowEndExclusive)
        reset(group, plan.windowEndExclusive, plan.windowEndExclusive.plusSeconds(60))
        clock.current.set(now.plusSeconds(60))
        val first = renew.renew(input)
        reset(group, plan.windowStart.plusSeconds(60), plan.windowEndExclusive)
        val replay = renew.renew(input)
        assertThat(replay.grantedAt).isEqualTo(first.grantedAt)
        assertThat(replay.currentValidity).isEqualTo(NaraRangeLeaseCurrentValidity.RESET)
        assertThat(error { renew.renew(input.copy(renewalSequence = 2, renewalKey = UUID.randomUUID())) })
            .isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        assertThat(sequence(bound)).isEqualTo(1)
    }

    @Test fun `renewal caps at original hard deadline and cannot write at its boundary`() {
        val bound = bound()
        val input = command(bound)
        var result: NaraRangeLeaseRenewalResult? = null
        for (sequence in 1L..29L) {
            clock.current.set(now.plusSeconds(sequence * 60))
            result = renew.renew(input.copy(renewalSequence = sequence, renewalKey = UUID.randomUUID()))
        }
        assertThat(result!!.currentLeaseExpiresAt).isEqualTo(bound.claim!!.processingDeadlineAt)
        clock.current.set(bound.claim!!.processingDeadlineAt)
        assertThat(error { renew.renew(input.copy(renewalSequence = 30, renewalKey = UUID.randomUUID())) })
            .isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        assertThat(
            jdbc
                .queryForObject(
                    "SELECT lease_expires_at FROM nara_range_collection_attempts WHERE id=?",
                    java.sql.Timestamp::class.java,
                    bound.attemptId,
                )!!
                .toInstant(),
        ).isEqualTo(now.plusSeconds(120))
    }

    @Test fun `transaction failure rolls back last sequence key time and current lease`() {
        val bound = bound()
        val input = command(bound)
        clock.current.set(now.plusSeconds(60))
        assertThrows<IllegalStateException> {
            transaction().executeWithoutResult {
                renew.renew(input)
                error("rollback after renewal")
            }
        }
        assertThat(sequence(bound)).isZero()
        val restored = transaction().execute { attempts.lockAttempt(bound.attemptId) }!!
        assertThat(restored.leaseRenewal!!.lastKey).isNull()
        assertThat(restored.leaseRenewal!!.currentLeaseExpiresAt).isEqualTo(bound.claim!!.leaseExpiresAt)
        assertThat(renew.renew(input).replay).isFalse()
    }

    @ParameterizedTest
    @ValueSource(strings = ["SAME", "DIFFERENT"])
    fun `concurrent renewals wait on PostgreSQL and only one sequence is accepted`(kind: String) {
        val bound = bound()
        val input = command(bound)
        clock.current.set(now.plusSeconds(60))
        val second = if (kind == "SAME") input else input.copy(renewalKey = UUID.randomUUID())
        val result = race({ renew.renew(input) }, { renew.renew(second) })
        if (kind == "SAME") {
            assertThat(result.getOrThrow().replay).isTrue()
        } else {
            assertThat((result.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
        }
        assertThat(sequence(bound)).isEqualTo(1)
    }

    @Test fun `clock is read after group wait so expired lease cannot be extended`() {
        val bound = bound()
        val result =
            race(
                { reservations.lockGroups(setOf(group)) },
                { renew.renew(command(bound)) },
                { clock.current.set(now.plusSeconds(120)) },
            )
        assertThat((result.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        assertThat(sequence(bound)).isZero()
    }

    @Test fun `reset committed while renewal waits is visible under read committed`() {
        val bound = bound()
        val result =
            race(
                { reset(group, bound.coveragePlan.windowStart, bound.coveragePlan.windowEndExclusive) },
                { renew.renew(command(bound)) },
            )
        assertThat((result.exceptionOrNull() as MateException).errorCode).isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        assertThat(sequence(bound)).isZero()
    }

    @Test fun `database prevents replay mutation sequence jumps shrinking and hard deadline expansion`() {
        val bound = bound()
        clock.current.set(now.plusSeconds(60))
        renew.renew(command(bound))
        for (assignment in listOf(
            "renewal_sequence=3",
            "current_lease_expires_at=lease_expires_at",
            "last_renewal_key='${UUID.randomUUID()}'::uuid",
            "last_renewed_at=last_renewed_at+interval '1 second'",
            "renewal_sequence=2,current_lease_expires_at=processing_deadline_at+interval '1 second'",
        )) {
            assertThrows<DataIntegrityViolationException> {
                jdbc.update("UPDATE nara_range_collection_attempts SET $assignment WHERE id=?", bound.attemptId)
            }
        }
        assertThat(sequence(bound)).isEqualTo(1)
    }

    @Test fun `actual V114 claimed and prepared rows migrate without recomputing initial lease`() {
        val bound = bound()
        val prepared = prepared(group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT))
        val databaseName = "mate_lease_migration_" + UUID.randomUUID().toString().replace("-", "")
        val container = SharedPostgresTestServers.application.container
        val url = "jdbc:postgresql://${container.host}:${container.getMappedPort(5432)}/$databaseName"
        val source = DriverManagerDataSource(url, container.username, container.password)
        jdbc.execute("CREATE DATABASE $databaseName TEMPLATE template0")
        try {
            Flyway
                .configure()
                .dataSource(source)
                .locations("classpath:db/migration")
                .target("114")
                .load()
                .migrate()
            val old = JdbcTemplate(source)
            for (table in listOf(
                "nara_range_collection_actor_guards",
                "nara_range_collection_requests",
                "nara_range_collection_targets",
                "nara_range_collection_target_groups",
                "nara_collection_runs",
                "nara_range_collection_attempts",
                "nara_range_collection_attempt_groups",
            )) {
                copyRows(old, table)
            }
            for (target in jdbc.queryForList("SELECT id,status,current_attempt_id FROM nara_range_collection_targets")) {
                old.update(
                    "UPDATE nara_range_collection_targets SET status=?,current_attempt_id=? WHERE id=?",
                    target["status"],
                    target["current_attempt_id"],
                    target["id"],
                )
            }
            assertThat(
                old.queryForObject(
                    "SELECT status FROM nara_range_collection_targets WHERE current_attempt_id=?",
                    String::class.java,
                    bound.attemptId,
                ),
            ).isEqualTo("RUNNING")
            assertThat(
                old.queryForObject(
                    "SELECT status FROM nara_range_collection_targets WHERE current_attempt_id=?",
                    String::class.java,
                    prepared.attemptId,
                ),
            ).isEqualTo("QUEUED")
            assertThat(
                old.queryForObject(
                    "SELECT count(*) FROM information_schema.columns " +
                        "WHERE table_name='nara_range_collection_attempts' " +
                        "AND column_name='current_lease_expires_at'",
                    Long::class.java,
                ),
            ).isZero()
            Flyway
                .configure()
                .dataSource(source)
                .locations("classpath:db/migration")
                .target("115")
                .load()
                .migrate()
            val migrated = old.queryForMap("SELECT * FROM nara_range_collection_attempts WHERE id=?", bound.attemptId)
            assertThat(migrated["current_lease_expires_at"]).isEqualTo(migrated["lease_expires_at"])
            assertThat((migrated["lease_expires_at"] as java.sql.Timestamp).toInstant()).isEqualTo(bound.claim!!.leaseExpiresAt)
            assertThat(migrated["renewal_sequence"]).isEqualTo(0L)
            assertThat(migrated["last_renewal_key"]).isNull()
            assertThat(migrated["last_renewed_at"]).isNull()
            val pending = old.queryForMap("SELECT * FROM nara_range_collection_attempts WHERE id=?", prepared.attemptId)
            assertThat(pending["current_lease_expires_at"]).isNull()
            assertThat(pending["renewal_sequence"]).isEqualTo(0L)
            assertThat(
                old.queryForObject(
                    "SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1",
                    String::class.java,
                ),
            ).isEqualTo("115")
        } finally {
            jdbc.execute("DROP DATABASE $databaseName")
        }
    }

    private fun copyRows(
        destination: JdbcTemplate,
        table: String,
    ) {
        for (original in jdbc.queryForList("SELECT * FROM $table")) {
            val row = original.toMutableMap()
            // V114 fixture에는 V121에서 추가된 수집 프로필 열이 없으므로 역사 스키마만 복사한다.
            if (table in setOf("nara_range_collection_requests", "nara_range_collection_attempts")) {
                row.remove("collection_profile")
            }
            if (table == "nara_range_collection_attempts") {
                listOf(
                    "dag_run_id",
                    "collection_run_key",
                    "current_lease_expires_at",
                    "renewal_sequence",
                    "last_renewal_key",
                    "last_renewed_at",
                ).forEach { row.remove(it) }
            }
            if (table == "nara_range_collection_targets") {
                row["current_attempt_id"] = null
                row["status"] = "QUEUED"
            }
            destination.update(
                "INSERT INTO $table (${row.keys.joinToString(",")}) VALUES (${row.keys.joinToString(",") { "?" }})",
                *row.values.toTypedArray(),
            )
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
                    "임대 갱신 검증",
                    false,
                    NaraRangePreviewConfirmation(plan.previewedAt, plan.plan.stateFingerprint),
                    "renewal-test",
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

    private fun command(bound: NaraRangeAttemptResult) =
        NaraRangeLeaseRenewalCommand(
            bound.requestId,
            bound.targetId,
            bound.attemptId,
            bound.dagRunId,
            bound.claim!!.claimKey,
            bound.claim!!.generation,
            1,
            UUID.randomUUID(),
        )

    private fun sequence(bound: NaraRangeAttemptResult) =
        jdbc.queryForObject("SELECT renewal_sequence FROM nara_range_collection_attempts WHERE id=?", Long::class.java, bound.attemptId)!!

    private fun error(action: () -> Unit) = assertThrows<MateException> { action() }.errorCode

    private fun transaction() = TransactionTemplate(transactions).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun reset(
        selected: NaraCollectionCoverageGroup,
        start: Instant,
        end: Instant,
    ) {
        transaction().executeWithoutResult {
            reservations.lockGroups(setOf(selected))
            val sequence =
                jdbc.queryForObject(
                    "UPDATE nara_range_collection_group_guards SET policy_sequence=policy_sequence+1 " +
                        "WHERE source_operation=? AND query_type=? RETURNING policy_sequence",
                    Long::class.java,
                    selected.sourceOperation.name,
                    selected.queryType.name,
                )!!
            jdbc.update(
                "INSERT INTO nara_range_collection_policy_events(event_id,source_operation,query_type,policy_sequence," +
                    "window_start,window_end_exclusive,event_type,confirmed_at) VALUES (?,?,?,?,?,?,'ADMIN_RESUMED',?)",
                UUID.randomUUID().toString(),
                selected.sourceOperation.name,
                selected.queryType.name,
                sequence,
                start.atOffset(ZoneOffset.UTC),
                end.atOffset(ZoneOffset.UTC),
                clock.instant().atOffset(ZoneOffset.UTC),
            )
        }
    }

    private fun race(
        first: () -> Unit,
        second: () -> NaraRangeLeaseRenewalResult,
        whileBlocked: () -> Unit = {},
    ): Result<NaraRangeLeaseRenewalResult> {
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
                            transaction().executeWithoutResult {
                                first()
                                stored.countDown()
                                check(release.await(20, TimeUnit.SECONDS))
                            }
                        }.onFailure {
                            firstError.set(it)
                            stored.countDown()
                        }
                    },
                )
            check(stored.await(20, TimeUnit.SECONDS))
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
            assertThat(blocked).describedAs("second worker entered and PostgreSQL reports a real lock wait").isTrue()
            whileBlocked()
            release.countDown()
            a.get(20, TimeUnit.SECONDS).getOrThrow()
            return b.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(25, TimeUnit.SECONDS))
        }
    }
}
