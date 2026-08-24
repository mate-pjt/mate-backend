package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime

@Testcontainers
class AccountCompanyMembershipMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(
                    postgres.jdbcUrl,
                    postgres.username,
                    postgres.password,
                ),
            )
        SharedPostgresTestServers.migration.resetMigrationDatabase(35)
    }

    @DisplayName("V36은 기존 member가 있으면 명확히 실패하고 모든 스키마 변경을 롤백한다")
    @Test
    fun migrate_existingMember_failsAndRollsBack() {
        assertThat(sequenceExists("members_id_seq")).isTrue()
        assertThat(constraintNames("members"))
            .contains("members_pkey", "members_email_key", "fk_members_company")
        val companyId = insertCompany("1000000001")
        val memberId = insertMember(companyId)

        assertThatThrownBy { migrateLatest() }
            .isInstanceOf(FlywayException::class.java)
            .hasStackTraceContaining(MEMBER_PRECONDITION_MESSAGE)

        assertThat(tableExists("members")).isTrue()
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM members WHERE id = ?", Int::class.java, memberId))
            .isOne()
        assertThat(tableExists("accounts")).isFalse()
        assertThat(tableExists("platform_operators")).isFalse()
        assertThat(tableExists("company_memberships")).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '36'",
                Int::class.java,
            ),
        ).isZero()
    }

    @DisplayName("최신 스키마는 소셜 account와 PlatformOperator credential을 분리하고 수동 요청 참조를 전환한다")
    @Test
    fun migrate_emptyMembers_createsAccountSchemaAndRenamesManualReference() {
        migrateLatest()

        assertThat(tableExists("members")).isFalse()
        assertThat(tableExists("roles")).isFalse()
        assertThat(tableExists("member_roles")).isFalse()
        assertThat(tableExists("accounts")).isTrue()
        assertThat(tableExists("platform_operators")).isTrue()
        assertThat(sequenceExists("accounts_id_seq")).isTrue()
        assertThat(sequenceExists("members_id_seq")).isFalse()
        assertThat(constraintNames("accounts"))
            .contains("accounts_pkey", "chk_accounts_status")
            .doesNotContain("accounts_email_key")
            .doesNotContain("members_pkey", "members_email_key", "fk_members_company")
        assertThat(columnNames("accounts"))
            .contains(
                "email",
                "name",
                "birth_date",
                "mobile_phone",
                "profile_image_url",
                "email_verified_at",
                "two_factor_enabled",
                "status",
                "created_at",
                "updated_at",
                "deleted_at",
            ).doesNotContain(
                "company_id",
                "password",
                "password_hash",
                "phone",
                "email_verified",
                "job_title",
                "department",
                "office_phone",
            )
        assertThat(columnNames(MANUAL_REQUEST_TABLE))
            .contains("requested_by_operator_id", "requested_by_principal")
            .doesNotContain("requested_by_member_id", "requested_by_account_id")
        assertThat(foreignKeyTarget("fk_bn_base_amount_manual_requested_operator"))
            .isEqualTo("platform_operators")
        assertThat(columnNames(PURCHASE_MANUAL_REQUEST_TABLE))
            .contains("requested_by_operator_id", "requested_by_principal")
            .doesNotContain("requested_by_member_id", "requested_by_account_id")
        assertThat(foreignKeyTarget("fk_bn_purchase_manual_requested_operator"))
            .isEqualTo("platform_operators")
        assertThat(columnNames("platform_operators"))
            .containsExactlyInAnyOrder(
                "id",
                "login_id",
                "password_hash",
                "name",
                "created_at",
                "updated_at",
            )
        assertThat(constraintNames("platform_operators"))
            .contains(
                "platform_operators_pkey",
                "uq_platform_operators_login_id",
                "chk_platform_operators_login_id",
                "chk_platform_operators_password_hash",
                "chk_platform_operators_name",
            )

        val accountId = insertAccount("account-schema@example.com", "ACTIVE")
        val account = jdbcTemplate.queryForMap("SELECT * FROM accounts WHERE id = ?", accountId)
        assertThat(account["name"]).isNull()
        assertThat(account["mobile_phone"]).isNull()
        assertThat(account["created_at"]).isNotNull()
        assertThat(account["updated_at"]).isNotNull()
        assertThatThrownBy { insertAccount("invalid-status@example.com", "PENDING") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO accounts (email) VALUES (?)",
                "missing-status@example.com",
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @DisplayName("V36 PlatformOperator는 정규화된 login ID만 허용하고 수동 요청 감사를 선택적으로 연결한다")
    @Test
    fun migrate_emptyMembers_enforcesPlatformOperatorAndManualRequestContracts() {
        migrateLatest()
        val operatorId = insertPlatformOperator("mate.operator", "encoded-password", "Mate 운영자")

        assertThatThrownBy { insertPlatformOperator("mate.operator", "another-hash", "중복 운영자") }
            .isInstanceOf(DataAccessException::class.java)
        listOf("Mate.Operator", " mate.operator", "mate.operator ", "   ", "a".repeat(101)).forEach { loginId ->
            assertThatThrownBy { insertPlatformOperator(loginId, "encoded-password", "잘못된 운영자") }
                .isInstanceOf(DataAccessException::class.java)
        }
        assertThatThrownBy { insertPlatformOperator("blank-password", "   ", "운영자") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertPlatformOperator("blank-name", "encoded-password", "   ") }
            .isInstanceOf(DataAccessException::class.java)

        val requestWithoutOperatorId = insertManualRequest(null, "internal-api")
        val requestWithOperatorId = insertManualRequest(operatorId, "mate.operator")
        assertThat(requestedByOperatorId(requestWithoutOperatorId)).isNull()
        assertThat(requestedByOperatorId(requestWithOperatorId)).isEqualTo(operatorId)
        val purchaseRequestWithoutOperatorId = insertPurchaseManualRequest(null, "internal-api")
        val purchaseRequestWithOperatorId = insertPurchaseManualRequest(operatorId, "mate.operator")
        assertThat(purchaseRequestedByOperatorId(purchaseRequestWithoutOperatorId)).isNull()
        assertThat(purchaseRequestedByOperatorId(purchaseRequestWithOperatorId)).isEqualTo(operatorId)
        assertThatThrownBy { insertManualRequest(Long.MAX_VALUE, "unknown-operator") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertPurchaseManualRequest(Long.MAX_VALUE, "unknown-operator") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertManualRequest(null, null) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { jdbcTemplate.update("DELETE FROM platform_operators WHERE id = ?", operatorId) }
            .isInstanceOf(DataAccessException::class.java)
    }

    @DisplayName("V36 company membership 제약은 상태 수명주기와 계정당 활성 소속 하나를 보장한다")
    @Test
    fun migrate_emptyMembers_enforcesMembershipLifecycleAndIndexes() {
        migrateTo(36)
        val accountId = insertAccount("membership@example.com", "ACTIVE")
        val endingAccountId = insertAccount("ending-account@example.com", "ACTIVE")
        val firstCompanyId = insertCompany("1000000002")
        val secondCompanyId = insertCompany("1000000003")

        insertMembership(accountId, firstCompanyId, "ADMIN", "ACTIVE")
        insertMembership(accountId, firstCompanyId, "VIEWER", "LEFT", endingAccountId = endingAccountId)
        insertMembership(accountId, firstCompanyId, "AGENT", "REMOVED", endingAccountId = endingAccountId)

        assertThatThrownBy { insertMembership(accountId, secondCompanyId, "VIEWER", "ACTIVE") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertMembership(endingAccountId, firstCompanyId, "OWNER", "ACTIVE") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertMembership(endingAccountId, firstCompanyId, "VIEWER", "PENDING") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            insertMembership(
                endingAccountId,
                firstCompanyId,
                "VIEWER",
                "ACTIVE",
                endingAccountId = endingAccountId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertMembership(endingAccountId, firstCompanyId, "VIEWER", "LEFT") }
            .isInstanceOf(DataAccessException::class.java)

        val timestamps =
            jdbcTemplate.queryForMap(
                "SELECT created_at, updated_at FROM company_memberships WHERE account_id = ? AND status = 'ACTIVE'",
                accountId,
            )
        assertThat(timestamps["created_at"]).isNotNull()
        assertThat(timestamps["updated_at"]).isNotNull()
        assertThat(indexNames("company_memberships"))
            .contains(
                "uq_company_memberships_active_account",
                "idx_company_memberships_company_status_role",
                "idx_company_memberships_account_status",
            )
        assertThatThrownBy { jdbcTemplate.update("DELETE FROM accounts WHERE id = ?", accountId) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { jdbcTemplate.update("DELETE FROM companies WHERE id = ?", firstCompanyId) }
            .isInstanceOf(DataAccessException::class.java)
    }

    @DisplayName("최신 company membership은 position과 leaf permission만 저장한다")
    @Test
    fun migrate_latestMembership_usesPositionAndPermissionContract() {
        migrateLatest()
        val accountId = insertAccount("latest-membership@example.com", "ACTIVE")
        val companyId = insertCompany("1000000004")
        val positionId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO company_positions (company_id, type, name)
                VALUES (?, 'CUSTOM', '사원')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                companyId,
            ) ?: error("최신 소속 직급을 저장할 수 없습니다.")
        val membershipId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO company_memberships
                    (account_id, company_id, position_id, version, status, joined_at)
                VALUES (?, ?, ?, 1, 'ACTIVE', '2026-08-07T10:00:00+09:00')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                accountId,
                companyId,
                positionId,
            ) ?: error("최신 소속을 저장할 수 없습니다.")
        listOf("COMPANY_INFORMATION_VIEW", "COMPANY_MEMBER_LIST_VIEW").forEach { permissionCode ->
            jdbcTemplate.update(
                """
                INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
                VALUES (?, ?, CURRENT_TIMESTAMP)
                """.trimIndent(),
                membershipId,
                permissionCode,
            )
        }

        assertThat(columnNames("company_memberships"))
            .contains("position_id", "version")
            .doesNotContain("role", "job_title", "department")
        assertThat(indexNames("company_memberships"))
            .contains("uq_company_memberships_active_account", "idx_company_memberships_account_status")
            .doesNotContain("idx_company_memberships_company_status_role")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_membership_permissions WHERE membership_id = ?",
                Int::class.java,
                membershipId,
            ),
        ).isEqualTo(2)
    }

    private fun insertCompany(businessNumber: String): Long {
        val hasVerificationStatus = "verification_status" in columnNames("companies")
        val sql =
            if (hasVerificationStatus) {
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '마이그레이션 테스트 회사', ?, '대표자', 'LEGACY')
                RETURNING id
                """.trimIndent()
            } else {
                """
                INSERT INTO companies (type, company_name, business_number, representative_name)
                VALUES ('CONSTRUCTION', '마이그레이션 테스트 회사', ?, '대표자')
                RETURNING id
                """.trimIndent()
            }
        return jdbcTemplate.queryForObject(sql, Long::class.java, businessNumber)
            ?: error("마이그레이션 테스트 회사를 저장할 수 없습니다.")
    }

    private fun insertMember(companyId: Long): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO members (company_id, email, password, name, phone, status)
            VALUES (?, 'existing-member@example.com', 'encoded-password', '기존회원', '01012345678', 'ACTIVE')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            companyId,
        ) ?: error("V36 사전조건 검증용 member를 저장할 수 없습니다.")

    private fun insertAccount(
        email: String,
        status: String,
    ): Long {
        val accountId =
            if ("password_hash" in columnNames("accounts")) {
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', ?) RETURNING id",
                    Long::class.java,
                    email,
                    status,
                )
            } else {
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES (?, ?) RETURNING id",
                    Long::class.java,
                    email,
                    status,
                )
            }
        return accountId ?: error("마이그레이션 테스트 account를 저장할 수 없습니다.")
    }

    private fun insertPlatformOperator(
        loginId: String,
        passwordHash: String,
        name: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO platform_operators (login_id, password_hash, name)
            VALUES (?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            loginId,
            passwordHash,
            name,
        ) ?: error("마이그레이션 테스트 PlatformOperator를 저장할 수 없습니다.")

    private fun insertManualRequest(
        operatorId: Long?,
        principal: String?,
    ): Long {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_base_amount_manual_collection_requests (
                manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type, status,
                collection_run_id, request_key, requested_by_principal, requested_by_operator_id
            ) VALUES (gen_random_uuid(), ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'PENDING', ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "operator-migration-$collectionRunId",
            bidNoticeId,
            collectionRunId,
            "operator-migration:$collectionRunId",
            principal,
            operatorId,
        ) ?: error("마이그레이션 테스트 수동 요청을 저장할 수 없습니다.")
    }

    private fun insertBidNotice(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, '000', '운영자 감사 마이그레이션 공고', 'CONSTRUCTION', 'NORMAL')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "OP${System.nanoTime()}",
        ) ?: error("마이그레이션 테스트 공고를 저장할 수 없습니다.")

    private fun insertPurchaseManualRequest(
        operatorId: Long?,
        principal: String,
    ): Long {
        val bidNoticeId = insertBidNotice()
        val collectionRunId = insertCollectionRun()
        val collectionTargetId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_collection_targets (
                    collection_run_id, bid_notice_id, business_type, direct_request_key
                ) VALUES (?, ?, 'GOODS', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                collectionRunId,
                bidNoticeId,
                "purchase-operator-target:$collectionRunId",
            ) ?: error("마이그레이션 테스트 구매품목 수집 대상을 저장할 수 없습니다.")

        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_purchase_item_manual_collection_requests (
                manual_execution_id, idempotency_key, bid_notice_id, business_type,
                collection_run_id, collection_target_id, requested_by_principal, requested_by_operator_id
            ) VALUES (gen_random_uuid(), ?, ?, 'GOODS', ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "purchase-operator-migration:$collectionRunId",
            bidNoticeId,
            collectionRunId,
            collectionTargetId,
            principal,
            operatorId,
        ) ?: error("마이그레이션 테스트 구매품목 수동 요청을 저장할 수 없습니다.")
    }

    private fun insertCollectionRun(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key, collection_mode, window_start, window_end, status, started_at
            ) VALUES (?, 'MANUAL_REPAIR', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "operator-migration-${System.nanoTime()}",
        ) ?: error("마이그레이션 테스트 Collection Run을 저장할 수 없습니다.")

    private fun requestedByOperatorId(requestId: Long): Long? =
        jdbcTemplate.queryForObject(
            "SELECT requested_by_operator_id FROM bid_notice_base_amount_manual_collection_requests WHERE id = ?",
            Long::class.java,
            requestId,
        )

    private fun purchaseRequestedByOperatorId(requestId: Long): Long? =
        jdbcTemplate.queryForObject(
            "SELECT requested_by_operator_id FROM bid_notice_purchase_item_manual_collection_requests WHERE id = ?",
            Long::class.java,
            requestId,
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String,
        endingAccountId: Long? = null,
    ) {
        val endedAt = if (endingAccountId == null) null else OffsetDateTime.parse("2026-08-07T12:00:00+09:00")
        jdbcTemplate.update(
            """
            INSERT INTO company_memberships (
                account_id, company_id, role, status, joined_at, ended_at, ended_by_account_id
            ) VALUES (?, ?, ?, ?, '2026-08-07T10:00:00+09:00', ?, ?)
            """.trimIndent(),
            accountId,
            companyId,
            role,
            status,
            endedAt,
            endingAccountId,
        )
    }

    private fun tableExists(tableName: String): Boolean =
        jdbcTemplate.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean::class.java, "public.$tableName") == true

    private fun sequenceExists(sequenceName: String): Boolean =
        jdbcTemplate.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean::class.java, "public.$sequenceName") == true

    private fun constraintNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT constraint_name
            FROM information_schema.table_constraints
            WHERE table_schema = 'public' AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private fun columnNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = ?
            """.trimIndent(),
            String::class.java,
            tableName,
        )

    private fun indexNames(tableName: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
            String::class.java,
            tableName,
        )

    private fun foreignKeyTarget(constraintName: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT confrelid::regclass::text FROM pg_constraint WHERE conname = ?",
            String::class.java,
            constraintName,
        )

    private fun migrateTo(version: Int) {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion(version.toString()))
            .load()
            .migrate()
    }

    private fun migrateLatest() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .load()
            .migrate()
    }

    private fun flyway(): Flyway =
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations(MIGRATION_LOCATION)
            .cleanDisabled(false)
            .load()

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"
        private const val MANUAL_REQUEST_TABLE = "bid_notice_base_amount_manual_collection_requests"
        private const val PURCHASE_MANUAL_REQUEST_TABLE = "bid_notice_purchase_item_manual_collection_requests"
        private const val MEMBER_PRECONDITION_MESSAGE =
            "V36 requires members to be empty; account membership restructuring has no backfill path"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
