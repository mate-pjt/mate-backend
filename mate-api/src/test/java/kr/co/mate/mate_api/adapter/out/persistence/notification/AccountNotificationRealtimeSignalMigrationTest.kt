package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.PGConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Connection
import java.time.OffsetDateTime

/** V133이 기존 신호와 최초 삭제 전이를 commit 이후에만 전달하는지 검증한다. */
@Testcontainers
class AccountNotificationRealtimeSignalMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbc: JdbcTemplate
    private lateinit var listenerConnection: Connection
    private lateinit var postgresListener: PGConnection

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(129)
        val postgres = server.container
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        migrateToV133()

        listenerConnection = dataSource.connection
        postgresListener = listenerConnection.unwrap(PGConnection::class.java)
        listenerConnection.createStatement().use { statement ->
            statement.execute("LISTEN $CHANNEL")
        }
    }

    @AfterEach
    fun tearDown() {
        if (::listenerConnection.isInitialized) listenerConnection.close()
    }

    @Test
    fun `committed insert emits the account identifier only`() {
        val accountId = insertAccount("commit@example.com")

        insertNotification(accountId, "commit:1", resourceId = 1)

        assertSingleNotification(accountId)
    }

    @Test
    fun `rolled back insert emits no notification`() {
        val accountId = insertAccount("rollback@example.com")

        dataSource.connection.use { connection ->
            connection.autoCommit = false
            connection
                .prepareStatement(
                    "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                        "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',1,'rollback:1',?)",
                ).use { statement ->
                    statement.setLong(1, accountId)
                    statement.setObject(2, NOW)
                    assertThat(statement.executeUpdate()).isEqualTo(1)
                }
            connection.rollback()
        }

        assertNoNotification()
    }

    @Test
    fun `conflicting insert that stores no row emits no notification`() {
        val accountId = insertAccount("conflict@example.com")
        insertNotification(accountId, "same-event", resourceId = 1)
        assertSingleNotification(accountId)

        val inserted =
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                    "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_APPROVED',2,'same-event',?) " +
                    "ON CONFLICT (account_id,deduplication_key) DO NOTHING",
                accountId,
                NOW.plusSeconds(1),
            )

        assertThat(inserted).isZero()
        assertNoNotification()
    }

    @Test
    fun `actual read time transition emits a notification`() {
        val accountId = insertAccount("read-transition@example.com")
        val notificationId = insertNotification(accountId, "read:1", resourceId = 1)
        assertSingleNotification(accountId)

        val updated =
            jdbc.update(
                "UPDATE account_notifications SET read_at=? WHERE id=?",
                READ_AT,
                notificationId,
            )

        assertThat(updated).isEqualTo(1)
        assertSingleNotification(accountId)
    }

    @Test
    fun `writing the same read time again emits no notification`() {
        val accountId = insertAccount("read-noop@example.com")
        val notificationId = insertNotification(accountId, "read:noop", resourceId = 1)
        assertSingleNotification(accountId)
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT, notificationId)
        assertSingleNotification(accountId)

        val updated =
            jdbc.update(
                "UPDATE account_notifications SET read_at=? WHERE id=?",
                READ_AT,
                notificationId,
            )

        assertThat(updated).isEqualTo(1)
        assertNoNotification()
    }

    @Test
    fun `changing one non-null read time to another emits no notification`() {
        val accountId = insertAccount("read-correction@example.com")
        val notificationId = insertNotification(accountId, "read:correction", resourceId = 1)
        assertSingleNotification(accountId)
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT, notificationId)
        assertSingleNotification(accountId)

        val updated = jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT.plusMinutes(1), notificationId)

        assertThat(updated).isEqualTo(1)
        assertNoNotification()
    }

    @Test
    fun `clearing a non-null read time emits no notification`() {
        val accountId = insertAccount("read-clear@example.com")
        val notificationId = insertNotification(accountId, "read:clear", resourceId = 1)
        assertSingleNotification(accountId)
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT, notificationId)
        assertSingleNotification(accountId)

        val updated = jdbc.update("UPDATE account_notifications SET read_at=NULL WHERE id=?", notificationId)

        assertThat(updated).isEqualTo(1)
        assertNoNotification()
    }

    @Test
    fun `updating a column unrelated to read time emits no notification`() {
        val accountId = insertAccount("unrelated-update@example.com")
        val notificationId = insertNotification(accountId, "read:unrelated", resourceId = 1)
        assertSingleNotification(accountId)

        val updated = jdbc.update("UPDATE account_notifications SET resource_id=resource_id+1 WHERE id=?", notificationId)

        assertThat(updated).isEqualTo(1)
        assertNoNotification()
    }

    @Test
    fun `rolled back first read transition emits no notification`() {
        val accountId = insertAccount("read-rollback@example.com")
        val notificationId = insertNotification(accountId, "read:rollback", resourceId = 1)
        assertSingleNotification(accountId)

        dataSource.connection.use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("UPDATE account_notifications SET read_at=? WHERE id=?").use { statement ->
                statement.setObject(1, READ_AT)
                statement.setLong(2, notificationId)
                assertThat(statement.executeUpdate()).isEqualTo(1)
            }
            connection.rollback()
        }

        assertNoNotification()
    }

    @Test
    fun `first deletion emits only after commit and repeated deletion emits nothing`() {
        val accountId = insertAccount("delete-commit@example.com")
        val id = insertNotification(accountId, "delete:commit", 1)
        assertSingleNotification(accountId)
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("UPDATE account_notifications SET deleted_at=? WHERE id=? AND deleted_at IS NULL").use {
                it.setObject(1, READ_AT)
                it.setLong(2, id)
                assertThat(it.executeUpdate()).isEqualTo(1)
            }
            assertNoNotification()
            connection.commit()
        }
        assertSingleNotification(accountId)
        assertThat(jdbc.update("UPDATE account_notifications SET deleted_at=? WHERE id=? AND deleted_at IS NULL", READ_AT, id)).isZero()
        assertNoNotification()
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT, id)
        assertNoNotification()
    }

    @Test
    fun `rolled back deletion leaves visible row and emits no signal`() {
        val accountId = insertAccount("delete-rollback@example.com")
        val id = insertNotification(accountId, "delete:rollback", 1)
        assertSingleNotification(accountId)
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("UPDATE account_notifications SET deleted_at=? WHERE id=?").use {
                it.setObject(1, READ_AT)
                it.setLong(2, id)
                it.executeUpdate()
            }
            connection.rollback()
        }
        assertNoNotification()
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE id=? AND deleted_at IS NULL", Long::class.java, id),
        ).isEqualTo(1L)
    }

    @Test
    fun `deletion tombstone prevents duplicate event from being inserted again`() {
        val accountId = insertAccount("delete-replay@example.com")
        val id = insertNotification(accountId, "delete:replay", 1)
        assertSingleNotification(accountId)
        jdbc.update("UPDATE account_notifications SET deleted_at=? WHERE id=?", READ_AT, id)
        assertSingleNotification(accountId)
        assertThat(
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                    "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',1,'delete:replay',?) ON CONFLICT DO NOTHING",
                accountId,
                NOW,
            ),
        ).isZero()
        assertNoNotification()
    }

    @Test
    fun `upgrade from 132 preserves existing data and supports old SQL alongside deletion`() {
        listenerConnection.close()
        SharedPostgresTestServers.migration.resetMigrationDatabase(129)
        migrateTo(132)
        val accountId = insertAccount("upgrade@example.com")
        val id = insertNotification(accountId, "upgrade:existing", 41)
        jdbc.update("UPDATE account_notifications SET read_at=? WHERE id=?", READ_AT, id)
        val dispatchId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO admin_notification_dispatches(request_key,request_hash,target_type,account_id,target_summary,title,body," +
                        "created_principal,confirmed_at,recipient_count,next_process_at) " +
                        "VALUES (gen_random_uuid(),repeat('a',64),'ACCOUNT',?,'target','title','body','test',?,1,?) RETURNING id",
                    Long::class.java,
                    accountId,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO admin_notification_recipients(dispatch_id,account_id,status,attempt_count,total_attempt_count," +
                "notification_id,delivered_at,updated_at) VALUES (?,?,'DELIVERED',1,1,?,?,?)",
            dispatchId,
            accountId,
            id,
            NOW,
            NOW,
        )
        migrateTo(133)
        listenerConnection = dataSource.connection
        postgresListener = listenerConnection.unwrap(PGConnection::class.java)
        listenerConnection.createStatement().use { it.execute("LISTEN $CHANNEL") }

        assertThat(jdbc.queryForObject("SELECT read_at FROM account_notifications WHERE id=?", OffsetDateTime::class.java, id))
            .isEqualTo(READ_AT)
        assertThat(
            jdbc.queryForObject(
                "SELECT notification_id FROM admin_notification_recipients WHERE dispatch_id=?",
                Long::class.java,
                dispatchId,
            ),
        ).isEqualTo(id)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE id=? AND deleted_at IS NULL", Long::class.java, id),
        ).isEqualTo(1L)
        assertThat(
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                    "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',41,'upgrade:existing',?) ON CONFLICT DO NOTHING",
                accountId,
                NOW,
            ),
        ).isZero()
        val oldId = insertNotification(accountId, "upgrade:old-sql", 42)
        assertSingleNotification(accountId)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE account_id=?", Long::class.java, accountId))
            .isEqualTo(2L)
        assertThat(
            jdbc.update(
                "UPDATE account_notifications SET read_at=? WHERE id=? AND account_id=? AND read_at IS NULL",
                READ_AT,
                oldId,
                accountId,
            ),
        ).isEqualTo(1)
        assertSingleNotification(accountId)
        assertThat(
            jdbc.update(
                "UPDATE account_notifications SET deleted_at=? WHERE id=? AND account_id=? AND deleted_at IS NULL",
                READ_AT,
                id,
                accountId,
            ),
        ).isEqualTo(1)
        assertSingleNotification(accountId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE account_id=? AND deleted_at IS NULL",
                Long::class.java,
                accountId,
            ),
        ).isEqualTo(1L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE account_id=?", Long::class.java, accountId))
            .isEqualTo(2L)
        assertThat(
            jdbc.queryForObject(
                "SELECT notification_id FROM admin_notification_recipients WHERE dispatch_id=?",
                Long::class.java,
                dispatchId,
            ),
        ).isEqualTo(id)
    }

    private fun migrateTo(version: Int) {
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertNotification(
        accountId: Long,
        deduplicationKey: String,
        resourceId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) " +
                    "VALUES (?,'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',?,?,?) RETURNING id",
                Long::class.java,
                accountId,
                resourceId,
                deduplicationKey,
                NOW,
            ),
        )

    private fun assertSingleNotification(accountId: Long) {
        val notifications = postgresListener.getNotifications(NOTIFICATION_TIMEOUT_MILLIS).orEmpty()

        assertThat(notifications).hasSize(1)
        assertThat(notifications.single().name).isEqualTo(CHANNEL)
        assertThat(notifications.single().parameter).isEqualTo(accountId.toString())
    }

    private fun assertNoNotification() {
        assertThat(postgresListener.getNotifications(NO_NOTIFICATION_TIMEOUT_MILLIS).orEmpty()).isEmpty()
    }

    private fun migrateToV133() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("133"))
            .load()
            .migrate()
    }

    private companion object {
        const val CHANNEL = "mate_account_notification_changed"
        const val NOTIFICATION_TIMEOUT_MILLIS = 2_000
        const val NO_NOTIFICATION_TIMEOUT_MILLIS = 250
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T10:00:00+09:00")
        val READ_AT: OffsetDateTime = NOW.plusMinutes(1)
    }
}
