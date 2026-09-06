package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.biddeadlinereminder.BidDeadlineReminderScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.biddeadlinereminder.BidDeadlineReminderSchedulerTest.LockConfigurationForTest
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRunResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderCandidateQueryService
import kr.co.mate.mate_api.global.config.SchedulerConfig
import net.javacrumbs.shedlock.core.LockProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.test.context.ActiveProfiles
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import javax.sql.DataSource

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderWorkerIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var clock: ReminderMutableClock

    @Autowired private lateinit var queries: BidDeadlineReminderCandidateQueryService

    @Autowired private lateinit var worker: ProcessBidDeadlineRemindersUseCase
    private lateinit var data: ReminderTestData

    @BeforeEach
    fun reset() {
        data = ReminderTestData(jdbc)
        data.reset()
        jdbc.update("DELETE FROM shedlock WHERE name='bidDeadlineReminderWorkerLock'")
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun process_candidateCap50_nextTickResetsCursor() {
        data.rule(30)
        data.accounts(1)
        (1..51).forEach { data.follow(1, data.notice(it)) }
        val first = worker.processDue()
        assertThat(first.checkedCandidates).isEqualTo(50)
        assertThat(first.createdNotifications).isEqualTo(50)
        assertThat(first.failedBatches).isZero()
        val second = worker.processDue()
        assertThat(second.checkedCandidates).isOne()
        assertThat(second.createdNotifications).isOne()
        assertThat(data.count("bid_deadline_reminder_deliveries")).isEqualTo(51)
    }

    @Test
    fun process_equalRegistrationKeyset401_otherCandidateGetsFirstPageBeforeRemainder() {
        data.rule(30)
        data.accounts(401)
        val large = data.notice()
        val small = data.notice(2)
        (1L..401L).forEach { data.follow(it, large) }
        data.follow(1, small)
        val candidate = queries.next(null, 10000)!!
        assertThat(candidate.noticeId).isEqualTo(large)
        val first = queries.recipients(candidate, null, 10000)
        val second = queries.recipients(candidate, first.last(), 10000)
        val third = queries.recipients(candidate, second.last(), 10000)
        assertThat(first.map { it.accountId }).containsExactlyElementsOf(1L..200L)
        assertThat(second.map { it.accountId }).containsExactlyElementsOf(201L..400L)
        assertThat(third.map { it.accountId }).containsExactly(401L)
        assertThat((first + second + third).map { it.registeredAt.toInstant() }.distinct()).hasSize(1)
        val result = worker.processDue()
        assertThat(result.checkedCandidates).isEqualTo(2)
        assertThat(result.createdNotifications).isEqualTo(402)
        assertThat(result.failedBatches).isZero()
        val resourceOrder = jdbc.queryForList("SELECT resource_id FROM account_notifications ORDER BY id", Long::class.java)
        assertThat(resourceOrder.take(200)).containsOnly(large)
        assertThat(resourceOrder[200]).isEqualTo(small)
        assertThat(resourceOrder.drop(201)).hasSize(201).containsOnly(large)
        assertThat(data.count("bid_deadline_reminder_deliveries")).isEqualTo(402)
        assertThat(worker.processDue().createdNotifications).isZero()
    }

    @Test
    fun scheduler_twoRealPostgresProviders_onlyLeaseOwnerRunsWorker() {
        data.rule(30)
        data.accounts(1)
        data.follow(1, data.notice())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstCalls = AtomicInteger()
        val secondCalls = AtomicInteger()
        val executor = Executors.newSingleThreadExecutor()
        try {
            runner(
                counted(firstCalls) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    worker.processDue()
                },
            ).run { first ->
                runner(counted(secondCalls) { worker.processDue() }).run { second ->
                    assertThat(first.getBean(LockProvider::class.java)).isNotSameAs(second.getBean(LockProvider::class.java))
                    val running = executor.submit { first.getBean(BidDeadlineReminderScheduler::class.java).process() }
                    try {
                        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                        // ShedLock usingDbTime은 timezone 없는 컬럼에 UTC를 저장한다.
                        val lease =
                            jdbc.queryForMap(
                                "SELECT lock_until,locked_at,pg_typeof(lock_until)::text AS until_type,pg_typeof(locked_at)::text AS at_type,pg_typeof(CURRENT_TIMESTAMP)::text AS current_type,current_setting('TimeZone') AS session_zone,CURRENT_TIMESTAMP AS session_now,timezone('utc',CURRENT_TIMESTAMP) AS db_now,lock_until-locked_at AS lease_duration,lock_until > timezone('utc',CURRENT_TIMESTAMP) AS active,lock_until-locked_at=interval '5 minutes' AS duration_matches FROM shedlock WHERE name='bidDeadlineReminderWorkerLock'",
                            )
                        println("MAT176 real provider lease: $lease")
                        assertThat(lease["active"]).isEqualTo(true)
                        assertThat(lease["duration_matches"]).isEqualTo(true)
                        assertThat(lease["until_type"]).isEqualTo("timestamp without time zone")
                        assertThat(lease["at_type"]).isEqualTo("timestamp without time zone")
                        second.getBean(BidDeadlineReminderScheduler::class.java).process()
                        assertThat(firstCalls.get()).isOne()
                        assertThat(secondCalls.get()).isZero()
                    } finally {
                        release.countDown()
                    }
                    running.get(5, TimeUnit.SECONDS)
                    assertThat(data.count("account_notifications")).isOne()
                    awaitCondition {
                        jdbc.queryForObject(
                            "SELECT lock_until <= timezone('utc',CURRENT_TIMESTAMP) FROM shedlock WHERE name='bidDeadlineReminderWorkerLock'",
                            Boolean::class.java,
                        ) ==
                            true
                    }
                    second.getBean(BidDeadlineReminderScheduler::class.java).process()
                    assertThat(secondCalls.get()).isOne()
                    assertThat(data.count("bid_deadline_reminder_deliveries")).isOne()
                }
            }
        } finally {
            release.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun scheduler_enabledActualScheduledCallback_commitsThroughRealWorker() {
        data.rule(30)
        data.accounts(1)
        data.follow(1, data.notice())
        val calls = AtomicInteger()
        runner(counted(calls) { worker.processDue() })
            .withUserConfiguration(AutomaticScheduling::class.java)
            .withPropertyValues("mate.bid-deadline-reminder.fixed-delay=100ms")
            .run {
                // scheduler.process()를 직접 부르지 않고 실제 @Scheduled callback의 저장 결과를 기다린다.
                awaitCondition { data.count("bid_deadline_reminder_deliveries") == 1 }
                assertThat(calls.get()).isPositive()
                assertThat(data.count("account_notifications")).isOne()
            }
    }

    private fun runner(useCase: ProcessBidDeadlineRemindersUseCase) =
        ApplicationContextRunner()
            .withPropertyValues("mate.bid-deadline-reminder.scheduler-enabled=true")
            .withBean(ProcessBidDeadlineRemindersUseCase::class.java, { useCase })
            .withBean(LockProvider::class.java, { SchedulerConfig().lockProvider(dataSource) })
            .withUserConfiguration(LockConfigurationForTest::class.java, BidDeadlineReminderScheduler::class.java)

    private fun counted(
        count: AtomicInteger,
        action: () -> BidDeadlineReminderRunResult,
    ) = object : ProcessBidDeadlineRemindersUseCase {
        override fun processDue(): BidDeadlineReminderRunResult {
            count.incrementAndGet()
            return action()
        }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10))
        assertThat(condition()).isTrue()
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    class AutomaticScheduling
}
