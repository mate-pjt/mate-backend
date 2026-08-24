package kr.co.mate.mate_api.adapter.out.persistence.companymembership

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

class CompanyPermissionFoundationMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate =
            JdbcTemplate(
                DriverManagerDataSource(
                    server.jdbcUrl,
                    server.username,
                    server.password,
                ),
            )
        SharedPostgresTestServers.migration.resetMigrationDatabase(78)
    }

    @Test
    @DisplayName("V79는 기존 역할과 직급을 permission과 회사별 position으로 손실 없이 펼친다")
    fun migrate_legacyMemberships_backfillsPermissionsAndPositions() {
        val firstCompanyId = insertCompany("9100000001")
        val secondCompanyId = insertCompany("9100000002")
        val deletedCompanyId = insertCompany("9100000003")
        jdbcTemplate.update(
            "UPDATE companies SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
            deletedCompanyId,
        )
        val viewerId = insertMembership(firstCompanyId, "VIEWER", "  사원  ")
        val endedAgentId = insertMembership(firstCompanyId, "AGENT", "사원", status = "LEFT")
        val representativeOneId = insertMembership(firstCompanyId, "ADMIN", "대표자")
        val representativeTwoId = insertMembership(firstCompanyId, "ADMIN", "대표자")
        val unspecifiedAdminId = insertMembership(firstCompanyId, "ADMIN", null)
        val blankViewerId = insertMembership(secondCompanyId, "VIEWER", "   ")
        val managerAdminId = insertMembership(secondCompanyId, "ADMIN", "팀장")

        migrateTo79()

        assertThat(positionNames(firstCompanyId)).containsExactlyInAnyOrder("대표자", "사원", "직급 미지정")
        assertThat(positionNames(secondCompanyId)).containsExactlyInAnyOrder("대표자", "직급 미지정", "팀장")
        assertThat(positionNames(deletedCompanyId)).containsExactly("대표자")
        assertThat(positionType(representativeOneId)).isEqualTo("REPRESENTATIVE")
        assertThat(positionId(representativeOneId)).isEqualTo(positionId(representativeTwoId))
        assertThat(positionName(viewerId)).isEqualTo("사원")
        assertThat(positionId(viewerId)).isEqualTo(positionId(endedAgentId))
        assertThat(positionName(unspecifiedAdminId)).isEqualTo("직급 미지정")
        assertThat(positionName(blankViewerId)).isEqualTo("직급 미지정")
        assertThat(positionName(managerAdminId)).isEqualTo("팀장")

        assertThat(permissionCodes(viewerId)).hasSize(2)
        assertThat(permissionCodes(viewerId))
            .containsExactlyInAnyOrder("COMPANY_INFORMATION_VIEW", "COMPANY_MEMBER_LIST_VIEW")
        assertThat(permissionCodes(endedAgentId)).hasSize(5)
        assertThat(permissionCodes(endedAgentId))
            .contains(
                "COMPANY_INFORMATION_EDIT",
                "COMPANY_INFORMATION_REFRESH_REQUEST",
                "COMPANY_INFORMATION_CHANGE_REVIEW",
            )
        listOf(representativeOneId, representativeTwoId, unspecifiedAdminId, managerAdminId).forEach { membershipId ->
            assertThat(permissionCodes(membershipId)).hasSize(15)
        }
        assertThat(membershipVersion(viewerId)).isEqualTo(1L)
        assertThat(columnNames("company_memberships"))
            .contains("role", "job_title", "department", "position_id", "version")
    }

    @Test
    @DisplayName("V79는 position과 permission의 회사 경계·allowlist·삭제 제약을 DB에서도 고정한다")
    fun migrate_foundation_enforcesDatabaseConstraints() {
        val firstCompanyId = insertCompany("9100000011")
        val secondCompanyId = insertCompany("9100000012")
        val membershipId = insertMembership(secondCompanyId, "VIEWER", "사원")

        migrateTo79()

        val foreignPositionId = insertCustomPosition(firstCompanyId, "팀장")
        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE company_memberships SET position_id = ? WHERE id = ?",
                foreignPositionId,
                membershipId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO company_membership_permissions (membership_id, permission_code, created_at) VALUES (?, 'UNKNOWN', CURRENT_TIMESTAMP)",
                membershipId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO company_membership_permissions (membership_id, permission_code, created_at) VALUES (?, 'COMPANY_INFORMATION_VIEW', CURRENT_TIMESTAMP)",
                membershipId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertCustomPosition(firstCompanyId, "대표자") }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'REPRESENTATIVE', '대표자')",
                firstCompanyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { jdbcTemplate.update("DELETE FROM company_memberships WHERE id = ?", membershipId) }
            .isInstanceOf(DataAccessException::class.java)

        assertThat(indexNames("company_positions"))
            .contains(
                "uq_company_positions_active_name",
                "uq_company_positions_representative",
                "idx_company_positions_active_selection",
            )
        assertThat(indexNames("company_membership_permissions"))
            .contains("idx_company_membership_permissions_code")
    }

    @Test
    @DisplayName("V80은 최소 권한을 insert-only로 수렴시키고 legacy membership column을 제거한다")
    fun migrate_contract_convergesPermissionsWithoutDeletingCustomGrants() {
        val companyId = insertCompany("9100000013")
        val viewerId = insertMembership(companyId, "VIEWER", "사원")
        val adminId = insertMembership(companyId, "ADMIN", "팀장")
        val representativeId = insertMembership(companyId, "ADMIN", "대표자")

        migrateTo79()
        jdbcTemplate.update(
            "INSERT INTO company_membership_permissions (membership_id, permission_code, created_at) " +
                "VALUES (?, 'COMPANY_APPEAL_SUBMIT', CURRENT_TIMESTAMP)",
            viewerId,
        )
        jdbcTemplate.update(
            "DELETE FROM company_membership_permissions " +
                "WHERE membership_id = ? AND permission_code = 'COMPANY_MEMBER_REMOVE'",
            adminId,
        )
        jdbcTemplate.update(
            "DELETE FROM company_membership_permissions " +
                "WHERE membership_id = ? AND permission_code = 'COMPANY_MEMBER_REMOVE'",
            representativeId,
        )
        jdbcTemplate.update("UPDATE company_memberships SET role = 'VIEWER' WHERE id = ?", representativeId)

        migrateTo80()

        assertThat(permissionCodes(viewerId))
            .containsExactlyInAnyOrder(
                "COMPANY_INFORMATION_VIEW",
                "COMPANY_MEMBER_LIST_VIEW",
                "COMPANY_APPEAL_SUBMIT",
            )
        assertThat(permissionCodes(adminId)).hasSize(15).contains("COMPANY_MEMBER_REMOVE")
        assertThat(positionType(representativeId)).isEqualTo("REPRESENTATIVE")
        assertThat(permissionCodes(representativeId)).hasSize(15).contains("COMPANY_MEMBER_REMOVE")
        assertThat(columnNames("company_memberships"))
            .contains("position_id", "version")
            .doesNotContain("role", "job_title", "department")
        assertThat(indexNames("company_memberships"))
            .contains(
                "idx_company_memberships_active_company",
                "idx_company_memberships_active_position",
            ).doesNotContain("idx_company_memberships_company_status_role")
        assertThat(indexColumns("idx_company_memberships_active_company")).containsExactly("company_id", "id")
        assertThat(indexColumns("idx_company_memberships_active_position")).containsExactly("company_id", "position_id")
        assertThat(indexPredicate("idx_company_memberships_active_company"))
            .contains("status", "ACTIVE")
        assertThat(indexPredicate("idx_company_memberships_active_position"))
            .contains("status", "ACTIVE")
        assertThat(constraintNames("company_memberships"))
            .doesNotContain("chk_company_memberships_role")
        assertThat(appliedMigrationCount(79)).isOne()
        assertThat(appliedMigrationCount(80)).isOne()
    }

    @Test
    @DisplayName("V79는 non-ADMIN 대표자 직급을 안전한 원인 메시지로 거부하고 전체 변경을 롤백한다")
    fun migrate_nonAdminRepresentative_failsAndRollsBack() {
        val companyId = insertCompany("9100000021")
        insertMembership(companyId, "VIEWER", "대표자")

        assertThatThrownBy(::migrateTo79)
            .isInstanceOf(FlywayException::class.java)
            .hasStackTraceContaining(NON_ADMIN_REPRESENTATIVE_MESSAGE)

        assertThat(tableExists("company_positions")).isFalse()
        assertThat(columnNames("company_memberships")).doesNotContain("position_id", "version")
        assertThat(appliedMigrationCount(79)).isZero()
    }

    @Test
    @DisplayName("V79는 제어 문자가 포함된 legacy 직급을 원문 없이 거부한다")
    fun migrate_controlCharacterPosition_failsWithoutExposingValue() {
        val companyId = insertCompany("9100000022")
        insertMembership(companyId, "VIEWER", "개발\n팀")

        val exception = runCatching(::migrateTo79).exceptionOrNull()

        assertThat(exception).isInstanceOf(FlywayException::class.java)
        assertThat(exception?.stackTraceToString())
            .contains(CONTROL_CHARACTER_MESSAGE)
            .doesNotContain("개발\n팀")

        assertThat(tableExists("company_positions")).isFalse()
        assertThat(appliedMigrationCount(79)).isZero()
    }

    private fun insertCompany(businessNumber: String): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO companies
                (type, company_name, business_number, representative_name, verification_status)
            VALUES ('CONSTRUCTION', '권한 마이그레이션 회사', ?, '대표자명', 'LEGACY')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            businessNumber,
        ) ?: error("마이그레이션 테스트 회사를 저장할 수 없습니다.")

    private fun insertMembership(
        companyId: Long,
        role: String,
        jobTitle: String?,
        status: String = "ACTIVE",
    ): Long {
        val accountId = insertAccount()
        val ended = status != "ACTIVE"
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO company_memberships (
                account_id, company_id, role, job_title, department, status,
                joined_at, ended_at, ended_by_account_id
            ) VALUES (
                ?, ?, ?, ?, '기존 부서', ?,
                TIMESTAMPTZ '2026-08-01 00:00:00+09',
                CASE WHEN ? THEN TIMESTAMPTZ '2026-08-02 00:00:00+09' ELSE NULL END,
                CASE WHEN ? THEN ? ELSE NULL END
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            accountId,
            companyId,
            role,
            jobTitle,
            status,
            ended,
            ended,
            accountId,
        ) ?: error("마이그레이션 테스트 소속을 저장할 수 없습니다.")
    }

    private fun insertAccount(): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
            Long::class.java,
            "permission-${System.nanoTime()}@example.com",
        ) ?: error("마이그레이션 테스트 계정을 저장할 수 없습니다.")

    private fun insertCustomPosition(
        companyId: Long,
        name: String,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'CUSTOM', ?) RETURNING id",
            Long::class.java,
            companyId,
            name,
        ) ?: error("마이그레이션 테스트 직급을 저장할 수 없습니다.")

    private fun positionNames(companyId: Long): List<String> =
        jdbcTemplate.queryForList(
            "SELECT name FROM company_positions WHERE company_id = ? AND deleted_at IS NULL",
            String::class.java,
            companyId,
        )

    private fun positionId(membershipId: Long): Long =
        jdbcTemplate.queryForObject(
            "SELECT position_id FROM company_memberships WHERE id = ?",
            Long::class.java,
            membershipId,
        ) ?: error("소속 직급 ID가 없습니다.")

    private fun positionName(membershipId: Long): String =
        jdbcTemplate.queryForObject(
            """
            SELECT position.name
            FROM company_memberships membership
            JOIN company_positions position ON position.id = membership.position_id
            WHERE membership.id = ?
            """.trimIndent(),
            String::class.java,
            membershipId,
        ) ?: error("소속 직급 이름이 없습니다.")

    private fun positionType(membershipId: Long): String =
        jdbcTemplate.queryForObject(
            """
            SELECT position.type
            FROM company_memberships membership
            JOIN company_positions position ON position.id = membership.position_id
            WHERE membership.id = ?
            """.trimIndent(),
            String::class.java,
            membershipId,
        ) ?: error("소속 직급 종류가 없습니다.")

    private fun permissionCodes(membershipId: Long): List<String> =
        jdbcTemplate.queryForList(
            "SELECT permission_code FROM company_membership_permissions WHERE membership_id = ?",
            String::class.java,
            membershipId,
        )

    private fun membershipVersion(membershipId: Long): Long =
        jdbcTemplate.queryForObject(
            "SELECT version FROM company_memberships WHERE id = ?",
            Long::class.java,
            membershipId,
        ) ?: error("소속 version이 없습니다.")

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

    private fun indexColumns(indexName: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT pg_get_indexdef(definition.indexrelid, key_position.position, TRUE)
            FROM pg_index definition
            JOIN pg_class index_relation ON index_relation.oid = definition.indexrelid
            CROSS JOIN LATERAL generate_series(1, definition.indnkeyatts) AS key_position(position)
            WHERE index_relation.relname = ?
            ORDER BY key_position.position
            """.trimIndent(),
            String::class.java,
            indexName,
        )

    private fun indexPredicate(indexName: String): String =
        jdbcTemplate.queryForObject(
            """
            SELECT pg_get_expr(definition.indpred, definition.indrelid)
            FROM pg_index definition
            JOIN pg_class index_relation ON index_relation.oid = definition.indexrelid
            WHERE index_relation.relname = ?
            """.trimIndent(),
            String::class.java,
            indexName,
        ) ?: error("인덱스 조건을 찾을 수 없습니다: $indexName")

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

    private fun tableExists(tableName: String): Boolean =
        jdbcTemplate.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean::class.java, "public.$tableName") == true

    private fun appliedMigrationCount(version: Int): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE version = ?",
            Int::class.java,
            version.toString(),
        ) ?: 0

    private fun migrateTo79() {
        Flyway
            .configure()
            .dataSource(server.jdbcUrl, server.username, server.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion("79"))
            .load()
            .migrate()
    }

    private fun migrateTo80() {
        Flyway
            .configure()
            .dataSource(server.jdbcUrl, server.username, server.password)
            .locations(MIGRATION_LOCATION)
            .target(MigrationVersion.fromVersion("80"))
            .load()
            .migrate()
    }

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"
        private const val NON_ADMIN_REPRESENTATIVE_MESSAGE =
            "V79 cannot map non-ADMIN membership with reserved representative position"
        private const val CONTROL_CHARACTER_MESSAGE =
            "V79 cannot map a company position containing control characters"
        val server = SharedPostgresTestServers.migration.container
    }
}
