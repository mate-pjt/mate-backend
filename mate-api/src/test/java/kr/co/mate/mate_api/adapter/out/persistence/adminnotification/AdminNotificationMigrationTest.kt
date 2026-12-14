package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.postgresql.util.PSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.sql.Timestamp
import java.time.OffsetDateTime
import java.util.UUID

class AdminNotificationMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private val snapshotCreatedAt = OffsetDateTime.parse("2026-09-09T01:00:00.123456Z")

    // V106에서 확정되고 V108까지 유지된 역사적 종류 집합. 최신 enum으로 과거 fixture를 계산하지 않는다.
    private val historical =
        listOf(
            "COMPANY_MEMBERSHIP_REQUEST_RECEIVED",
            "COMPANY_MEMBERSHIP_REQUEST_APPROVED",
            "COMPANY_MEMBERSHIP_REQUEST_REJECTED",
            "COMPANY_MEMBERSHIP_INVITATION_RECEIVED",
            "COMPANY_MERGE_REQUEST_RECEIVED",
            "COMPANY_MERGE_PROPOSAL_RECEIVED",
            "COMPANY_MERGE_REVIEW_OPENED",
            "COMPANY_MERGE_PROPOSAL_DECLINED",
            "COMPANY_MERGE_REJECTED",
            "COMPANY_MERGE_APPEAL_RECEIVED",
            "COMPANY_MERGE_INQUIRY_RECEIVED",
            "COMPANY_MERGE_CLEANUP_STARTED",
            "BID_NOTICE_CORRECTED",
            "BID_NOTICE_REANNOUNCED",
            "BID_NOTICE_RESULT_COMPLETED",
            "BID_NOTICE_DEADLINE_REMINDER",
        )

    private val v110Types = historical + listOf("COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED", "ADMIN_DIRECT_NOTIFICATION")

    @BeforeEach
    fun reset() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(108)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun migration_v108AndReplay_preservesEveryLegacyTypeAndReadSnapshot() {
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration181@example.test','ACTIVE')")
        for (type in historical) {
            jdbc.update(
                "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at,read_at) VALUES (1,?,1,?,'원본','본문','/notices',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                type,
                type,
            )
        }
        insertNotificationSnapshot("BID_NOTICE_CORRECTED", 2)
        val before = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        assertThat(before).hasSize(17)
        assertThat(before.count { it["read_at"] != null }).isEqualTo(16)
        assertNotificationSnapshot("BID_NOTICE_CORRECTED", 2, null)
        assertThat(migrate()).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
        assertThat(migrate()).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (1,'ADMIN_DIRECT_NOTIFICATION',1,'new-181',CURRENT_TIMESTAMP)",
        )
    }

    @Test
    fun migration_v109AndReplay_preservesCompanyChangeReadAndUnreadSnapshotsAndNewTypes() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(109)
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success", Int::class.java)).isEqualTo(109)
        assertThat(
            jdbc.queryForList("SELECT script FROM flyway_schema_history WHERE version='109' AND success", String::class.java),
        ).containsExactly("V109__company_membership_change_requests.sql")
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration181@example.test','ACTIVE')")
        val companyType = "COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED"
        val readAt = OffsetDateTime.parse("2026-09-09T01:05:00.654321Z")
        insertNotificationSnapshot(companyType, 1091, readAt)
        insertNotificationSnapshot(companyType, 1092)
        assertNotificationSnapshot(companyType, 1091, readAt)
        assertNotificationSnapshot(companyType, 1092, null)
        val before = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        assertThat(before).hasSize(2)

        assertThat(migrate()).isEqualTo(1)
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
        assertThat(migrate()).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)

        // 이관 뒤에도 회사 변경 알림을 새로 저장할 수 있고 관리자 알림과 함께 읽음 이력을 유지해야 한다.
        insertNotificationSnapshot(companyType, 1101)
        insertNotificationSnapshot("ADMIN_DIRECT_NOTIFICATION", 1102)
        assertNotificationSnapshot(companyType, 1101, null)
        assertNotificationSnapshot("ADMIN_DIRECT_NOTIFICATION", 1102, null)
        assertThat(jdbc.update("UPDATE account_notifications SET read_at=? WHERE resource_id=1102", readAt)).isEqualTo(1)
        assertNotificationSnapshot("ADMIN_DIRECT_NOTIFICATION", 1102, readAt)
        val after = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        assertThat(after).hasSize(4)
        assertThat(after.take(2)).isEqualTo(before)
        assertThat(migrate()).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(after)
    }

    @Test
    fun migration_emptyDatabase_appliesThrough110WithoutClean() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(0)
        assertThat(migrate(target = "110")).isPositive()
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success", Int::class.java)).isEqualTo(110)
        assertThat(
            jdbc.queryForList("SELECT script FROM flyway_schema_history WHERE version='109' AND success", String::class.java),
        ).containsExactly("V109__company_membership_change_requests.sql")
        assertThat(
            jdbc.queryForList("SELECT script FROM flyway_schema_history WHERE version='110' AND success", String::class.java),
        ).containsExactly("V110__admin_direct_notifications.sql")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE NOT success", Int::class.java)).isZero()
        assertThat(
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name IN ('admin_notification_templates','admin_notification_dispatches','admin_notification_recipients','admin_notification_retry_requests')",
                String::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "admin_notification_templates",
            "admin_notification_dispatches",
            "admin_notification_recipients",
            "admin_notification_retry_requests",
        )
        val history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank")
        assertThat(migrate(target = "110")).isZero()
        assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank")).isEqualTo(history)
    }

    @Test
    fun migration_emptyDatabase_appliesAllResolvedMigrationsAndReplay() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(0)
        val latest = flyway(target = null)
        // 버전 번호를 고정하지 않고 현재 classpath의 전체 대상을 적용 전후 대조한다.
        // Repeatable migration의 null version도 script와 함께 보존하며 어떤 대상도 제외하지 않는다.
        val expected = latest.info().pending().map { it.version?.toString() to it.script }
        assertThat(expected).isNotEmpty().doesNotHaveDuplicates()
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(expected.size)
        latest.validate()
        assertThat(latest.info().pending()).isEmpty()
        assertThat(latest.info().applied().map { it.version?.toString() to it.script })
            .containsExactlyInAnyOrderElementsOf(expected)
        val history = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank")
        assertThat(latest.migrate().migrationsExecuted).isZero()
        latest.validate()
        assertThat(latest.info().pending()).isEmpty()
        assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank")).isEqualTo(history)
    }

    @Test
    fun `V110은 당시 허용한 알림 18종을 모두 저장한다`() {
        migrate(target = "110")
        assertThat(v110Types).hasSize(18).doesNotHaveDuplicates()
        assertAllowedNotificationTypes(v110Types)
    }

    @Test
    fun constraints_notificationTypes_matchApprovedTypesAndEnumAndAllowEveryStoredType() {
        migrate(target = null)
        val expectedTypes = v110Types + "BID_NOTICE_CANCELLED"
        assertThat(expectedTypes).hasSize(19).doesNotHaveDuplicates()
        assertThat(AccountNotificationType.entries.map { it.name }).containsExactlyInAnyOrderElementsOf(expectedTypes)
        val storedTypes = assertAllowedNotificationTypes(expectedTypes)
        assertThat(storedTypes.map(AccountNotificationType::valueOf)).containsExactlyInAnyOrderElementsOf(AccountNotificationType.entries)
    }

    // 해당 버전의 허용 목록을 검증 완료된 DB 제약과 대조하고 각 유형을 실제 저장해 다시 읽는다.
    private fun assertAllowedNotificationTypes(expectedTypes: List<String>): List<String> {
        val definition =
            jdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid='account_notifications'::regclass AND conname='chk_account_notifications_type' AND contype='c' AND convalidated",
                String::class.java,
            )!!
        val databaseTypes = Regex("'([^']*)'").findAll(definition).map { it.groupValues[1] }.toList()
        assertThat(databaseTypes).containsExactlyInAnyOrderElementsOf(expectedTypes)
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration181@example.test','ACTIVE')")
        for ((index, type) in expectedTypes.withIndex()) {
            val resourceId = index.toLong() + 1
            insertNotificationSnapshot(type, resourceId)
            assertNotificationSnapshot(type, resourceId, null)
        }
        val storedTypes = jdbc.queryForList("SELECT type FROM account_notifications ORDER BY id", String::class.java)
        assertThat(storedTypes).containsExactlyInAnyOrderElementsOf(expectedTypes)
        return storedTypes
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "UNKNOWN_NOTIFICATION_TYPE",
            "admin_direct_notification",
            "",
            " COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED",
            "COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED ",
        ],
    )
    fun constraints_invalidNotificationType_rejectsExactTypeConstraintWithoutChangingRows(type: String) {
        migrate()
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration181@example.test','ACTIVE')")
        insertNotificationSnapshot("ADMIN_DIRECT_NOTIFICATION", 1)
        val before = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        rejects("23514", "chk_account_notifications_type") { insertNotificationSnapshot(type, 2) }
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
    }

    @Test
    fun constraints_nullNotificationType_rejectsNotNullColumnWithoutChangingRows() {
        migrate()
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (1,'migration181@example.test','ACTIVE')")
        insertNotificationSnapshot("ADMIN_DIRECT_NOTIFICATION", 1)
        val before = jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")
        assertThatThrownBy { insertNotificationSnapshot(null, 2) }.isInstanceOfSatisfying(RuntimeException::class.java) { failure ->
            val postgres = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<PSQLException>().first()
            assertThat(postgres.sqlState).isEqualTo("23502")
            assertThat(postgres.serverErrorMessage?.table).isEqualTo("account_notifications")
            assertThat(postgres.serverErrorMessage?.column).isEqualTo("type")
        }
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications ORDER BY id")).isEqualTo(before)
    }

    @Test
    fun constraints_textAndContent_rejectInvalidAndStoreCodePointBoundary() {
        migrate()
        jdbc.update(
            "INSERT INTO admin_notification_templates(name,title,body,action_path,created_principal,updated_principal,created_at,updated_at) VALUES (?,?,?,?,'synthetic','synthetic',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            "😀".repeat(100),
            "😀".repeat(300),
            "😀".repeat(5000),
            "/" + "😀".repeat(999),
        )
        assertThat(jdbc.queryForObject("SELECT char_length(title) FROM admin_notification_templates", Int::class.java)).isEqualTo(300)
        for (mutation in listOf(
            "title=''",
            "body=''",
            "title=repeat('x',301)",
            "body=repeat('x',5001)",
            "action_path='//external'",
            "action_path='/%252fhost'",
            "title=E'x\\ny'",
            "body=E'x\\ry'",
        )) {
            rejects("23514", "chk_adn_template_content") { jdbc.execute("UPDATE admin_notification_templates SET $mutation") }
        }
        rejects("23514", "chk_adn_template_name") { jdbc.execute("UPDATE admin_notification_templates SET name=' '") }
    }

    @Test
    fun constraints_preparedEmptyDispatch_cannotCommit() {
        migrate()
        rejects("23514", null) {
            jdbc.update(
                "INSERT INTO admin_notification_dispatches(request_key,request_hash,target_type,target_summary,title,body,created_principal,confirmed_at,next_process_at) VALUES (?,repeat('a',64),'ALL_ACTIVE_ACCOUNTS','전체','제목','본문','synthetic',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
            )
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_notification_dispatches", Int::class.java)).isZero()
    }

    @Test
    fun constraints_selectedForeignKeysAreDeferredAndRequestUniqueIsImmediate() {
        migrate()
        val constraints =
            jdbc.queryForList(
                "SELECT conname,contype,condeferrable,condeferred FROM pg_constraint WHERE conrelid='admin_notification_dispatches'::regclass",
            )
        val selected =
            constraints.filter {
                it["conname"] in
                    listOf("admin_notification_dispatches_company_id_fkey", "admin_notification_dispatches_account_id_fkey")
            }
        assertThat(selected).hasSize(2)
        selected.forEach {
            assertThat(it["condeferrable"]).isEqualTo(true)
            assertThat(it["condeferred"]).isEqualTo(true)
        }
        val unique = constraints.single { it["conname"] == "admin_notification_dispatches_request_key_key" }
        assertThat(unique["condeferrable"]).isEqualTo(false)
        val due = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_adn_recipient_due'", String::class.java)!!
        assertThat(due).contains("dispatch_id", "next_attempt_at", "account_id", "PENDING", "RETRY_WAIT", "WHERE")
        val lease = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_adn_recipient_lease'", String::class.java)!!
        assertThat(lease).contains("lease_expires_at", "PROCESSING", "WHERE")
        assertThat(due).contains("(dispatch_id, next_attempt_at, account_id)")
        assertThat(lease).contains("(dispatch_id, lease_expires_at, account_id)")
        assertThat(
            jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_adn_recipient_status_page'", String::class.java),
        ).contains("(dispatch_id, status, account_id)")
        assertThat(
            jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_adn_dispatch_history'", String::class.java),
        ).contains("(confirmed_at DESC, id DESC)")
        assertThat(
            jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_adn_dispatch_due'", String::class.java),
        ).contains("(next_process_at, id)", "ACCEPTED", "PROCESSING", "WHERE")
    }

    // null은 명시 target을 생략해 빈 DB에서 실제 최신 migration까지 적용하는 경로다.
    private fun migrate(target: String? = "110"): Int = flyway(target).migrate().migrationsExecuted

    private fun flyway(target: String?): Flyway =
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) this.target(target) }
            .load()

    // 양수 사건 ID로 서로 다른 합성 내용과 중복 키를 만들며 null readAt은 유효한 미읽음 상태다.
    private fun insertNotificationSnapshot(
        type: String?,
        resourceId: Long,
        readAt: OffsetDateTime? = null,
    ) {
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at,read_at) VALUES (1,?,?,?,?,?,?,?,?)",
            type,
            resourceId,
            "migration181:$resourceId",
            "알림 제목 $resourceId",
            "알림 본문 $resourceId\n보존",
            "/notices/$resourceId",
            snapshotCreatedAt,
            readAt,
        )
    }

    private fun assertNotificationSnapshot(
        type: String,
        resourceId: Long,
        readAt: OffsetDateTime?,
    ) {
        val row = jdbc.queryForMap("SELECT * FROM account_notifications WHERE resource_id=?", resourceId)
        assertThat(row["id"] as Long).isPositive()
        assertThat(row["account_id"]).isEqualTo(1L)
        assertThat(row["type"]).isEqualTo(type)
        assertThat(row["resource_id"]).isEqualTo(resourceId)
        assertThat(row["deduplication_key"]).isEqualTo("migration181:$resourceId")
        assertThat(row["title_snapshot"]).isEqualTo("알림 제목 $resourceId")
        assertThat(row["body_snapshot"]).isEqualTo("알림 본문 $resourceId\n보존")
        assertThat(row["action_path_snapshot"]).isEqualTo("/notices/$resourceId")
        assertThat((row["created_at"] as Timestamp).toInstant()).isEqualTo(snapshotCreatedAt.toInstant())
        assertThat((row["read_at"] as Timestamp?)?.toInstant()).isEqualTo(readAt?.toInstant())
    }

    @Test
    fun constraints_dispatchTargetSourceCountsActorAndTime_rejectInvalidStates() {
        completeFixture()
        for ((mutation, constraint) in listOf(
            "target_type='ALL_ACTIVE_ACCOUNTS'" to "chk_adn_dispatch_target",
            "account_id=1" to "chk_adn_dispatch_target",
            "source_template_revision=NULL" to "chk_adn_dispatch_source",
            "source_template_name=' '" to "chk_adn_dispatch_source",
            "recipient_count=-1" to "chk_adn_dispatch_counts",
            "failed_count=2" to "chk_adn_dispatch_counts",
            "recipient_count=9223372036854775807,delivered_count=9223372036854775807,failed_count=1" to "chk_adn_dispatch_counts",
            "status='COMPLETED'" to "chk_adn_dispatch_status",
            "completed_at=CURRENT_TIMESTAMP" to "chk_adn_dispatch_time",
            "body=''" to "chk_adn_dispatch_content",
        )) {
            rejects("23514", constraint) { jdbc.execute("UPDATE admin_notification_dispatches SET $mutation WHERE id=1") }
        }
        for (mutation in listOf("revision=0", "recovery_round=-1", "request_hash='BAD'", "created_principal=' '")) {
            rejects("23514", null) {
                jdbc.execute("UPDATE admin_notification_dispatches SET $mutation WHERE id=1")
            }
        }
        rejects("23505", "admin_notification_dispatches_request_key_key") {
            jdbc.execute(
                "INSERT INTO admin_notification_dispatches(id,request_key,request_hash,target_type,target_summary,title,body,created_principal,confirmed_at,recipient_count,next_process_at) SELECT 2,request_key,request_hash,'ALL_ACTIVE_ACCOUNTS','전체',title,body,created_principal,confirmed_at,1,next_process_at FROM admin_notification_dispatches WHERE id=1",
            )
        }
    }

    @Test
    fun constraints_recipientStateAndRetryResult_rejectPartialTransitions() {
        completeFixture()
        for ((mutation, constraint) in listOf(
            "attempt_count=1,total_attempt_count=1" to "chk_adn_recipient_attempts",
            "claim_token='00000000-0000-0000-0000-000000000000'" to "chk_adn_recipient_claim",
            "next_attempt_at=NULL" to "chk_adn_recipient_due",
            "notification_id=1" to "chk_adn_recipient_delivery",
            "failure_code='raw-error'" to "chk_adn_recipient_failure",
        )) {
            rejects("23514", constraint) { jdbc.execute("UPDATE admin_notification_recipients SET $mutation") }
        }
        rejects("23505", "admin_notification_recipients_pkey") {
            jdbc.execute("INSERT INTO admin_notification_recipients SELECT * FROM admin_notification_recipients")
        }
        jdbc.execute(
            "UPDATE admin_notification_recipients SET status='PROCESSING',attempt_count=1,total_attempt_count=1,claim_token='00000000-0000-0000-0000-000000000000',lease_expires_at=updated_at+interval '60 seconds',next_attempt_at=NULL",
        )
        rejects("23514", "chk_adn_recipient_claim") { jdbc.execute("UPDATE admin_notification_recipients SET lease_expires_at=updated_at") }
        jdbc.execute(
            "UPDATE admin_notification_recipients SET status='FAILED',attempt_count=5,total_attempt_count=5,claim_token=NULL,lease_expires_at=NULL,failure_code='DELIVERY_FAILED'",
        )
        jdbc.execute(
            "INSERT INTO admin_notification_retry_requests(dispatch_id,request_key,request_hash,expected_revision,accepted_revision,accepted_recipient_count,recovery_round,created_principal,created_at) VALUES (1,'00000000-0000-0000-0000-000000000000',repeat('a',64),1,2,1,1,'synthetic',CURRENT_TIMESTAMP)",
        )
        for (mutation in listOf(
            "expected_revision=0",
            "accepted_revision=1",
            "accepted_recipient_count=0",
            "recovery_round=0",
            "request_hash='bad'",
            "created_principal=' '",
        )) {
            rejects("23514", null) {
                jdbc.execute("UPDATE admin_notification_retry_requests SET $mutation")
            }
        }
        rejects("23505", "admin_notification_retry_requests_pkey") {
            jdbc.execute("INSERT INTO admin_notification_retry_requests SELECT * FROM admin_notification_retry_requests")
        }
    }

    @Test
    fun constraints_referencedHistoryRows_cannotBePhysicallyDeleted() {
        completeFixture()
        jdbc.execute(
            "UPDATE admin_notification_recipients SET status='DELIVERED',attempt_count=1,total_attempt_count=1,next_attempt_at=NULL,notification_id=1,delivered_at=updated_at",
        )
        for (table in listOf(
            "accounts",
            "companies",
            "admin_notification_templates",
            "account_notifications",
            "admin_notification_dispatches",
        )) {
            rejects("23503", null) {
                jdbc.execute("DELETE FROM $table WHERE id=1")
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_notification_recipients", Int::class.java)).isEqualTo(1)
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["account", "company"])
    fun constraints_selectedForeignKeyIsCheckedAtCommit_notBeforeFinishing(kind: String) {
        migrate()
        val type = if (kind == "account") "ACCOUNT" else "COMPANY_ACTIVE_MEMBERS"
        jdbc.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    statement.execute(
                        "INSERT INTO admin_notification_dispatches(request_key,request_hash,target_type,${kind}_id,target_summary,title,body,created_principal,confirmed_at,recipient_count,next_process_at) VALUES ('00000000-0000-0000-0000-000000000000',repeat('a',64),'$type',999,'대상','제목','본문','synthetic',CURRENT_TIMESTAMP,1,CURRENT_TIMESTAMP)",
                    )
                    statement.executeQuery("SELECT count(*) FROM admin_notification_dispatches").use { row ->
                        check(row.next())
                        assertThat(row.getInt(1)).isEqualTo(1)
                    }
                }
                assertThatThrownBy { connection.commit() }.isInstanceOfSatisfying(PSQLException::class.java) { postgres ->
                    assertThat(postgres.sqlState).isEqualTo("23503")
                    assertThat(postgres.serverErrorMessage?.constraint).isEqualTo("admin_notification_dispatches_${kind}_id_fkey")
                }
            } finally {
                connection.rollback()
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_notification_dispatches", Int::class.java)).isZero()
    }

    @Test
    fun constraints_validPreparedRowFinishedWithinTransaction_commitsNonemptySnapshot() {
        completeFixture()
        jdbc.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    statement.execute(
                        "INSERT INTO admin_notification_dispatches(id,request_key,request_hash,target_type,target_summary,title,body,created_principal,confirmed_at,next_process_at) VALUES (2,'00000000-0000-0000-0000-000000000002',repeat('a',64),'ALL_ACTIVE_ACCOUNTS','전체','제목','본문','synthetic',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    )
                    statement.execute(
                        "INSERT INTO admin_notification_recipients(dispatch_id,account_id,next_attempt_at,updated_at) VALUES (2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    )
                    statement.execute("UPDATE admin_notification_dispatches SET recipient_count=1 WHERE id=2")
                }
                connection.commit()
            } finally {
                connection.rollback()
            }
        }
        assertThat(
            jdbc.queryForObject("SELECT recipient_count FROM admin_notification_dispatches WHERE id=2", Long::class.java),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM admin_notification_recipients WHERE dispatch_id=2", Long::class.java),
        ).isEqualTo(1)
    }

    private fun completeFixture() {
        migrate()
        val data = AdminNotificationTestFixture(jdbc)
        data.account(1)
        data.company(1)
        jdbc.execute(
            "INSERT INTO admin_notification_templates(id,name,title,body,created_principal,updated_principal,created_at,updated_at) VALUES (1,'원본','제목','본문','synthetic','synthetic',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
        )
        jdbc.execute(
            "INSERT INTO admin_notification_dispatches(id,request_key,request_hash,target_type,company_id,target_summary,title,body,source_template_id,source_template_name,source_template_revision,created_principal,confirmed_at,recipient_count,next_process_at) VALUES (1,'00000000-0000-0000-0000-000000000000',repeat('a',64),'COMPANY_ACTIVE_MEMBERS',1,'회사','제목','본문',1,'원본',1,'synthetic',CURRENT_TIMESTAMP,1,CURRENT_TIMESTAMP)",
        )
        jdbc.execute(
            "INSERT INTO account_notifications(id,account_id,type,resource_id,deduplication_key,created_at) VALUES (1,1,'ADMIN_DIRECT_NOTIFICATION',1,'migration-181',CURRENT_TIMESTAMP)",
        )
        jdbc.execute(
            "INSERT INTO admin_notification_recipients(dispatch_id,account_id,next_attempt_at,updated_at) VALUES (1,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
        )
    }

    private fun rejects(
        state: String,
        constraint: String?,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(RuntimeException::class.java) { failure ->
            val postgres = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<PSQLException>().first()
            assertThat(postgres.sqlState).isEqualTo(state)
            if (constraint != null) assertThat(postgres.serverErrorMessage?.constraint).isEqualTo(constraint)
        }
    }
}
