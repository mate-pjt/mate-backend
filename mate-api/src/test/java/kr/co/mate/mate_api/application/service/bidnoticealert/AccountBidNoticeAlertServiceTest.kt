package kr.co.mate.mate_api.application.service.bidnoticealert

import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ReleaseAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertCategoryCountsReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertRecord
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AccountBidNoticeAlertServiceTest {
    private val accounts = mock(AccountPort::class.java)
    private val publicationGuard = mock(BidNoticeUserPublicationGuard::class.java)
    private val lifecycle = mock(AccountBidNoticeAlertLifecyclePort::class.java)
    private val managedList = mock(AccountBidNoticeAlertManagedListQueryPort::class.java)
    private val service = AccountBidNoticeAlertService(accounts, publicationGuard, lifecycle, managedList, CLOCK)

    @Test
    fun `published activation locks the active account and uses the server confirmed time`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        val save = SaveAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID, NOW)
        `when`(lifecycle.activate(save)).thenReturn(AccountBidNoticeAlertRecord(BID_NOTICE_ID, true, NOW))

        val result = service.activate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID))

        assertThat(result.active).isTrue()
        assertThat(result.registeredAt).isEqualTo(NOW)
        inOrder(accounts, publicationGuard, lifecycle).run {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(publicationGuard).requirePublished(BID_NOTICE_ID)
            verify(lifecycle).activate(save)
        }
    }

    @Test
    fun `unpublished activation returns resource not found before lifecycle write`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        doThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND))
            .`when`(publicationGuard)
            .requirePublished(BID_NOTICE_ID)

        assertThatThrownBy { service.activate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }

        inOrder(accounts, publicationGuard).run {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(publicationGuard).requirePublished(BID_NOTICE_ID)
        }
        verifyNoInteractions(lifecycle)
    }

    @Test
    fun `activate rejects a missing or deleted bid notice`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(lifecycle.activate(SaveAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID, NOW))).thenReturn(null)

        assertThatThrownBy { service.activate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
    }

    @Test
    fun `deactivate without a stored row is idempotently inactive`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        val disable = DisableAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID, NOW)
        `when`(lifecycle.deactivate(disable)).thenReturn(null)

        val result = service.deactivate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID))

        assertThat(result.active).isFalse()
        assertThat(result.registeredAt).isNull()
        verify(lifecycle).deactivate(disable)
        verifyNoInteractions(publicationGuard)
    }

    @Test
    fun `status reads only the authenticated account row`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val query = AccountBidNoticeAlertReadQuery(ACCOUNT_ID, BID_NOTICE_ID)
        `when`(lifecycle.find(query)).thenReturn(AccountBidNoticeAlertRecord(BID_NOTICE_ID, false, NOW.minusDays(1)))

        val result = service.getStatus(AccountBidNoticeAlertStatusQuery(ACCOUNT_ID, BID_NOTICE_ID))

        assertThat(result.active).isFalse()
        assertThat(result.registeredAt).isEqualTo(NOW.minusDays(1))
        verify(lifecycle).find(query)
    }

    @Test
    fun `activate rejects an inactive account before writing`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))

        assertThatThrownBy { service.activate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
            }
        verifyNoInteractions(publicationGuard, lifecycle)
    }

    @Test
    fun `deactivate rejects a missing account before writing`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(null)

        assertThatThrownBy { service.deactivate(ChangeAccountBidNoticeAlertCommand(ACCOUNT_ID, BID_NOTICE_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_FOUND)
            }
    }

    @Test
    fun `status rejects a deleted account represented by the account port as missing`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(null)

        assertThatThrownBy { service.getStatus(AccountBidNoticeAlertStatusQuery(ACCOUNT_ID, BID_NOTICE_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_FOUND)
            }
    }

    @Test
    fun `page passes one server requested time to the snapshot query`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val readQuery =
            AccountBidNoticeAlertPageReadQuery(
                ACCOUNT_ID,
                AccountBidNoticeAlertCategory.GENERAL,
                0,
                20,
                NOW,
            )
        `when`(managedList.findPage(readQuery)).thenReturn(
            AccountBidNoticeAlertPageReadModel(
                emptyList(),
                0,
                AccountBidNoticeAlertCategoryCountsReadModel(0, 0, 0, 0, 0, 0),
            ),
        )

        val result =
            service.getPage(AccountBidNoticeAlertPageQuery(ACCOUNT_ID, AccountBidNoticeAlertCategory.GENERAL, 0, 20))

        assertThat(result.totalElements).isZero()
        assertThat(result.counts.total).isZero()
        verify(managedList).findPage(readQuery)
    }

    @Test
    fun `page without category passes a null category and keeps it null in the result`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        val readQuery = AccountBidNoticeAlertPageReadQuery(ACCOUNT_ID, null, 0, 20, NOW)
        `when`(managedList.findPage(readQuery)).thenReturn(
            AccountBidNoticeAlertPageReadModel(emptyList(), 3, AccountBidNoticeAlertCategoryCountsReadModel(3, 1, 1, 1, 0, 0)),
        )

        val result = service.getPage(AccountBidNoticeAlertPageQuery(ACCOUNT_ID, null, 0, 20))

        assertThat(result.category).isNull()
        assertThat(result.totalElements).isEqualTo(3)
        verify(managedList).findPage(readQuery)
    }

    @Test
    fun `page keeps content and counts in a repeatable read transaction`() {
        val annotation =
            AccountBidNoticeAlertService::class.java
                .getMethod("getPage", AccountBidNoticeAlertPageQuery::class.java)
                .getAnnotation(Transactional::class.java)

        assertThat(annotation.readOnly).isTrue()
        assertThat(annotation.isolation).isEqualTo(Isolation.REPEATABLE_READ)
    }

    @Test
    fun `selected release locks the account and uses one server time for the update and the counts`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        val disable = DisableAccountBidNoticeAlertsCommand(ACCOUNT_ID, setOf(BID_NOTICE_ID, 21L), NOW)
        `when`(lifecycle.deactivateAll(disable)).thenReturn(1)
        `when`(managedList.countByCategory(ACCOUNT_ID, NOW)).thenReturn(AccountBidNoticeAlertCategoryCountsReadModel(2, 1, 0, 0, 0, 1))

        val result =
            service.release(
                ReleaseAccountBidNoticeAlertsCommand(
                    ACCOUNT_ID,
                    AccountBidNoticeAlertReleaseScope.SELECTED,
                    listOf(BID_NOTICE_ID, 21L, BID_NOTICE_ID),
                ),
            )

        assertThat(result.releasedCount).isEqualTo(1)
        assertThat(result.counts).isEqualTo(AccountBidNoticeAlertCategoryCountsResult(2, 1, 0, 0, 0, 1))
        inOrder(accounts, lifecycle, managedList).run {
            verify(accounts).findByIdForUpdate(ACCOUNT_ID)
            verify(lifecycle).deactivateAll(disable)
            verify(managedList).countByCategory(ACCOUNT_ID, NOW)
        }
        verifyNoInteractions(publicationGuard)
    }

    @Test
    fun `all release targets every active alert of the account`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        val disable = DisableAccountBidNoticeAlertsCommand(ACCOUNT_ID, null, NOW)
        `when`(lifecycle.deactivateAll(disable)).thenReturn(5)
        `when`(managedList.countByCategory(ACCOUNT_ID, NOW)).thenReturn(AccountBidNoticeAlertCategoryCountsReadModel(0, 0, 0, 0, 0, 0))

        val result = service.release(ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.ALL))

        assertThat(result.releasedCount).isEqualTo(5)
        assertThat(result.counts.total).isZero()
        verify(lifecycle).deactivateAll(disable)
    }

    @Test
    fun `invalid release commands are rejected before reading the account`() {
        listOf(
            ReleaseAccountBidNoticeAlertsCommand(0, AccountBidNoticeAlertReleaseScope.ALL),
            ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.ALL, listOf(BID_NOTICE_ID)),
            ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.SELECTED),
            ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.SELECTED, listOf(0L)),
            ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.SELECTED, (1L..1001L).toList()),
        ).forEach { command ->
            assertThatThrownBy { service.release(command) }
                .isInstanceOfSatisfying(MateException::class.java) { error ->
                    assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(accounts, lifecycle, managedList)
    }

    @Test
    fun `release rejects an inactive account before writing`() {
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))

        assertThatThrownBy { service.release(ReleaseAccountBidNoticeAlertsCommand(ACCOUNT_ID, AccountBidNoticeAlertReleaseScope.ALL)) }
            .isInstanceOf(MateException::class.java)
        verifyNoInteractions(lifecycle, managedList)
    }

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("alert@example.com"),
            "사용자",
            null,
            null,
            null,
            false,
            status,
            NOW.minusDays(10),
            NOW.minusDays(1),
            null,
        )

    private companion object {
        const val ACCOUNT_ID = 10L
        const val BID_NOTICE_ID = 20L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T01:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-31T01:00:00Z"), ZoneOffset.UTC)
    }
}
