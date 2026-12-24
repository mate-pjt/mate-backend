package kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ReleaseAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountBidNoticeAlertPersistenceAdapterTest {
    @Autowired private lateinit var alerts: AccountBidNoticeAlertLifecyclePort

    @Autowired private lateinit var managedList: AccountBidNoticeAlertManagedListQueryPort

    @Autowired private lateinit var useCase: AccountBidNoticeAlertUseCase

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private var accountId: Long = 0
    private var otherAccountId: Long = 0
    private var bidNoticeId: Long = 0

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_bid_notice_alerts, bid_notices, accounts RESTART IDENTITY CASCADE")
        accountId = insertAccount("alert-owner@example.com")
        otherAccountId = insertAccount("other-owner@example.com")
        bidNoticeId = insertBidNotice("MAT175-1")
    }

    @Test
    fun `duplicate activate preserves the current boundary and reactivate starts at the new time`() {
        assertThat(alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW)))
            .extracting<Boolean> { it?.active }
            .isEqualTo(true)

        val duplicate = alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW.plusMinutes(1)))
        assertThat(duplicate?.registeredAt).isEqualTo(NOW)

        val disabled = alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW.plusMinutes(2)))
        assertThat(disabled?.active).isFalse()
        assertThat(disabled?.registeredAt).isEqualTo(NOW)
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW.plusMinutes(3)))
        assertThat(timestamp("SELECT disabled_at FROM account_bid_notice_alerts WHERE account_id=?", accountId))
            .isEqualTo(NOW.plusMinutes(2))
        assertThat(timestamp("SELECT registered_at FROM account_bid_notice_alerts WHERE account_id=?", accountId))
            .isEqualTo(NOW)

        val reactivated = alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW.plusMinutes(4)))
        assertThat(reactivated?.active).isTrue()
        assertThat(reactivated?.registeredAt).isEqualTo(NOW.plusMinutes(4))
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `concurrent activate requests converge to one row and one registration boundary`() {
        val results =
            runConcurrently(
                { useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
                { useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
            )

        assertThat(results.map { it.registeredAt }.distinct()).hasSize(1)
        assertThat(results).allMatch { it.active }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `concurrent activate and deactivate requests serialize without duplicate rows or invalid time boundaries`() {
        useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId))

        runConcurrently(
            { useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
            { useCase.deactivate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
        )

        val registeredAt = requireNotNull(timestamp("SELECT registered_at FROM account_bid_notice_alerts WHERE account_id=?", accountId))
        val disabledAt = timestamp("SELECT disabled_at FROM account_bid_notice_alerts WHERE account_id=?", accountId)
        val createdAt = requireNotNull(timestamp("SELECT created_at FROM account_bid_notice_alerts WHERE account_id=?", accountId))
        val updatedAt = requireNotNull(timestamp("SELECT updated_at FROM account_bid_notice_alerts WHERE account_id=?", accountId))
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(1)
        assertThat(createdAt).isBeforeOrEqualTo(registeredAt)
        assertThat(registeredAt).isBeforeOrEqualTo(updatedAt)
        if (disabledAt != null) {
            assertThat(disabledAt).isBetween(registeredAt, updatedAt)
        }
    }

    @Test
    fun `concurrent deactivate requests preserve the first disable boundary`() {
        useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId))

        val results =
            runConcurrently(
                { useCase.deactivate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
                { useCase.deactivate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)) },
            )

        assertThat(results).allMatch { !it.active }
        assertThat(results.map { it.registeredAt }.distinct()).hasSize(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT disabled_at = updated_at FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=?",
                Boolean::class.java,
                accountId,
                bidNoticeId,
            ),
        ).isTrue()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `알림 켜기가 전달 중인 공고를 기다려도 전달은 같은 계정의 알림을 저장하고 둘 다 끝난다`() {
        val otherNoticeId = insertBidNotice("MAT175-2")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val activation =
                requireNotNull(
                    TransactionTemplate(transactionManager).execute {
                        jdbc.queryForObject("SELECT id FROM bid_notices WHERE id=? FOR UPDATE", Long::class.java, bidNoticeId)
                        val waiting =
                            executor.submit<Boolean> {
                                useCase.activate(ChangeAccountBidNoticeAlertCommand(accountId, bidNoticeId)).active
                            }
                        awaitBlockedByCurrentTransaction()
                        // 전달이 저장하는 행처럼 계정을 외래 키로 가리키는 행을 넣는다.
                        jdbc.update(
                            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
                            accountId,
                            otherNoticeId,
                            NOW,
                            NOW,
                            NOW,
                        )
                        waiting
                    },
                )

            assertThat(activation.get(10, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(2)
    }

    @Test
    fun `account ownership is isolated and deleted notices cannot become active`() {
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW))

        assertThat(alerts.find(AccountBidNoticeAlertReadQuery(otherAccountId, bidNoticeId))).isNull()
        assertThat(alerts.deactivate(DisableAccountBidNoticeAlertCommand(otherAccountId, bidNoticeId, NOW.plusMinutes(1))))
            .isNull()
        assertThat(alerts.find(AccountBidNoticeAlertReadQuery(accountId, bidNoticeId))?.active).isTrue()

        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", NOW.plusMinutes(2), bidNoticeId)
        assertThat(alerts.find(AccountBidNoticeAlertReadQuery(accountId, bidNoticeId))?.active).isFalse()
        val deletedNoticeDisable =
            alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW.plusMinutes(3)))
        assertThat(deletedNoticeDisable?.active).isFalse()
        assertThat(deletedNoticeDisable?.registeredAt).isEqualTo(NOW)
        assertThat(alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, bidNoticeId, NOW.plusMinutes(3))))
            .isNull()
    }

    @Test
    fun `selected bulk release disables only the account's active rows and keeps the first disable time`() {
        val second = insertBidNotice("BULK-2")
        val alreadyDisabled = insertBidNotice("BULK-DISABLED")
        val untouched = insertBidNotice("BULK-UNTOUCHED")
        listOf(bidNoticeId, second, alreadyDisabled, untouched).forEach { id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW))
        }
        alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, bidNoticeId, NOW))
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, alreadyDisabled, NOW.plusMinutes(1)))
        val notRegistered = insertBidNotice("BULK-NOT-REG")

        val released =
            alerts.deactivateAll(
                DisableAccountBidNoticeAlertsCommand(
                    accountId,
                    setOf(bidNoticeId, second, alreadyDisabled, notRegistered, 999_999L),
                    NOW.plusMinutes(5),
                ),
            )

        assertThat(released).isEqualTo(2)
        assertThat(disabledAt(accountId, bidNoticeId)).isEqualTo(NOW.plusMinutes(5))
        assertThat(disabledAt(accountId, second)).isEqualTo(NOW.plusMinutes(5))
        assertThat(disabledAt(accountId, alreadyDisabled)).isEqualTo(NOW.plusMinutes(1))
        assertThat(disabledAt(accountId, untouched)).isNull()
        assertThat(disabledAt(otherAccountId, bidNoticeId)).isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT updated_at FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=?",
                OffsetDateTime::class.java,
                accountId,
                second,
            ),
        ).isEqualTo(NOW.plusMinutes(5))
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(5)
    }

    @Test
    fun `취소 공고를 선택 해제하면 취소 탭에 남은 건수가 해제 응답과 일치한다`() {
        val first = insertBidNotice("REL-CANCEL-1", "CANCELLED")
        val second = insertBidNotice("REL-CANCEL-2", "CANCELLED")
        listOf(bidNoticeId, first, second).forEach { id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW))
        }

        val result =
            useCase.release(
                ReleaseAccountBidNoticeAlertsCommand(accountId, AccountBidNoticeAlertReleaseScope.SELECTED, listOf(first)),
            )

        val remaining = page(AccountBidNoticeAlertCategory.CANCELLED)
        assertThat(result.releasedCount).isEqualTo(1)
        assertThat(result.counts.total).isEqualTo(2)
        assertThat(result.counts.cancelled).isEqualTo(1)
        assertThat(result.counts.closed).isZero()
        assertThat(remaining.totalElements).isEqualTo(result.counts.cancelled)
        assertThat(remaining.content.single().bidNoticeId).isEqualTo(second)
    }

    @Test
    fun `release all disables every active row including unpublished and deleted notices and returns fresh counts`() {
        val unpublished = insertBidNotice("REL-UNPUBLISHED", published = false)
        val deleted = insertBidNotice("REL-DELETED")
        val disabledEarlier = insertBidNotice("REL-DISABLED")
        listOf(bidNoticeId, unpublished, deleted, disabledEarlier).forEach { id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW))
        }
        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", NOW.plusMinutes(1), deleted)
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, disabledEarlier, NOW.plusMinutes(1)))
        alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, bidNoticeId, NOW))
        assertThat(page(null).counts.total).isEqualTo(1)

        val result = useCase.release(ReleaseAccountBidNoticeAlertsCommand(accountId, AccountBidNoticeAlertReleaseScope.ALL))

        assertThat(result.releasedCount).isEqualTo(3)
        assertThat(result.counts).isEqualTo(AccountBidNoticeAlertCategoryCountsResult(0, 0, 0, 0, 0, 0))
        listOf(bidNoticeId, unpublished, deleted).forEach { id -> assertThat(disabledAt(accountId, id)).isNotNull() }
        assertThat(disabledAt(accountId, disabledEarlier)).isEqualTo(NOW.plusMinutes(1))
        assertThat(disabledAt(otherAccountId, bidNoticeId)).isNull()
        assertThat(useCase.release(ReleaseAccountBidNoticeAlertsCommand(accountId, AccountBidNoticeAlertReleaseScope.ALL)).releasedCount)
            .isZero()
    }

    @Test
    fun `managed list applies one priority category and returns all unique counts`() {
        val generalFirst = insertBidNotice("GENERAL-1", "NORMAL", NOW.minusDays(1), NOW.plusDays(1))
        val generalSecond = insertBidNotice("GENERAL-2", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        val corrected = insertBidNotice("CORRECTED", "MODIFIED", NOW.minusDays(1), NOW.plusDays(1))
        val closed = insertBidNotice("CLOSED", "NORMAL", NOW.minusDays(2), NOW.minusMinutes(1))
        val correctedButClosed = insertBidNotice("CORRECTED-CLOSED", "REBID", NOW.minusDays(2), NOW.minusMinutes(1))
        val cancelled = insertBidNotice("CANCELLED", "CANCELLED", NOW.minusDays(2), NOW.plusDays(1))
        val cancelledWithResult = insertBidNotice("RESULT", "CANCELLED", NOW.minusDays(2), NOW.minusDays(1))
        jdbc.update(
            "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,'1','001','OPENED')",
            cancelledWithResult,
        )
        listOf(generalFirst, generalSecond).forEach { id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW))
        }
        listOf(corrected, closed, correctedButClosed, cancelled, cancelledWithResult).forEachIndexed { index, id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW.plusSeconds(index.toLong())))
        }
        val disabled = insertBidNotice("DISABLED", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, disabled, NOW.plusMinutes(1)))
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, disabled, NOW.plusMinutes(2)))
        val deleted = insertBidNotice("DELETED", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, deleted, NOW.plusMinutes(3)))
        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", NOW.plusMinutes(4), deleted)
        val otherOwned = insertBidNotice("OTHER", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, otherOwned, NOW.plusMinutes(5)))

        val general = page(AccountBidNoticeAlertCategory.GENERAL, size = 1)
        assertThat(general.totalElements).isEqualTo(2)
        assertThat(general.content).hasSize(1)
        assertThat(general.content.single().bidNoticeId).isEqualTo(generalSecond)
        assertThat(page(AccountBidNoticeAlertCategory.GENERAL, page = 1, size = 1).content.single().bidNoticeId)
            .isEqualTo(generalFirst)
        assertThat(general.counts.total).isEqualTo(7)
        assertThat(general.counts.general).isEqualTo(2)
        assertThat(general.counts.corrected).isEqualTo(1)
        assertThat(general.counts.closed).isEqualTo(2)
        assertThat(general.counts.cancelled).isEqualTo(1)
        assertThat(general.counts.resultCompleted).isEqualTo(1)
        val counts = general.counts
        assertThat(counts.total).isEqualTo(counts.general + counts.corrected + counts.closed + counts.resultCompleted + counts.cancelled)
        assertThat(page(AccountBidNoticeAlertCategory.CORRECTED).content.map { it.bidNoticeId }).containsExactly(corrected)
        assertThat(page(AccountBidNoticeAlertCategory.CLOSED).content.map { it.bidNoticeId })
            .containsExactlyInAnyOrder(closed, correctedButClosed)
        val cancelledPage = page(AccountBidNoticeAlertCategory.CANCELLED)
        assertThat(cancelledPage.totalElements).isEqualTo(1)
        assertThat(cancelledPage.content.single().bidNoticeId).isEqualTo(cancelled)
        assertThat(cancelledPage.content.single().category).isEqualTo(AccountBidNoticeAlertCategory.CANCELLED)
        assertThat(cancelledPage.counts).isEqualTo(general.counts)
        val beyond = page(AccountBidNoticeAlertCategory.CANCELLED, page = 1, size = 1)
        assertThat(beyond.content).isEmpty()
        assertThat(beyond.totalElements).isEqualTo(1)
        assertThat(beyond.counts).isEqualTo(general.counts)
        val result = page(AccountBidNoticeAlertCategory.RESULT_COMPLETED).content.single()
        assertThat(result.bidNoticeId).isEqualTo(cancelledWithResult)
        assertThat(result.category).isEqualTo(AccountBidNoticeAlertCategory.RESULT_COMPLETED)
        assertThat(result.progressState).isEqualTo(BidNoticeProgressState.CANCELLED)
    }

    @Test
    fun `managed list excludes unpublished history from content and every count while deactivation remains available`() {
        val published = insertBidNotice("PUBLISHED-HISTORY")
        val unpublished = insertBidNotice("UNPUBLISHED-HISTORY", published = false)
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, published, NOW))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, unpublished, NOW.plusSeconds(1)))

        val result = page(AccountBidNoticeAlertCategory.GENERAL)

        assertThat(result.content.map { it.bidNoticeId }).containsExactly(published)
        assertThat(result.totalElements).isEqualTo(1)
        assertThat(result.counts.total).isEqualTo(1)
        assertThat(result.counts.general).isEqualTo(1)
        assertThat(result.counts.corrected).isZero()
        assertThat(result.counts.closed).isZero()
        assertThat(result.counts.resultCompleted).isZero()
        assertThat(result.counts.cancelled).isZero()

        val deactivated = useCase.deactivate(ChangeAccountBidNoticeAlertCommand(accountId, unpublished))

        assertThat(deactivated.active).isFalse()
        assertThat(deactivated.registeredAt).isEqualTo(NOW.plusSeconds(1))
        assertThat(
            timestamp(
                "SELECT disabled_at FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=?",
                accountId,
                unpublished,
            ),
        ).isNotNull()
    }

    @Test
    fun `managed list prioritizes every overlapping classification and excludes unavailable registrations`() {
        val modifiedAndClosed = insertBidNotice("MODIFIED-CLOSED", "MODIFIED", NOW.minusDays(2), NOW.minusMinutes(1))
        val rebidAndClosed = insertBidNotice("REBID-CLOSED", "REBID", NOW.minusDays(2), NOW.minusMinutes(1))
        val cancelledWithResult = insertBidNotice("CANCELLED-RESULT", "CANCELLED", NOW.minusDays(2), NOW.minusMinutes(1))
        val rebidClosedWithResult = insertBidNotice("REBID-CLOSED-RESULT", "REBID", NOW.minusDays(2), NOW.minusMinutes(1))
        listOf(cancelledWithResult, rebidClosedWithResult).forEach { id ->
            jdbc.update(
                "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,'1','001','OPENED')",
                id,
            )
        }
        listOf(modifiedAndClosed, rebidAndClosed, cancelledWithResult, rebidClosedWithResult).forEach { id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW))
        }

        val disabled = insertBidNotice("OVERLAP-DISABLED", "MODIFIED", NOW.minusDays(2), NOW.minusMinutes(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, disabled, NOW))
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, disabled, NOW.plusSeconds(1)))
        val deleted = insertBidNotice("OVERLAP-DELETED", "CANCELLED", NOW.minusDays(2), NOW.minusMinutes(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, deleted, NOW))
        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", NOW.plusSeconds(1), deleted)
        val otherAccount = insertBidNotice("OVERLAP-OTHER", "REBID", NOW.minusDays(2), NOW.minusMinutes(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, otherAccount, NOW))

        val closed = page(AccountBidNoticeAlertCategory.CLOSED)
        val result = page(AccountBidNoticeAlertCategory.RESULT_COMPLETED)

        assertThat(closed.content.map { it.bidNoticeId }).containsExactlyInAnyOrder(modifiedAndClosed, rebidAndClosed)
        assertThat(result.content.map { it.bidNoticeId }).containsExactlyInAnyOrder(cancelledWithResult, rebidClosedWithResult)
        assertThat(closed.counts.total).isEqualTo(4)
        val counts = closed.counts
        assertThat(counts.total).isEqualTo(counts.general + counts.corrected + counts.closed + counts.resultCompleted + counts.cancelled)
        assertThat(closed.counts.closed).isEqualTo(2)
        assertThat(closed.counts.resultCompleted).isEqualTo(2)
    }

    @Test
    fun `managed list without category returns every category once in registration order with total counts`() {
        val general = insertBidNotice("ALL-GENERAL", "NORMAL", NOW.minusDays(1), NOW.plusDays(1))
        val corrected = insertBidNotice("ALL-CORRECTED", "MODIFIED", NOW.minusDays(1), NOW.plusDays(1))
        val correctedButClosed = insertBidNotice("ALL-CORRECTED-CLOSED", "REBID", NOW.minusDays(2), NOW.minusMinutes(1))
        val cancelled = insertBidNotice("ALL-CANCELLED", "CANCELLED", NOW.minusDays(2), NOW.minusDays(1))
        val cancelledWithResult = insertBidNotice("ALL-RESULT", "CANCELLED", NOW.minusDays(2), NOW.minusDays(1))
        jdbc.update(
            "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,'1','001','OPENED')",
            cancelledWithResult,
        )
        listOf(general, corrected, correctedButClosed, cancelledWithResult, cancelled).forEachIndexed { index, id ->
            alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW.plusSeconds(index.toLong())))
        }
        val disabled = insertBidNotice("ALL-DISABLED", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, disabled, NOW.plusMinutes(1)))
        alerts.deactivate(DisableAccountBidNoticeAlertCommand(accountId, disabled, NOW.plusMinutes(2)))
        val otherOwned = insertBidNotice("ALL-OTHER", "NORMAL", NOW.minusHours(1), NOW.plusHours(1))
        alerts.activate(SaveAccountBidNoticeAlertCommand(otherAccountId, otherOwned, NOW.plusMinutes(3)))

        val all = page(null)

        assertThat(all.content.map { it.bidNoticeId })
            .containsExactly(cancelled, cancelledWithResult, correctedButClosed, corrected, general)
        assertThat(all.content.map { it.category }).containsExactly(
            AccountBidNoticeAlertCategory.CANCELLED,
            AccountBidNoticeAlertCategory.RESULT_COMPLETED,
            AccountBidNoticeAlertCategory.CLOSED,
            AccountBidNoticeAlertCategory.CORRECTED,
            AccountBidNoticeAlertCategory.GENERAL,
        )
        assertThat(all.totalElements).isEqualTo(5)
        assertThat(all.counts.total).isEqualTo(5)
        assertThat(all.counts).isEqualTo(page(AccountBidNoticeAlertCategory.GENERAL).counts)
        assertThat(page(null, page = 1, size = 3).content.map { it.bidNoticeId }).containsExactly(corrected, general)
        assertThat(page(null, page = 2, size = 3).content).isEmpty()
        assertThat(page(null, page = 2, size = 3).totalElements).isEqualTo(5)
        assertThat(page(null, page = 2, size = 3).counts).isEqualTo(all.counts)
        assertThat(page(AccountBidNoticeAlertCategory.CLOSED).content.single().category).isEqualTo(AccountBidNoticeAlertCategory.CLOSED)
    }

    @Test
    fun `managed list without category orders same registration time by bid notice id descending`() {
        val first = insertBidNotice("TIE-FIRST", "NORMAL", NOW.minusDays(1), NOW.plusDays(1))
        val second = insertBidNotice("TIE-SECOND", "MODIFIED", NOW.minusDays(1), NOW.plusDays(1))
        listOf(first, second).forEach { id -> alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, id, NOW)) }

        assertThat(page(null).content.map { it.bidNoticeId }).containsExactly(second, first)
    }

    @Test
    fun `very large page and size never overflow into a negative database offset`() {
        alerts.activate(SaveAccountBidNoticeAlertCommand(accountId, bidNoticeId, NOW))

        val result = page(AccountBidNoticeAlertCategory.GENERAL, page = Int.MAX_VALUE, size = 100)

        assertThat(result.content).isEmpty()
        assertThat(result.totalElements).isEqualTo(1)
    }

    private fun page(
        category: AccountBidNoticeAlertCategory?,
        page: Int = 0,
        size: Int = 20,
    ) = managedList.findPage(AccountBidNoticeAlertPageReadQuery(accountId, category, page, size, NOW))

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertBidNotice(
        noticeNo: String,
        status: String = "NORMAL",
        bidBeginAt: OffsetDateTime? = null,
        bidCloseAt: OffsetDateTime? = null,
        published: Boolean = true,
    ): Long {
        val bidNoticeId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_begin_date,bid_end_date) VALUES (?,'00','알림 대상','CONSTRUCTION',?,?,?) RETURNING id",
                    Long::class.java,
                    noticeNo,
                    status,
                    bidBeginAt,
                    bidCloseAt,
                ),
            )
        if (published) {
            jdbc.update(
                "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)",
                bidNoticeId,
                NOW,
            )
        }
        return bidNoticeId
    }

    private fun disabledAt(
        ownerAccountId: Long,
        noticeId: Long,
    ): OffsetDateTime? =
        timestamp(
            "SELECT disabled_at FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=?",
            ownerAccountId,
            noticeId,
        )

    private fun timestamp(
        sql: String,
        vararg args: Any,
    ): OffsetDateTime? = jdbc.queryForObject(sql, OffsetDateTime::class.java, *args)

    /** 다른 연결이 지금 transaction의 잠금을 기다리기 시작할 때까지 확인한다. */
    private fun awaitBlockedByCurrentTransaction() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (
            jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))",
                Boolean::class.java,
            ) != true
        ) {
            check(System.nanoTime() < deadline) { "잠금을 기다리는 연결이 없습니다." }
            Thread.sleep(20)
        }
    }

    private fun <T> runConcurrently(vararg operations: () -> T): List<T> {
        val ready = CountDownLatch(operations.size)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(operations.size)
        return try {
            val futures =
                operations.map { operation ->
                    executor.submit<T> {
                        ready.countDown()
                        check(start.await(5, TimeUnit.SECONDS))
                        operation()
                    }
                }
            check(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.map { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T10:00:00+09:00")
    }
}
