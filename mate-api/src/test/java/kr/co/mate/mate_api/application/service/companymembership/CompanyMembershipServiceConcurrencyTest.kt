package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCreateCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipServiceConcurrencyTest {
    @Autowired
    private lateinit var useCase: CompanyMembershipCommandUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var membershipPort: CompanyMembershipPort

    @BeforeEach
    fun setUp() {
        reset(membershipPort)
        jdbcTemplate.execute("TRUNCATE TABLE company_memberships, accounts, companies RESTART IDENTITY CASCADE")
    }

    @AfterEach
    fun tearDown() {
        reset(membershipPort)
    }

    @Test
    @DisplayName("같은 Account의 동시 create는 정확히 하나만 성공하고 ACTIVE 소속 하나를 남긴다")
    fun create_sameAccountConcurrently_onlyOneSucceeds() {
        val accountId = insertAccount("concurrent-create@example.com")
        val companyIds = listOf(insertCompany("2000000001"), insertCompany("2000000002"))

        val results =
            runConcurrently(
                companyIds.map { companyId ->
                    {
                        useCase.create(
                            CompanyMembershipCreateCommand(
                                accountId = accountId,
                                companyId = companyId,
                                role = CompanyRole.ADMIN,
                                jobTitle = null,
                                department = null,
                            ),
                        )
                    }
                },
            )

        assertThat(results.count { it.isSuccess }).isOne()
        assertSingleError(results, CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
        assertThat(activeMembershipCount(accountId)).isOne()
    }

    @Test
    @DisplayName("ADMIN 두 명의 동시 자기 강등은 하나만 성공하고 다른 하나는 CM006으로 실패한다")
    fun changeRole_twoAdminsDemoteThemselvesConcurrently_preservesLastAdmin() {
        val companyId = insertCompany("2000000003")
        val firstAccountId = insertAccount("first-admin@example.com")
        val secondAccountId = insertAccount("second-admin@example.com")
        val firstMembershipId = insertMembership(firstAccountId, companyId, CompanyRole.ADMIN)
        val secondMembershipId = insertMembership(secondAccountId, companyId, CompanyRole.ADMIN)

        val results =
            runConcurrently(
                listOf(
                    {
                        useCase.changeRole(
                            CompanyMembershipRoleChangeCommand(
                                actorAccountId = firstAccountId,
                                membershipId = firstMembershipId,
                                nextRole = CompanyRole.VIEWER,
                            ),
                        )
                    },
                    {
                        useCase.changeRole(
                            CompanyMembershipRoleChangeCommand(
                                actorAccountId = secondAccountId,
                                membershipId = secondMembershipId,
                                nextRole = CompanyRole.VIEWER,
                            ),
                        )
                    },
                ),
            )

        assertThat(results.count { it.isSuccess }).isOne()
        assertSingleError(results, CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(activeAdminCount(companyId)).isOne()
    }

    @Test
    @DisplayName("ADMIN 두 명의 동시 상호 remove는 하나만 성공하고 ADMIN 한 명을 남긴다")
    fun remove_twoAdminsRemoveEachOtherConcurrently_preservesLastAdmin() {
        val companyId = insertCompany("2000000004")
        val firstAccountId = insertAccount("remove-first@example.com")
        val secondAccountId = insertAccount("remove-second@example.com")
        val firstMembershipId = insertMembership(firstAccountId, companyId, CompanyRole.ADMIN)
        val secondMembershipId = insertMembership(secondAccountId, companyId, CompanyRole.ADMIN)

        val results =
            runConcurrently(
                listOf(
                    { useCase.remove(CompanyMembershipRemoveCommand(firstAccountId, secondMembershipId)) },
                    { useCase.remove(CompanyMembershipRemoveCommand(secondAccountId, firstMembershipId)) },
                ),
            )

        assertThat(results.count { it.isSuccess }).isOne()
        assertThat(results.count { it.isFailure }).isOne()
        assertThat((results.single { it.isFailure }.exceptionOrNull() as MateException).errorCode)
            .isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(activeAdminCount(companyId)).isOne()
    }

    @Test
    @DisplayName("조건부 역할 update가 false면 CM002 예외와 함께 같은 transaction의 선행 변경도 롤백한다")
    fun changeRole_conditionalFalse_rollsBackTransaction() {
        val companyId = insertCompany("2000000005")
        val actorAccountId = insertAccount("rollback-admin@example.com")
        val targetAccountId = insertAccount("rollback-target@example.com")
        insertMembership(actorAccountId, companyId, CompanyRole.ADMIN)
        val targetMembershipId = insertMembership(targetAccountId, companyId, CompanyRole.VIEWER)
        doAnswer {
            jdbcTemplate.update("UPDATE companies SET company_name = '롤백 대상' WHERE id = ?", companyId)
            false
        }.`when`(membershipPort).changeRole(anyPersistenceRoleChangeCommand())

        val exception =
            assertThrows<MateException> {
                useCase.changeRole(
                    CompanyMembershipRoleChangeCommand(
                        actorAccountId = actorAccountId,
                        membershipId = targetMembershipId,
                        nextRole = CompanyRole.AGENT,
                    ),
                )
            }

        assertThat(exception.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        assertThat(companyName(companyId)).isEqualTo("테스트 회사")
        assertThat(membershipRole(targetMembershipId)).isEqualTo(CompanyRole.VIEWER.name)
    }

    private fun runConcurrently(tasks: List<() -> CompanyMembershipResult>): List<Result<CompanyMembershipResult>> {
        val ready = CountDownLatch(tasks.size)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(tasks.size)
        try {
            val futures =
                tasks.map { task ->
                    executor.submit<Result<CompanyMembershipResult>> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        runCatching(task)
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun assertSingleError(
        results: List<Result<CompanyMembershipResult>>,
        expectedErrorCode: CompanyMembershipErrorCode,
    ) {
        val failure = results.single { it.isFailure }.exceptionOrNull()
        assertThat(failure).isInstanceOf(MateException::class.java)
        assertThat((failure as MateException).errorCode).isEqualTo(expectedErrorCode)
    }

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
        ) ?: error("테스트 Company를 저장할 수 없습니다.")

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: CompanyRole,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO company_memberships (account_id, company_id, role, status, joined_at)
            VALUES (?, ?, ?, 'ACTIVE', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            accountId,
            companyId,
            role.name,
            OffsetDateTime.parse("2020-01-01T00:00:00Z"),
        ) ?: error("테스트 CompanyMembership을 저장할 수 없습니다.")

    private fun activeMembershipCount(accountId: Long): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE account_id = ? AND status = 'ACTIVE'",
                Int::class.java,
                accountId,
            ),
        )

    private fun activeAdminCount(companyId: Long): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE company_id = ? AND status = 'ACTIVE' AND role = 'ADMIN'",
                Int::class.java,
                companyId,
            ),
        )

    private fun companyName(companyId: Long): String =
        requireNotNull(
            jdbcTemplate.queryForObject("SELECT company_name FROM companies WHERE id = ?", String::class.java, companyId),
        )

    private fun membershipRole(membershipId: Long): String =
        requireNotNull(
            jdbcTemplate.queryForObject("SELECT role FROM company_memberships WHERE id = ?", String::class.java, membershipId),
        )

    private fun anyPersistenceRoleChangeCommand():
        kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand {
        ArgumentMatchers.any<
            kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand,
        >()
        return kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand(
            membershipId = 1,
            expectedRole = CompanyRole.VIEWER,
            nextRole = CompanyRole.AGENT,
            updatedAt = OffsetDateTime.parse("2026-08-08T10:00:00Z"),
        )
    }
}
