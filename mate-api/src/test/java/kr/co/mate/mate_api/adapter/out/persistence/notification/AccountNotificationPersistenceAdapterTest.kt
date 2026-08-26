package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountNotificationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: AccountNotificationPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private var accountId: Long = 0L

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_notifications, accounts RESTART IDENTITY CASCADE")
        accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES ('notification@example.com', 'ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
    }

    @Test
    fun `duplicate fact is ignored and unread count is independent from page filter`() {
        val received =
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                100L,
                NOW,
            )
        port.insert(received)
        port.insert(received)
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_INVITATION_RECEIVED,
                200L,
                NOW.plusSeconds(1),
            ),
        )

        val all = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false))
        assertThat(all.totalElements).isEqualTo(2L)
        assertThat(all.unreadCount).isEqualTo(2L)
        val first = all.content.last()
        assertThat(port.markRead(AccountNotificationMarkReadCommand(first.id, accountId, NOW.plusMinutes(1)))).isTrue()

        val unread = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, true))
        assertThat(unread.totalElements).isEqualTo(1L)
        assertThat(unread.unreadCount).isEqualTo(1L)
        assertThat(unread.content.single().resourceId).isEqualTo(200L)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
