package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.postgresql.util.PSQLException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyMembershipPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE company_memberships, accounts, companies RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("신규 ACTIVE 소속을 정규화해 저장하고 모든 조회 방식으로 복원한다")
    fun insertAndFind_activeMembership_roundTripsAllFields() {
        val accountId = insertAccount("round-trip@example.com")
        val companyId = insertCompany("1000000001")
        val command =
            insertCommand(
                accountId = accountId,
                companyId = companyId,
                role = CompanyRole.ADMIN,
                jobTitle = "  팀장  ",
                department = "  영업팀  ",
            )

        val inserted = port.insert(command)
        val foundByAccount = port.findActiveByAccountId(accountId)
        val foundById = port.findById(inserted.id)
        val locked = TransactionTemplate(transactionManager).execute { port.findByIdForUpdate(inserted.id) }

        assertThat(inserted.id).isPositive()
        assertThat(inserted.accountId).isEqualTo(accountId)
        assertThat(inserted.companyId).isEqualTo(companyId)
        assertThat(inserted.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(inserted.jobTitle).isEqualTo("팀장")
        assertThat(inserted.department).isEqualTo("영업팀")
        assertThat(inserted.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(inserted.joinedAt).isEqualTo(command.joinedAt)
        assertThat(inserted.endedAt).isNull()
        assertThat(inserted.endedByAccountId).isNull()
        assertThat(inserted.createdAt).isEqualTo(command.createdAt)
        assertThat(inserted.updatedAt).isEqualTo(command.createdAt)
        assertThat(foundByAccount).isEqualTo(inserted)
        assertThat(foundById).isEqualTo(inserted)
        assertThat(locked).isEqualTo(inserted)
    }

    @Test
    @DisplayName("종료 이력과 새 ACTIVE 소속은 함께 존재하며 비잠금 ID 조회는 종료 행도 반환한다")
    fun find_historyAndNewActive_returnsExpectedRows() {
        val accountId = insertAccount("history@example.com")
        val endingAccountId = insertAccount("ending@example.com")
        val oldCompanyId = insertCompany("1000000002")
        val newCompanyId = insertCompany("1000000003")
        val endedId = insertRawMembership(accountId, oldCompanyId, "VIEWER", "LEFT", endingAccountId)
        val active = port.insert(insertCommand(accountId, newCompanyId))

        assertThat(port.findById(endedId)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(port.findById(endedId)?.endedByAccountId).isEqualTo(endingAccountId)
        assertThat(port.findActiveByAccountId(accountId)).isEqualTo(active)
        assertThat(port.findById(Long.MAX_VALUE)).isNull()
        assertThat(TransactionTemplate(transactionManager).execute { port.findByIdForUpdate(Long.MAX_VALUE) }).isNull()
    }

    @Test
    @DisplayName("같은 계정의 두 번째 ACTIVE 소속만 전용 기술 예외로 변환하고 PostgreSQL 원인을 보존한다")
    fun insert_duplicateActiveMembership_translatesExactConstraint() {
        val accountId = insertAccount("duplicate@example.com")
        port.insert(insertCommand(accountId, insertCompany("1000000004")))

        assertThatThrownBy { port.insert(insertCommand(accountId, insertCompany("1000000005"))) }
            .isInstanceOfSatisfying(ActiveCompanyMembershipConflictException::class.java) { exception ->
                assertThat(exception.accountId).isEqualTo(accountId)
                assertThat(exception.cause).isInstanceOf(DataIntegrityViolationException::class.java)
                assertThat(postgresConstraintName(exception)).isEqualTo(ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT)
            }
    }

    @Test
    @DisplayName("FK와 CHECK 위반은 활성 소속 충돌로 오인하지 않는다")
    fun databaseConstraintViolations_remainDataIntegrityViolation() {
        val accountId = insertAccount("constraints@example.com")
        val companyId = insertCompany("1000000006")

        assertThatThrownBy { port.insert(insertCommand(accountId, Long.MAX_VALUE)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .isNotInstanceOf(ActiveCompanyMembershipConflictException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO company_memberships
                    (account_id, company_id, role, status, joined_at, ended_at, ended_by_account_id)
                VALUES (?, ?, 'VIEWER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)
                """.trimIndent(),
                accountId,
                companyId,
                accountId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("회사 잠금은 미삭제 회사만 인정하고 실제 트랜잭션 종료까지 다른 잠금을 막는다")
    fun lockCompany_activeCompany_holdsDatabaseRowLock() {
        val companyId = insertCompany("1000000007")
        val executor = Executors.newFixedThreadPool(2)
        val holderLocked = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        val contenderStarted = CountDownLatch(1)
        val holder =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    check(port.lockCompany(companyId))
                    holderLocked.countDown()
                    check(releaseHolder.await(10, TimeUnit.SECONDS))
                }
            }
        val contender =
            executor.submit<Boolean> {
                check(holderLocked.await(10, TimeUnit.SECONDS))
                TransactionTemplate(transactionManager).execute {
                    contenderStarted.countDown()
                    port.lockCompany(companyId)
                } ?: false
            }

        try {
            assertThat(holderLocked.await(10, TimeUnit.SECONDS)).isTrue()
            assertThat(contenderStarted.await(10, TimeUnit.SECONDS)).isTrue()
            assertThatThrownBy { contender.get(300, TimeUnit.MILLISECONDS) }
                .isInstanceOf(TimeoutException::class.java)

            releaseHolder.countDown()
            holder.get(10, TimeUnit.SECONDS)
            assertThat(contender.get(10, TimeUnit.SECONDS)).isTrue()
        } finally {
            releaseHolder.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        jdbcTemplate.update("UPDATE companies SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", companyId)
        assertThat(TransactionTemplate(transactionManager).execute { port.lockCompany(companyId) }).isFalse()
        assertThat(TransactionTemplate(transactionManager).execute { port.lockCompany(Long.MAX_VALUE) }).isFalse()
    }

    @Test
    @DisplayName("findByIdForUpdate의 소속 행 잠금은 트랜잭션 종료까지 역할 변경을 막는다")
    fun findByIdForUpdate_activeMembership_blocksRoleChangeUntilCommit() {
        val membership = insertMembership("membership-lock@example.com", "1000000016", CompanyRole.AGENT)
        val updatedAt = membership.updatedAt.plusHours(1)
        val executor = Executors.newFixedThreadPool(2)
        val holderLocked = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        val contenderStarted = CountDownLatch(1)
        val holder =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    check(port.findByIdForUpdate(membership.id) == membership)
                    holderLocked.countDown()
                    check(releaseHolder.await(10, TimeUnit.SECONDS))
                }
            }
        val contender =
            executor.submit<Boolean> {
                check(holderLocked.await(10, TimeUnit.SECONDS))
                TransactionTemplate(transactionManager).execute {
                    contenderStarted.countDown()
                    port.changeRole(
                        CompanyMembershipRoleChangeCommand(
                            membershipId = membership.id,
                            expectedRole = CompanyRole.AGENT,
                            nextRole = CompanyRole.ADMIN,
                            updatedAt = updatedAt,
                        ),
                    )
                } ?: false
            }

        try {
            assertThat(holderLocked.await(10, TimeUnit.SECONDS)).isTrue()
            assertThat(contenderStarted.await(10, TimeUnit.SECONDS)).isTrue()
            assertThatThrownBy { contender.get(300, TimeUnit.MILLISECONDS) }
                .isInstanceOf(TimeoutException::class.java)

            releaseHolder.countDown()
            holder.get(10, TimeUnit.SECONDS)
            assertThat(contender.get(10, TimeUnit.SECONDS)).isTrue()
        } finally {
            releaseHolder.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(port.findById(membership.id)?.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(port.findById(membership.id)?.updatedAt).isEqualTo(updatedAt)
    }

    @Test
    @DisplayName("활성 관리자 수는 같은 회사의 ACTIVE ADMIN만 센다")
    fun countActiveAdmins_filtersCompanyStatusAndRole() {
        val companyId = insertCompany("1000000008")
        val otherCompanyId = insertCompany("1000000009")
        val adminId = insertAccount("admin@example.com")
        val viewerId = insertAccount("viewer@example.com")
        val endedAdminId = insertAccount("ended-admin@example.com")
        val otherAdminId = insertAccount("other-admin@example.com")
        insertRawMembership(adminId, companyId, "ADMIN", "ACTIVE")
        insertRawMembership(viewerId, companyId, "VIEWER", "ACTIVE")
        insertRawMembership(endedAdminId, companyId, "ADMIN", "REMOVED", adminId)
        insertRawMembership(otherAdminId, otherCompanyId, "ADMIN", "ACTIVE")

        assertThat(port.countActiveAdmins(companyId)).isOne()
        assertThat(port.countActiveAdmins(otherCompanyId)).isOne()
    }

    @Test
    @DisplayName("역할 변경은 ACTIVE와 expected 역할이 맞을 때만 한 행을 갱신한다")
    fun changeRole_conditionalUpdate_returnsAffectedResult() {
        val membership = insertMembership("role-change@example.com", "1000000010", CompanyRole.AGENT)
        val updatedAt = membership.updatedAt.plusHours(1)

        assertThat(
            port.changeRole(
                CompanyMembershipRoleChangeCommand(membership.id, CompanyRole.AGENT, CompanyRole.ADMIN, updatedAt),
            ),
        ).isTrue()
        assertThat(port.findById(membership.id)?.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(port.findById(membership.id)?.updatedAt).isEqualTo(updatedAt)
        assertThat(
            port.changeRole(
                CompanyMembershipRoleChangeCommand(
                    membership.id,
                    CompanyRole.AGENT,
                    CompanyRole.VIEWER,
                    updatedAt.plusHours(1),
                ),
            ),
        ).isFalse()
        assertThat(
            port.changeRole(
                CompanyMembershipRoleChangeCommand(
                    membership.id,
                    CompanyRole.ADMIN,
                    CompanyRole.ADMIN,
                    updatedAt.plusHours(2),
                ),
            ),
        ).isFalse()
        assertThat(port.findById(membership.id)?.updatedAt).isEqualTo(updatedAt)
    }

    @Test
    @DisplayName("종료는 ACTIVE와 joinedAt이 맞을 때만 종료 필드와 updatedAt을 갱신한다")
    fun end_conditionalUpdate_returnsAffectedResult() {
        val membership = insertMembership("end@example.com", "1000000011")
        val endingAccountId = insertAccount("end-actor@example.com")
        val endedAt = membership.joinedAt.plusDays(1)
        val updatedAt = endedAt.plusMinutes(1)

        assertThat(
            port.end(
                CompanyMembershipEndCommand(
                    membershipId = membership.id,
                    joinedAt = membership.joinedAt,
                    targetStatus = CompanyMembershipStatus.REMOVED,
                    endedAt = endedAt,
                    endedByAccountId = endingAccountId,
                    updatedAt = updatedAt,
                ),
            ),
        ).isTrue()
        val ended = port.findById(membership.id)
        assertThat(ended?.status).isEqualTo(CompanyMembershipStatus.REMOVED)
        assertThat(ended?.endedAt).isEqualTo(endedAt)
        assertThat(ended?.endedByAccountId).isEqualTo(endingAccountId)
        assertThat(ended?.updatedAt).isEqualTo(updatedAt)

        assertThat(
            port.end(
                CompanyMembershipEndCommand(
                    membershipId = membership.id,
                    joinedAt = membership.joinedAt,
                    targetStatus = CompanyMembershipStatus.LEFT,
                    endedAt = endedAt.plusDays(1),
                    endedByAccountId = endingAccountId,
                    updatedAt = updatedAt.plusDays(1),
                ),
            ),
        ).isFalse()
        assertThat(port.findById(membership.id)).isEqualTo(ended)
    }

    @Test
    @DisplayName("모든 command의 잘못된 입력은 SQL 실행 전에 도메인 오류로 거부한다")
    fun commands_invalidInput_failBeforeSql() {
        val accountId = insertAccount("validation@example.com")
        val companyId = insertCompany("1000000012")
        val membership = port.insert(insertCommand(accountId, companyId))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            port.insert(insertCommand(accountId, companyId, jobTitle = "   "))
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { port.findById(0L) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { port.findByIdForUpdate(0L) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { port.findActiveByAccountId(0L) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { port.lockCompany(0L) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { port.countActiveAdmins(0L) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            port.changeRole(
                CompanyMembershipRoleChangeCommand(0L, CompanyRole.VIEWER, CompanyRole.ADMIN, membership.updatedAt),
            )
        }
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            port.end(
                CompanyMembershipEndCommand(
                    membership.id,
                    membership.joinedAt,
                    CompanyMembershipStatus.ACTIVE,
                    membership.joinedAt.plusDays(1),
                    accountId,
                    membership.updatedAt.plusDays(1),
                ),
            )
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            port.end(
                CompanyMembershipEndCommand(
                    membership.id,
                    membership.joinedAt,
                    CompanyMembershipStatus.LEFT,
                    membership.joinedAt.minusNanos(1),
                    accountId,
                    membership.updatedAt.plusDays(1),
                ),
            )
        }
        assertThat(port.findById(membership.id)).isEqualTo(membership)
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM company_memberships", Int::class.java)).isOne()
    }

    @Test
    @DisplayName("DB의 잘못된 enum과 생명주기는 모두 내부 서버 오류로 변환하고 제약 변경은 롤백한다")
    fun find_corruptedDatabaseRows_wrapsAllInvariantFailuresAndRestoresConstraints() {
        val membership = insertMembership("corruption@example.com", "1000000013")

        assertCorruptionBecomesInternalError(
            membership.id,
            "chk_company_memberships_role",
            "UPDATE company_memberships SET role = 'OWNER' WHERE id = ?",
        )
        assertCorruptionBecomesInternalError(
            membership.id,
            "chk_company_memberships_lifecycle",
            "UPDATE company_memberships SET status = 'LEFT', ended_at = NULL, ended_by_account_id = NULL WHERE id = ?",
        )

        assertThat(constraintExists("chk_company_memberships_role")).isTrue()
        assertThat(constraintExists("chk_company_memberships_lifecycle")).isTrue()
        assertThat(port.findById(membership.id)).isEqualTo(membership)
    }

    @Test
    @DisplayName("동시에 같은 계정의 ACTIVE 소속을 만들면 정확히 하나만 저장된다")
    fun insert_concurrentActiveMembership_exactlyOneSucceeds() {
        val accountId = insertAccount("concurrent@example.com")
        val companyIds = listOf(insertCompany("1000000014"), insertCompany("1000000015"))
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                companyIds.map { companyId ->
                    executor.submit<Throwable?> {
                        try {
                            TransactionTemplate(transactionManager).executeWithoutResult {
                                ready.countDown()
                                check(start.await(10, TimeUnit.SECONDS))
                                port.insert(insertCommand(accountId, companyId))
                            }
                            null
                        } catch (throwable: Throwable) {
                            throwable
                        }
                    }
                }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results.count { it == null }).isOne()
            assertThat(results.count { it is ActiveCompanyMembershipConflictException }).isOne()
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM company_memberships", Int::class.java)).isOne()
            assertThat(port.findActiveByAccountId(accountId)).isNotNull()
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun insertMembership(
        email: String,
        businessNumber: String,
        role: CompanyRole = CompanyRole.VIEWER,
    ) = port.insert(insertCommand(insertAccount(email), insertCompany(businessNumber), role))

    private fun insertCommand(
        accountId: Long,
        companyId: Long,
        role: CompanyRole = CompanyRole.VIEWER,
        jobTitle: String? = null,
        department: String? = null,
        joinedAt: OffsetDateTime = JOINED_AT,
        createdAt: OffsetDateTime = CREATED_AT,
    ): CompanyMembershipInsertCommand =
        CompanyMembershipInsertCommand(
            accountId = accountId,
            companyId = companyId,
            role = role,
            jobTitle = jobTitle,
            department = department,
            joinedAt = joinedAt,
            createdAt = createdAt,
        )

    private fun insertAccount(email: String): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded-hash', 'ACTIVE') RETURNING id",
            Long::class.java,
            email,
        ) ?: error("테스트 Account를 저장할 수 없습니다.")

    private fun insertCompany(businessNumber: String): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO companies
                (type, company_name, business_number, representative_name, verification_status)
            VALUES ('CONSTRUCTION', '테스트 회사', ?, '대표자', 'LEGACY')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            businessNumber,
        ) ?: error("테스트 회사를 저장할 수 없습니다.")

    private fun insertRawMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String,
        endedByAccountId: Long? = null,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO company_memberships
                (account_id, company_id, role, status, joined_at, ended_at, ended_by_account_id)
            VALUES (?, ?, ?, ?, ?,
                CASE WHEN ? = 'ACTIVE' THEN NULL ELSE ? END,
                ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            accountId,
            companyId,
            role,
            status,
            JOINED_AT,
            status,
            JOINED_AT.plusDays(1),
            endedByAccountId,
        ) ?: error("테스트 CompanyMembership을 저장할 수 없습니다.")

    private fun assertCorruptionBecomesInternalError(
        membershipId: Long,
        constraintName: String,
        updateSql: String,
    ) {
        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            jdbcTemplate.execute("ALTER TABLE company_memberships DROP CONSTRAINT $constraintName")
            jdbcTemplate.update(updateSql, membershipId)

            assertThatThrownBy { port.findById(membershipId) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                    assertThat(exception.cause).isNotNull()
                }
            status.setRollbackOnly()
        }
    }

    private fun constraintExists(constraintName: String): Boolean =
        jdbcTemplate.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = ?)",
            Boolean::class.java,
            constraintName,
        ) ?: false

    private fun postgresConstraintName(throwable: Throwable): String? {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is PSQLException) {
                return current.serverErrorMessage?.constraint
            }
            current = current.cause
        }
        return null
    }

    private fun assertError(
        expectedErrorCode: Any,
        block: () -> Unit,
    ) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(expectedErrorCode)
            }
    }

    companion object {
        private val JOINED_AT = OffsetDateTime.parse("2026-08-08T09:00:00+09:00")
        private val CREATED_AT = OffsetDateTime.parse("2026-08-08T10:00:00+09:00")
        private const val ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT = "uq_company_memberships_active_account"
    }
}
