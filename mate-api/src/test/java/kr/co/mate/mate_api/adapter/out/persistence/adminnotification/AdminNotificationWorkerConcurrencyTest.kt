package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationClaimService
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationDeliveryService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationWorkerConcurrencyTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var source: DataSource

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var claims: AdminNotificationClaimService

    @Autowired private lateinit var delivery: AdminNotificationDeliveryService

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @Autowired private lateinit var worker: kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private lateinit var states: AdminNotificationDispatchStateWriter
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun claim_twoWorkersNeverOwnSameAccountAndLockedDispatchIsSkipped() {
        data.accounts(201)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        source.connection.use { holder ->
            holder.autoCommit = false
            holder.createStatement().use {
                it.execute("SET LOCAL lock_timeout='1s'")
                it.execute("SET LOCAL statement_timeout='2s'")
            }
            try {
                holder.prepareStatement("SELECT id FROM admin_notification_dispatches WHERE id=? FOR UPDATE").use {
                    it.setLong(1, id)
                    it.executeQuery().close()
                }
                assertThat(claims.claim(id, 20000).accountIds).isEmpty()
            } finally {
                holder.rollback()
            }
        }
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    executor.submit<kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim> {
                        check(start.await(5, TimeUnit.SECONDS))
                        claims.claim(id, 20000)
                    }
                }
            start.countDown()
            val acquired = futures.map { it.get(5, TimeUnit.SECONDS) }
            assertThat(acquired.flatMap { it.accountIds }).doesNotHaveDuplicates()
            assertThat(acquired.map { it.accountIds.size }).allMatch { it <= 200 }
            assertThat(acquired.sumOf { it.accountIds.size }).isGreaterThanOrEqualTo(200)
            acquired.forEach { delivery.deliver(it) }
            val remainder = claims.claim(id, 20000)
            delivery.deliver(remainder)
            assertThat(data.count("account_notifications")).isEqualTo(201)
        } finally {
            start.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun lease_exactExpiryPreventsOldDeliveryAndOldFailureAfterReclaim() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val old = claims.claim(id, 20000)
        clock.current.set(data.now.plusSeconds(60).toInstant())
        assertThat(delivery.deliver(old)).isZero()
        assertThat(delivery.fail(old)).isZero()
        assertThat(claims.expire(id, 20000)).isEqualTo(1)
        assertThat(claims.expire(id, 20000)).isZero()
        clock.current.set(data.now.plusSeconds(90).toInstant())
        val fresh = claims.claim(id, 20000)
        assertThat(fresh.token).isNotEqualTo(old.token)
        assertThat(fresh.accountIds).containsExactly(1)
        assertThat(delivery.deliver(old)).isZero()
        assertThat(delivery.fail(old)).isZero()
        assertThat(delivery.deliver(fresh)).isEqualTo(1)
        assertThat(delivery.fail(fresh)).isZero()
        assertThat(data.count("account_notifications")).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT total_attempt_count FROM admin_notification_recipients", Long::class.java)).isEqualTo(2)
    }

    @Test
    fun lease_justBeforeExpiry_allowsDeliveryAndLaterExpiryDoesNothing() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        clock.current.set(
            data.now
                .plusSeconds(60)
                .minusNanos(1000)
                .toInstant(),
        )
        assertThat(delivery.deliver(claim)).isEqualTo(1)
        clock.current.set(data.now.plusSeconds(61).toInstant())
        assertThat(claims.expire(id, 20000)).isZero()
        assertThat(data.count("account_notifications")).isEqualTo(1)
    }

    @Test
    fun failure_fiveAttemptsUsesInclusiveDueAndThenStops() = exhaust(false)

    @Test
    fun expiry_fiveAttemptsUsesSameBackoffAndThenStops() = exhaust(true)

    @Test
    fun candidates_fiftyLimitAndFutureDue_preservesSmallDispatchProgress() {
        data.account(1)
        val ids =
            (1..51).map {
                dispatches
                    .confirm(data.command())
                    .dispatch.summary.dispatchId
            }
        assertThat(claims.candidates(20000)).containsExactlyElementsOf(ids.take(50))
        val first = claims.claim(ids.first(), 20000)
        delivery.deliver(first)
        assertThat(claims.candidates(20000)).containsExactlyElementsOf(ids.drop(1))
        jdbc.update("UPDATE admin_notification_dispatches SET next_process_at=? WHERE id=?", data.now.plusSeconds(1), ids[1])
        assertThat(claims.candidates(20000)).doesNotContain(ids[1])
        clock.current.set(data.now.plusSeconds(1).toInstant())
        assertThat(claims.candidates(20000)).contains(ids[1])
    }

    @Test
    fun worker_realTwoHundredOnePlusOne_rotatesBeforeSecondLargeBatch() {
        data.accounts(201)
        val large =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val small =
            dispatches
                .confirm(
                    data.command(
                        kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget(
                            kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType.ACCOUNT,
                            accountId = 1,
                        ),
                    ),
                ).dispatch.summary.dispatchId
        val committedOrder = mutableListOf<Pair<Long, Long>>()
        org.mockito.Mockito
            .doAnswer { invocation ->
                val result = invocation.callRealMethod()
                val delivered = invocation.getArgument<Long>(1)
                if (delivered > 0) {
                    val id = invocation.getArgument<Long>(0)
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        object : org.springframework.transaction.support.TransactionSynchronization {
                            override fun afterCommit() {
                                committedOrder.add(id to delivered)
                            }
                        },
                    )
                }
                result
            }.`when`(states)
            .refresh(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(OffsetDateTime::class.java) ?: data.now,
                org.mockito.ArgumentMatchers.any(
                    kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget::class.java,
                )
                    ?: kr.co.mate.mate_api.application.port.out.adminnotification
                        .AdminNotificationDbBudget(10000, 2000),
            )
        val result = worker.processDue()
        assertThat(result.deliveredRecipients).isEqualTo(202)
        assertThat(result.failedBatches).isZero()
        assertThat(committedOrder).containsExactly(large to 200L, small to 1L, large to 1L)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_dispatches", String::class.java)).containsOnly("COMPLETED")
        assertThat(data.count("account_notifications")).isEqualTo(202)
    }

    @Test
    fun failure_BAndCRollback_leaseStillRecoversWithoutHurtingOtherDispatch() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val other =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        org.mockito.Mockito.doAnswer { throw IllegalStateException("synthetic-B-C-state-failure") }.`when`(states).refresh(
            org.mockito.ArgumentMatchers.eq(id),
            org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.anyLong(),
            org.mockito.ArgumentMatchers.any(OffsetDateTime::class.java) ?: data.now,
            org.mockito.ArgumentMatchers.any(
                kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget::class.java,
            )
                ?: kr.co.mate.mate_api.application.port.out.adminnotification
                    .AdminNotificationDbBudget(10000, 2000),
        )
        org.assertj.core.api.Assertions
            .assertThatThrownBy { delivery.deliver(claim) }
            .isInstanceOf(IllegalStateException::class.java)
        org.assertj.core.api.Assertions
            .assertThatThrownBy { delivery.fail(claim) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(
            jdbc.queryForObject("SELECT status FROM admin_notification_recipients WHERE dispatch_id=?", String::class.java, id),
        ).isEqualTo("PROCESSING")
        assertThat(data.count("account_notifications")).isZero()
        assertThat(delivery.deliver(claims.claim(other, 20000))).isEqualTo(1)
        org.mockito.Mockito.reset(states)
        clock.current.set(data.now.plusSeconds(60).toInstant())
        assertThat(claims.expire(id, 20000)).isEqualTo(1)
        clock.current.set(
            data.now
                .plusSeconds(90)
                .plusNanos(1000)
                .toInstant(),
        )
        assertThat(delivery.deliver(claims.claim(id, 20000))).isEqualTo(1)
        assertThat(data.count("account_notifications")).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT status FROM admin_notification_dispatches", String::class.java)).containsOnly("COMPLETED")
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun deliveryAndExpiry_serializedRealTransactions_preserveWinningTransition(deliverFirst: Boolean) {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val claim = claims.claim(id, 20000)
        if (!deliverFirst) clock.current.set(data.now.plusSeconds(60).toInstant())
        val changed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val ownerPid =
            java.util.concurrent.atomic
                .AtomicInteger()
        val waiterPid =
            java.util.concurrent.atomic
                .AtomicInteger()
        org.mockito.Mockito
            .doAnswer { invocation ->
                val result = invocation.callRealMethod()
                ownerPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                changed.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                result
            }.`when`(states)
            .refresh(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(OffsetDateTime::class.java) ?: data.now,
                org.mockito.ArgumentMatchers.any(
                    kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget::class.java,
                )
                    ?: kr.co.mate.mate_api.application.port.out.adminnotification
                        .AdminNotificationDbBudget(10000, 2000),
            )
        org.mockito.Mockito
            .doAnswer { invocation ->
                waiterPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                invocation.callRealMethod()
            }.`when`(states)
            .lock(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyBoolean(),
                org.mockito.ArgumentMatchers.any(
                    kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget::class.java,
                )
                    ?: kr.co.mate.mate_api.application.port.out.adminnotification
                        .AdminNotificationDbBudget(10000, 2000),
            )
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit<Long> { if (deliverFirst) delivery.deliver(claim) else claims.expire(id, 20000) }
            assertThat(changed.await(5, TimeUnit.SECONDS)).isTrue()
            clock.current.set(data.now.plusSeconds(60).toInstant())
            if (deliverFirst) {
                // expire의 SKIP LOCKED는 완료 거래와 경합해도 기다리지 않고0을 반환해야 한다.
                assertThat(claims.expire(id, 20000)).isZero()
                release.countDown()
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(1)
                assertThat(claims.expire(id, 20000)).isZero()
                assertThat(data.count("account_notifications")).isEqualTo(1)
            } else {
                val second = pool.submit<Long> { delivery.deliver(claim) }
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
                var observed = false
                while (System.nanoTime() < deadline) {
                    observed =
                        jdbc.queryForObject("SELECT ?=ANY(pg_blocking_pids(?))", Boolean::class.java, ownerPid.get(), waiterPid.get()) ==
                        true
                    if (observed) break
                    java.util.concurrent.locks.LockSupport
                        .parkNanos(TimeUnit.MILLISECONDS.toNanos(5))
                }
                assertThat(observed).isTrue()
                release.countDown()
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(1)
                assertThat(second.get(5, TimeUnit.SECONDS)).isZero()
                assertThat(data.count("account_notifications")).isZero()
                assertThat(
                    jdbc.queryForObject("SELECT status FROM admin_notification_recipients", String::class.java),
                ).isEqualTo("RETRY_WAIT")
            }
        } finally {
            release.countDown()
            pool.shutdown()
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun exhaust(expire: Boolean) {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val seconds = listOf(30L, 60L, 120L, 240L)
        var current = data.now
        for (attempt in 1..5) {
            val claim = claims.claim(id, 20000)
            assertThat(claim.accountIds).containsExactly(1)
            if (expire) {
                current = current.plusSeconds(60)
                clock.current.set(current.toInstant())
                assertThat(claims.expire(id, 20000)).isEqualTo(1)
            } else {
                assertThat(delivery.fail(claim)).isEqualTo(1)
            }
            assertThat(jdbc.queryForObject("SELECT attempt_count FROM admin_notification_recipients", Int::class.java)).isEqualTo(attempt)
            if (attempt < 5) {
                val due = current.plusSeconds(seconds[attempt - 1])
                assertThat(
                    jdbc.queryForObject("SELECT next_attempt_at FROM admin_notification_recipients", OffsetDateTime::class.java),
                ).isEqualTo(due)
                clock.current.set(due.minusNanos(1000).toInstant())
                assertThat(claims.claim(id, 20000).accountIds).isEmpty()
                current = due
                clock.current.set(due.toInstant())
            }
        }
        assertThat(jdbc.queryForObject("SELECT status FROM admin_notification_recipients", String::class.java)).isEqualTo("FAILED")
        assertThat(jdbc.queryForObject("SELECT status FROM admin_notification_dispatches", String::class.java)).isEqualTo("FAILED")
        assertThat(jdbc.queryForObject("SELECT failed_count FROM admin_notification_dispatches", Long::class.java)).isEqualTo(1)
        clock.current.set(current.plusDays(1).toInstant())
        assertThat(claims.claim(id, 20000).accountIds).isEmpty()
        assertThat(data.count("account_notifications")).isZero()
    }
}
