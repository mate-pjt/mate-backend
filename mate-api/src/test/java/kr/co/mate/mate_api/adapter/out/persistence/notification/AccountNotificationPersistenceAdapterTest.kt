package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteAllCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationDeleteSelectedCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationMarkReadCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPageReadQuery
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.tools.jdbc.MockConnection
import org.jooq.tools.jdbc.MockResult
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicReference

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
    fun `아주 큰 페이지 번호는 오류 없이 빈 목록을 반환한다`() {
        val page = port.findPage(AccountNotificationPageReadQuery(accountId, Int.MAX_VALUE, 100, false, VISIBLE_AT))

        assertThat(page.content).isEmpty()
    }

    @Test
    fun `unread count preserves a PostgreSQL bigint result beyond the Int range`() {
        val expected = Int.MAX_VALUE.toLong() + 1L
        val executedSql = AtomicReference<String>()
        val field = DSL.field("unread_count", Long::class.java)
        val context = DSL.using(SQLDialect.POSTGRES)
        val result = context.newResult(field)
        result.add(context.newRecord(field).apply { value1(expected) })
        val adapter =
            AccountNotificationPersistenceAdapter(
                DSL.using(
                    MockConnection { execution ->
                        executedSql.set(execution.sql())
                        arrayOf(MockResult(1, result))
                    },
                    SQLDialect.POSTGRES,
                ),
            )

        val actual: Long = adapter.countUnread(accountId, VISIBLE_AT)

        assertThat(actual).isEqualTo(expected)
        assertThat(executedSql.get())
            .containsIgnoringCase("cast(count(")
            .containsIgnoringCase("as bigint")
            .containsIgnoringCase("account_id")
            .containsIgnoringCase("read_at")
    }

    @Test
    fun `unread count includes only unread rows owned by the requested account`() {
        val otherAccountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES ('notification-count-other@example.com', 'ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                101L,
                NOW,
            ),
        )
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_INVITATION_RECEIVED,
                102L,
                NOW.plusSeconds(1),
            ),
        )
        port.insert(
            AccountNotificationInsertCommand(
                setOf(otherAccountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                103L,
                NOW.plusSeconds(2),
            ),
        )
        val first = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT)).content.last()
        port.markRead(AccountNotificationMarkReadCommand(first.id, accountId, NOW.plusMinutes(1)))

        assertThat(port.countUnread(accountId, VISIBLE_AT)).isEqualTo(1L)
        assertThat(port.countUnread(otherAccountId, VISIBLE_AT)).isEqualTo(1L)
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

        val all = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT))
        assertThat(all.totalElements).isEqualTo(2L)
        assertThat(all.unreadCount).isEqualTo(2L)
        val first = all.content.last()
        assertThat(port.markRead(AccountNotificationMarkReadCommand(first.id, accountId, NOW.plusMinutes(1)))).isTrue()

        val unread = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, true, VISIBLE_AT))
        assertThat(unread.totalElements).isEqualTo(1L)
        assertThat(unread.unreadCount).isEqualTo(1L)
        assertThat(unread.content.single().resourceId).isEqualTo(200L)
    }

    @Test
    fun `explicit keys preserve separate events and their delivery snapshots`() {
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                100L,
                NOW,
                deduplicationKey = "membership-request:100:submitted",
                titleSnapshot = "새 소속 신청",
                bodySnapshot = "확인이 필요한 신청이 있습니다.",
                actionPathSnapshot = "/company/membership-requests/100",
            ),
        )
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                100L,
                NOW.plusSeconds(1),
                deduplicationKey = "membership-request:100:reminded",
            ),
        )

        val page = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT))

        assertThat(page.totalElements).isEqualTo(2L)
        assertThat(page.content.map { it.deduplicationKey })
            .containsExactly("membership-request:100:reminded", "membership-request:100:submitted")
        assertThat(page.content.last().titleSnapshot).isEqualTo("새 소속 신청")
        assertThat(page.content.last().bodySnapshot).isEqualTo("확인이 필요한 신청이 있습니다.")
        assertThat(page.content.last().actionPathSnapshot).isEqualTo("/company/membership-requests/100")
    }

    @Test
    fun `the same event key is deduplicated independently for each account`() {
        val otherAccountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES ('notification-other@example.com', 'ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        val event =
            AccountNotificationInsertCommand(
                setOf(accountId, otherAccountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                100L,
                NOW,
                deduplicationKey = "membership-request:100:submitted",
            )

        port.insert(event)
        port.insert(event)

        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE deduplication_key='membership-request:100:submitted'",
                Int::class.java,
            ),
        ).isEqualTo(2)
        assertThat(port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT)).totalElements).isEqualTo(1)
        assertThat(port.findPage(AccountNotificationPageReadQuery(otherAccountId, 0, 20, false, VISIBLE_AT)).totalElements).isEqualTo(1)
    }

    @Test
    fun `bid notice notification types satisfy the database constraint and preserve stored display values`() {
        val types =
            listOf(
                AccountNotificationType.BID_NOTICE_CORRECTED,
                AccountNotificationType.BID_NOTICE_REANNOUNCED,
                AccountNotificationType.BID_NOTICE_RESULT_COMPLETED,
            )

        types.forEachIndexed { index, type ->
            port.insert(
                AccountNotificationInsertCommand(
                    accountIds = setOf(accountId),
                    type = type,
                    resourceId = 500L + index,
                    createdAt = NOW.plusSeconds(index.toLong()),
                    deduplicationKey = "bid-notice-contract:${type.name}",
                    titleSnapshot = "${type.name} 제목",
                    bodySnapshot = "${type.name} 본문",
                    actionPathSnapshot = "/bid-notices/${500L + index}",
                ),
            )
        }

        val notifications = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT)).content

        assertThat(notifications.map { it.type }).containsExactlyElementsOf(types.reversed())
        assertThat(notifications.map { it.titleSnapshot }).containsExactlyElementsOf(types.reversed().map { "${it.name} 제목" })
        assertThat(notifications.map { it.bodySnapshot }).containsExactlyElementsOf(types.reversed().map { "${it.name} 본문" })
        assertThat(notifications.map { it.actionPathSnapshot })
            .containsExactly("/bid-notices/502", "/bid-notices/501", "/bid-notices/500")

        val corrected = notifications.single { it.type == AccountNotificationType.BID_NOTICE_CORRECTED }
        assertThat(port.markRead(AccountNotificationMarkReadCommand(corrected.id, accountId, NOW.plusMinutes(1)))).isTrue()
        assertThat(port.countUnread(accountId, VISIBLE_AT)).isEqualTo(2L)
        assertThat(port.findById(corrected.id, VISIBLE_AT)?.type).isEqualTo(AccountNotificationType.BID_NOTICE_CORRECTED)
    }

    @Test
    fun `selected deletion hides only own selected rows and keeps event tombstone`() {
        val other =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('delete-other@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        val event =
            AccountNotificationInsertCommand(
                setOf(accountId, other),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                900L,
                NOW,
            )
        port.insert(event)
        port.insert(event.copy(resourceId = 901L, deduplicationKey = "keep"))
        val own = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT)).content
        val target = own.single { it.resourceId == 900L }
        val foreign =
            port
                .findPage(AccountNotificationPageReadQuery(other, 0, 20, false, VISIBLE_AT))
                .content
                .first()
                .id
        val command = AccountNotificationDeleteSelectedCommand(accountId, setOf(target.id, foreign, Long.MAX_VALUE), NOW.plusMinutes(2))

        assertThat(port.deleteSelected(command)).isEqualTo(1L)
        assertThat(port.deleteSelected(command.copy(deletedAt = NOW.plusMinutes(3)))).isZero()
        assertThat(port.findById(target.id, VISIBLE_AT)).isNull()
        assertThat(port.markRead(AccountNotificationMarkReadCommand(target.id, accountId, NOW.plusMinutes(4)))).isFalse()
        port.insert(event)

        val remaining = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT))
        assertThat(remaining.totalElements).isEqualTo(1L)
        assertThat(remaining.unreadCount).isEqualTo(1L)
        assertThat(remaining.content.single().resourceId).isEqualTo(901L)
        assertThat(port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, true, VISIBLE_AT)).totalElements).isEqualTo(1L)
        assertThat(port.countUnread(other, VISIBLE_AT)).isEqualTo(2L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications", Long::class.java)).isEqualTo(4L)
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM account_notifications WHERE id=?", OffsetDateTime::class.java, target.id))
            .isEqualTo(command.deletedAt)
    }

    @Test
    fun `all deletion includes unloaded pages and leaves later arrivals and other account alone`() {
        val other =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('delete-all-other@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        repeat(45) { index ->
            port.insert(
                AccountNotificationInsertCommand(
                    setOf(accountId, other),
                    AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                    index + 1L,
                    NOW,
                ),
            )
        }
        val firstPage = port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT))
        port.markRead(AccountNotificationMarkReadCommand(firstPage.content.first().id, accountId, NOW.plusMinutes(1)))

        assertThat(port.deleteAll(AccountNotificationDeleteAllCommand(accountId, NOW.plusMinutes(2)))).isEqualTo(45L)
        assertThat(port.deleteAll(AccountNotificationDeleteAllCommand(accountId, NOW.plusMinutes(3)))).isZero()
        assertThat(port.findPage(AccountNotificationPageReadQuery(accountId, 0, 20, false, VISIBLE_AT)).totalElements).isZero()
        assertThat(port.countUnread(accountId, VISIBLE_AT)).isZero()
        assertThat(port.countUnread(other, VISIBLE_AT)).isEqualTo(45L)
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                999L,
                NOW.plusMinutes(4),
            ),
        )
        assertThat(port.countUnread(accountId, VISIBLE_AT)).isEqualTo(1L)
    }

    @Test
    fun `empty selection cannot become an all deletion`() {
        port.insert(
            AccountNotificationInsertCommand(
                setOf(accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                1L,
                NOW,
            ),
        )
        assertThat(port.deleteSelected(AccountNotificationDeleteSelectedCommand(accountId, emptySet(), NOW.plusMinutes(1)))).isZero()
        assertThat(port.countUnread(accountId, VISIBLE_AT)).isEqualTo(1L)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

/** 야간 보류와 무관한 기존 검증에서 모든 저장 알림을 공개된 것으로 보는 조회 시각이다. */
private val VISIBLE_AT: OffsetDateTime = OffsetDateTime.parse("2999-01-01T00:00:00Z")
