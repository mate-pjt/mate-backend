package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePersistenceAdapter
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.ProcessBidDeadlineRemindersUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderCandidateQueryService
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderDeliveryService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.time.ZoneOffset

@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, ReminderClockConfiguration::class)
class BidDeadlineReminderEligibilityIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var clock: ReminderMutableClock

    @Autowired private lateinit var queries: BidDeadlineReminderCandidateQueryService

    @Autowired private lateinit var delivery: BidDeadlineReminderDeliveryService

    @Autowired private lateinit var worker: ProcessBidDeadlineRemindersUseCase

    @Autowired private lateinit var alerts: AccountBidNoticeAlertUseCase

    @Autowired private lateinit var notices: BidNoticePersistenceAdapter
    private lateinit var data: ReminderTestData

    @BeforeEach
    fun reset() {
        data = ReminderTestData(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "DELETE FROM bid_notice_user_publications",
            "UPDATE bid_notices SET status='CANCELLED'",
            "UPDATE bid_notices SET deleted_at='2026-09-05T12:00:00Z'",
            "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) " +
                "SELECT bid_ntce_no,'01',notice_name,bid_type,'CANCELLED' FROM bid_notices",
            "UPDATE bid_notices SET bid_ntce_ord='99'; " +
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) " +
                "SELECT bid_ntce_no,'100',notice_name,bid_type,'CANCELLED' FROM bid_notices",
            "UPDATE bid_notices SET bid_end_date=NULL",
            "UPDATE bid_notices SET deadline_reminder_eligible_from=NULL",
            "UPDATE accounts SET status='SUSPENDED'",
            "UPDATE accounts SET deleted_at='2026-09-05T12:00:00Z'",
            "UPDATE account_bid_notice_alerts SET disabled_at=updated_at",
            "UPDATE account_bid_notice_alerts SET registered_at=updated_at",
            "UPDATE bid_deadline_reminder_rules SET effective_from='2026-09-05T12:00:00Z',updated_at='2026-09-05T12:00:00Z',revision=2",
            "UPDATE bid_deadline_reminder_rules SET deleted_at=updated_at",
            "UPDATE bid_notices SET bid_end_date='2026-09-05T14:00:00Z',deadline_reminder_eligible_from='2026-09-05T12:00:00Z'",
        ],
    )
    fun eligibility_changedAfterSelection_allThreeBoundariesExclude(change: String) {
        data.rule(30)
        val notice = data.notice()
        data.accounts(1)
        data.follow(1, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        assertThat(page).hasSize(1)
        jdbc.execute(change)
        assertThat(queries.next(null, 10000)).isNull()
        assertThat(queries.recipients(candidate, null, 10000)).isEmpty()
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isZero()
        assertThat(data.count("account_notifications")).isZero()
        assertThat(data.count("bid_deadline_reminder_deliveries")).isZero()
    }

    @Test
    fun due_exactScheduledAndDeadline_databasePrecisionBoundaries() {
        val scheduled = data.now.minusMinutes(20)
        data.rule(30, scheduled)
        val notice = data.notice(basis = scheduled)
        data.accounts(1)
        data.follow(1, notice, scheduled)
        clock.current.set(scheduled.minusNanos(1000).toInstant())
        assertThat(queries.next(null, 10000)).isNull()
        clock.current.set(scheduled.toInstant())
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isOne()
        assertThat(
            jdbc.queryForObject("SELECT delivered_at FROM bid_deadline_reminder_deliveries", OffsetDateTime::class.java),
        ).isEqualTo(scheduled)
        clock.current.set(candidate.deadline.toInstant())
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isZero()
        assertThat(queries.next(null, 10000)).isNull()
    }

    @Test
    fun outage_allIntervalsRecover_butReRegistrationAndNewRuleDoNotBackfill() {
        listOf(60, 30, 10).forEach { data.rule(it) }
        val notice = data.notice(deadline = data.now.plusMinutes(5))
        data.accounts(2)
        data.follow(1, notice)
        data.follow(2, notice)
        alerts.deactivate(ChangeAccountBidNoticeAlertCommand(2, notice))
        val registration = alerts.activate(ChangeAccountBidNoticeAlertCommand(2, notice))
        assertThat(registration.registeredAt?.toInstant()).isEqualTo(data.now.toInstant())
        data.rule(15, data.now)
        assertThat(worker.processDue().createdNotifications).isEqualTo(3)
        assertThat(
            jdbc.queryForList("SELECT offset_minutes FROM bid_deadline_reminder_deliveries ORDER BY offset_minutes", Int::class.java),
        ).containsExactly(10, 30, 60)
        assertThat(
            jdbc.queryForList("SELECT DISTINCT account_id FROM bid_deadline_reminder_deliveries", Long::class.java),
        ).containsExactly(1L)
        assertThat(worker.processDue().createdNotifications).isZero()
    }

    @Test
    fun delivery_sameInstantOffsetAndStoredMicroseconds_deduplicateSameEvent() {
        data.rule(30)
        val notice = data.notice(deadline = data.now.plusMinutes(10).plusNanos(123456000))
        data.accounts(1)
        data.follow(1, notice)
        val candidate = queries.next(null, 10000)!!
        val page = queries.recipients(candidate, null, 10000)
        assertThat(delivery.deliver(candidate, page, 10000).inserted).isOne()
        val differentOffset = if (candidate.deadline.offset == ZoneOffset.UTC) ZoneOffset.ofHours(9) else ZoneOffset.UTC
        val offset = candidate.copy(deadline = candidate.deadline.withOffsetSameInstant(differentOffset))
        assertThat(offset.deadline.offset).isNotEqualTo(candidate.deadline.offset)
        assertThat(offset.deadline.toInstant()).isEqualTo(candidate.deadline.toInstant())
        val duplicate = delivery.deliver(offset, page, 10000)
        assertThat(duplicate.inserted).isZero()
        assertThat(duplicate.continueCandidate).isTrue()
        assertThat(duplicate.excluded).isZero()
        assertThat(data.count("account_notifications")).isOne()
        assertThat(data.count("bid_deadline_reminder_deliveries")).isOne()
        assertThat(jdbc.queryForObject("SELECT deduplication_key FROM account_notifications", String::class.java)).contains(".123456Z:30")
    }

    @Test
    fun deadline_realUpsertAtoBtoA_keepsOldDeliveryAndFutureIntervalIndependent() {
        data.rule(30)
        data.rule(1)
        val notice = data.notice()
        data.accounts(1)
        data.follow(1, notice)
        assertThat(worker.processDue().createdNotifications).isOne()
        val first = jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries")

        fun change(
            deadline: OffsetDateTime,
            version: Int,
        ) {
            notices.upsertAll(
                listOf(
                    BidNoticeUpsertCommand(
                        bidNtceNo = "INDEPENDENT-1",
                        bidNtceOrd = "00",
                        sourceVersionAt = data.now.plusSeconds(version.toLong()),
                        noticeName = "마감 변경",
                        bidEndDate = deadline.atZoneSameInstant(clock.zone).toLocalDateTime(),
                    ),
                ),
            )
            assertThat(
                jdbc.queryForObject("SELECT bid_end_date FROM bid_notices WHERE id=?", OffsetDateTime::class.java, notice)?.toInstant(),
            ).isEqualTo(deadline.toInstant())
        }
        change(data.now.plusMinutes(6), 1)
        assertThat(worker.processDue().createdNotifications).isZero()
        clock.current.set(data.now.plusMinutes(5).toInstant())
        assertThat(worker.processDue().createdNotifications).isOne()
        change(data.now.plusMinutes(10), 2)
        assertThat(worker.processDue().createdNotifications).isZero()
        clock.current.set(data.now.plusMinutes(9).toInstant())
        assertThat(worker.processDue().createdNotifications).isOne()
        assertThat(data.count("bid_deadline_reminder_deliveries")).isEqualTo(3)
        assertThat(jdbc.queryForList("SELECT * FROM bid_deadline_reminder_deliveries WHERE offset_minutes=30")).isEqualTo(first)
    }
}
