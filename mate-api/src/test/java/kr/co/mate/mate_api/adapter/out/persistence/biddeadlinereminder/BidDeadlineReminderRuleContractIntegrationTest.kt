package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleUseCase
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.CreateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.DeleteBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.UpdateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.Instant
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderRuleContractIntegrationTest {
    @Autowired private lateinit var rules: BidDeadlineReminderRuleUseCase

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var clock: ReminderMutableClock
    private val actor = BidDeadlineReminderActor("independent-test", null)
    private val start = Instant.parse("2026-09-05T12:00:00Z")

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE bid_deadline_reminder_rules RESTART IDENTITY CASCADE")
        clock.current.set(start)
    }

    @Test
    fun update_displayNoopAndNewOffset_preserveOrAdvanceExactContract() {
        val first = rules.create(CreateBidDeadlineReminderRuleCommand(1, BidDeadlineReminderUnit.DAY, actor))
        val originalRow = jdbc.queryForMap("SELECT * FROM bid_deadline_reminder_rules WHERE id=?", first.id)
        clock.current.set(start.plusSeconds(60))
        assertThat(rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 1, BidDeadlineReminderUnit.DAY, 1, actor))).isEqualTo(first)
        assertThat(jdbc.queryForMap("SELECT * FROM bid_deadline_reminder_rules WHERE id=?", first.id)).isEqualTo(originalRow)
        val display = rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 24, BidDeadlineReminderUnit.HOUR, 1, actor))
        assertThat(display.effectiveFrom).isEqualTo(first.effectiveFrom)
        assertThat(display.createdAt).isEqualTo(first.createdAt)
        assertThat(display.updatedAt.toInstant()).isEqualTo(start.plusSeconds(60))
        assertThat(display.revision).isEqualTo(2)
        assertCode("BDR004") { rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 24, BidDeadlineReminderUnit.HOUR, 1, actor)) }
        clock.current.set(start.plusSeconds(120))
        val changed = rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 5, BidDeadlineReminderUnit.HOUR, 2, actor))
        assertThat(changed.id).isEqualTo(first.id)
        assertThat(changed.offsetMinutes).isEqualTo(300)
        assertThat(changed.revision).isEqualTo(3)
        assertThat(changed.effectiveFrom.toInstant()).isEqualTo(start.plusSeconds(120))
    }

    @Test
    fun delete_repeatedAndMissing_distinguishHistoryAndConflict() {
        val first = rules.create(CreateBidDeadlineReminderRuleCommand(10, BidDeadlineReminderUnit.MINUTE, actor))
        assertCode("BDR004") { rules.delete(DeleteBidDeadlineReminderRuleCommand(first.id, 2, actor)) }
        rules.delete(DeleteBidDeadlineReminderRuleCommand(first.id, 1, actor))
        val deleted = jdbc.queryForMap("SELECT * FROM bid_deadline_reminder_rules WHERE id=?", first.id)
        clock.current.set(start.plusSeconds(60))
        rules.delete(DeleteBidDeadlineReminderRuleCommand(first.id, 99, actor))
        assertThat(jdbc.queryForMap("SELECT * FROM bid_deadline_reminder_rules WHERE id=?", first.id)).isEqualTo(deleted)
        assertThat(deleted["deleted_at"]).isNotNull()
        assertThat(rules.list()).isEmpty()
        assertCode("BDR002") { rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 10, BidDeadlineReminderUnit.MINUTE, 2, actor)) }
        assertCode("BDR002") { rules.delete(DeleteBidDeadlineReminderRuleCommand(9999, 1, actor)) }
        val recreated = rules.create(CreateBidDeadlineReminderRuleCommand(10, BidDeadlineReminderUnit.MINUTE, actor))
        assertThat(recreated.id).isNotEqualTo(first.id)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_rules", Int::class.java)).isEqualTo(2)
    }

    @Test
    fun create_equivalentIntervalsConcurrently_oneCommitOneDuplicate() {
        val outcomes =
            race(
                { rules.create(CreateBidDeadlineReminderRuleCommand(1, BidDeadlineReminderUnit.DAY, actor)) },
                { rules.create(CreateBidDeadlineReminderRuleCommand(24, BidDeadlineReminderUnit.HOUR, actor)) },
            )
        assertThat(outcomes).containsExactlyInAnyOrder("COMMIT", "BDR003")
        assertThat(rules.list().map { it.offsetMinutes }).containsExactly(1440)
    }

    @Test
    fun update_sameRevisionConcurrently_oneCommitOneConflict() {
        val first = rules.create(CreateBidDeadlineReminderRuleCommand(10, BidDeadlineReminderUnit.MINUTE, actor))
        val outcomes =
            race(
                { rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 20, BidDeadlineReminderUnit.MINUTE, 1, actor)) },
                { rules.update(UpdateBidDeadlineReminderRuleCommand(first.id, 30, BidDeadlineReminderUnit.MINUTE, 1, actor)) },
            )
        assertThat(outcomes).containsExactlyInAnyOrder("COMMIT", "BDR004")
        assertThat(rules.list().single().revision).isEqualTo(2)
        assertThat(rules.list().single().offsetMinutes).isIn(20, 30)
    }

    private fun race(
        first: () -> Any,
        second: () -> Any,
    ): List<String> {
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            return listOf(first, second)
                .map { action ->
                    executor.submit<String> {
                        barrier.await(5, TimeUnit.SECONDS)
                        try {
                            action()
                            "COMMIT"
                        } catch (failure: MateException) {
                            failure.errorCode.code
                        }
                    }
                }.map { it.get(15, TimeUnit.SECONDS) }
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun assertCode(
        code: String,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo(code) }
    }
}
