package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeletedCompanyPositionResult
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyPositionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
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
    private lateinit var deletePosition: DeleteCompanyPositionUseCase

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE company_membership_permissions, company_memberships, company_positions, accounts, companies " +
                "RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `company lock allows only one of two concurrent admin self-demotions`() {
        val companyId = insertCompany()
        insertPosition(companyId, CompanyPositionType.REPRESENTATIVE, "대표자")
        val positionId = insertPosition(companyId, CompanyPositionType.CUSTOM, "사원")
        val firstAccount = insertAccount("first-admin@example.com")
        val secondAccount = insertAccount("second-admin@example.com")
        val first = memberships.insert(command(firstAccount, companyId, positionId))
        val second = memberships.insert(command(secondAccount, companyId, positionId))
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(first, second).map { membership ->
                    executor.submit<Any> {
                        start.await()
                        try {
                            useCase.selfDemote(
                                CompanyMembershipSelfDemotionCommand(
                                    membership.accountId,
                                    membership.id,
                                    membership.version,
                                    CompanyPermissionPresetRegistry.viewerPermissions.map { it.name },
                                ),
                            )
                        } catch (exception: MateException) {
                            exception.errorCode
                        }
                    }
                }
            start.countDown()
            val outcomes = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(outcomes.count { it == CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED }).isEqualTo(1)
            val success = outcomes.single { it is CompanyMembershipResult } as CompanyMembershipResult
            assertThat(success.permissions).containsExactlyInAnyOrderElementsOf(
                CompanyPermissionPresetRegistry.viewerPermissions,
            )
            assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `company lock allows only one of two concurrent admins to leave`() {
        val companyId = insertCompany("1000000021")
        insertPosition(companyId, CompanyPositionType.REPRESENTATIVE, "대표자")
        val positionId = insertPosition(companyId, CompanyPositionType.CUSTOM, "사원")
        val first = memberships.insert(command(insertAccount("leave-first@example.com"), companyId, positionId))
        val second = memberships.insert(command(insertAccount("leave-second@example.com"), companyId, positionId))
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(first, second).map { membership ->
                    executor.submit<Any> {
                        start.await()
                        try {
                            useCase.leave(
                                CompanyMembershipLeaveCommand(
                                    membership.accountId,
                                    membership.id,
                                    membership.version,
                                ),
                            )
                        } catch (exception: MateException) {
                            exception.errorCode
                        }
                    }
                }
            start.countDown()
            val outcomes = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(outcomes.count { it == CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED }).isEqualTo(1)
            val success = outcomes.single { it is CompanyMembershipResult } as CompanyMembershipResult
            assertThat(success.status).isEqualTo(CompanyMembershipStatus.LEFT)
            assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `position assignment and deletion serialize without leaving an active membership on a deleted position`() {
        val companyId = insertCompany("1000000022")
        insertPosition(companyId, CompanyPositionType.REPRESENTATIVE, "대표자")
        val originalPositionId = insertPosition(companyId, CompanyPositionType.CUSTOM, "사원")
        val nextPositionId = insertPosition(companyId, CompanyPositionType.CUSTOM, "대리")
        val actorAccountId = insertAccount("position-admin@example.com")
        memberships.insert(command(actorAccountId, companyId, originalPositionId))
        val target =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    insertAccount("position-target@example.com"),
                    companyId,
                    originalPositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            )
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val assign =
                executor.submit<Any> {
                    start.await()
                    try {
                        useCase.changePosition(
                            CompanyMembershipPositionChangeCommand(
                                actorAccountId,
                                target.id,
                                target.version,
                                nextPositionId,
                            ),
                        )
                    } catch (exception: MateException) {
                        exception.errorCode
                    }
                }
            val delete =
                executor.submit<Any> {
                    start.await()
                    try {
                        deletePosition.delete(
                            DeleteCompanyPositionCommand(actorAccountId, companyId, nextPositionId, 1L),
                        )
                    } catch (exception: MateException) {
                        exception.errorCode
                    }
                }
            start.countDown()
            val outcomes = listOf(assign.get(20, TimeUnit.SECONDS), delete.get(20, TimeUnit.SECONDS))

            val assignmentWon =
                outcomes.any { it is CompanyMembershipResult } &&
                    outcomes.contains(CompanyPositionErrorCode.POSITION_IN_USE)
            val deletionWon =
                outcomes.any { it is DeletedCompanyPositionResult } &&
                    outcomes.contains(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
            assertThat(assignmentWon || deletionWon).isTrue()
            assertThat(
                jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM company_memberships membership
                    JOIN company_positions position ON position.id = membership.position_id
                    WHERE membership.status = 'ACTIVE' AND position.deleted_at IS NOT NULL
                    """.trimIndent(),
                    Int::class.java,
                ),
            ).isZero()
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    private fun command(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ) = CompanyMembershipInsertCommand(
        accountId,
        companyId,
        positionId,
        CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
        NOW,
        NOW,
    )

    private fun insertAccount(email: String): Long =
        jdbc.queryForObject(
            "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
            Long::class.java,
            email,
        ) ?: error("account")

    private fun insertCompany(businessNumber: String = "1000000020"): Long =
        jdbc.queryForObject(
            """
            INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
            VALUES ('CONSTRUCTION', '동시성 회사', ?, '대표자', 'LEGACY') RETURNING id
            """.trimIndent(),
            Long::class.java,
            businessNumber,
        ) ?: error("company")

    private fun insertPosition(
        companyId: Long,
        type: CompanyPositionType,
        name: String,
    ): Long =
        jdbc.queryForObject(
            "INSERT INTO company_positions (company_id, type, name) VALUES (?, ?, ?) RETURNING id",
            Long::class.java,
            companyId,
            type.name,
            name,
        ) ?: error("position")

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T00:00:00Z")
    }
}
