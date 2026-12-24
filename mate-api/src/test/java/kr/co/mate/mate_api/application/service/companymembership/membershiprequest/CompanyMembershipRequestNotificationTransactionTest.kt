package kr.co.mate.mate_api.application.service.companymembership.membershiprequest

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipRequestNotificationTransactionTest {
    @Autowired
    private lateinit var service: CompanyMembershipRequestCommandUseCase

    @Autowired
    private lateinit var decisions: CompanyMembershipRequestDecisionUseCase

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @MockitoBean
    private lateinit var notifications: AccountNotificationPort

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE account_notifications, company_membership_requests, company_membership_permissions, " +
                "company_memberships, account_social_identities, accounts, company_positions, companies " +
                "RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `notification append failure rolls back the membership request created in the same transaction`() {
        val accountId = insertAccount("requester@example.com", "신청자")
        val companyId = insertCompany()
        val reviewerId = insertAccount("reviewer@example.com", "승인자")
        val positionId = insertPosition(companyId)
        memberships.insert(
            CompanyMembershipInsertCommand(
                reviewerId,
                companyId,
                positionId,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                NOW,
                NOW,
            ),
        )
        insertGoogleIdentity(accountId)
        doAnswer {
            check(it.getArgument<AccountNotificationInsertCommand>(0).accountIds == setOf(reviewerId))
            throw IllegalStateException("notification append failed")
        }.`when`(notifications)
            .insert(anyNotificationInsert())

        assertThrows<IllegalStateException> {
            service.create(
                CreateCompanyMembershipRequestCommand(
                    accountId,
                    companyId,
                    false,
                    null,
                    "사원",
                    "소속 신청",
                ),
            )
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM company_membership_requests", Long::class.java)).isZero()
    }

    @Test
    fun `approval notification failure rolls membership and request decision back together`() {
        val applicantId = insertAccount("approval-applicant@example.com", "신청자")
        val companyId = insertCompany()
        val reviewerId = insertAccount("approval-reviewer@example.com", "승인자")
        val reviewerPositionId = insertPosition(companyId)
        memberships.insert(
            CompanyMembershipInsertCommand(
                reviewerId,
                companyId,
                reviewerPositionId,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                NOW,
                NOW,
            ),
        )
        insertGoogleIdentity(applicantId, "approval-applicant@example.com", "mat150-approval-applicant")
        val request =
            service.create(
                CreateCompanyMembershipRequestCommand(
                    applicantId,
                    companyId,
                    false,
                    null,
                    "사원",
                    "승인 요청",
                ),
            )
        doAnswer {
            val command = it.getArgument<AccountNotificationInsertCommand>(0)
            if (command.type == AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED) {
                throw IllegalStateException("approval notification append failed")
            }
            null
        }.`when`(notifications)
            .insert(anyNotificationInsert())

        assertThrows<IllegalStateException> {
            decisions.approve(
                ApproveCompanyMembershipRequestCommand(
                    reviewerId,
                    companyId,
                    request.requestId,
                    request.version,
                    false,
                    null,
                    "사원",
                    CompanyPermissionPreset.VIEWER,
                    emptyList(),
                ),
            )
        }

        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE account_id = ? AND status = 'ACTIVE'",
                Long::class.java,
                applicantId,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_membership_requests WHERE id = ?",
                String::class.java,
                request.requestId,
            ),
        ).isEqualTo(CompanyMembershipRequestStatus.PENDING.name)
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_positions WHERE company_id = ? AND name = '사원' AND deleted_at IS NULL",
                Long::class.java,
                companyId,
            ),
        ).isZero()
    }

    @Test
    @DisplayName("네이버로 가입한 회원도 소속을 신청하고 승인받아 구성원이 된다")
    fun naverMember_requestsAndJoinsCompany() {
        val applicantId = insertAccount("contact@example.com", "네이버 신청자")
        val companyId = insertCompany()
        val reviewerId = insertAccount("naver-reviewer@example.com", "승인자")
        memberships.insert(
            CompanyMembershipInsertCommand(
                reviewerId,
                companyId,
                insertPosition(companyId),
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                NOW,
                NOW,
            ),
        )
        insertIdentity("NAVER", applicantId, "naver-applicant@example.com", "naver-applicant")

        val request =
            service.create(CreateCompanyMembershipRequestCommand(applicantId, companyId, false, null, "사원", "소속 신청"))
        val approved =
            decisions.approve(
                ApproveCompanyMembershipRequestCommand(
                    reviewerId,
                    companyId,
                    request.requestId,
                    request.version,
                    false,
                    null,
                    "사원",
                    CompanyPermissionPreset.VIEWER,
                    emptyList(),
                ),
            )

        assertThat(approved.googleVerifiedEmail?.value).isEqualTo("naver-applicant@example.com")
        assertThat(memberships.findActiveByAccountId(applicantId)?.companyId).isEqualTo(companyId)
    }

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, name, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '알림 원자성 회사', '3000000150', '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertPosition(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'CUSTOM', '관리자') RETURNING id",
                Long::class.java,
                companyId,
            ),
        )

    private fun insertGoogleIdentity(
        accountId: Long,
        email: String = "requester@example.com",
        subject: String = "mat150-requester",
    ) = insertIdentity("GOOGLE", accountId, email, subject)

    private fun insertIdentity(
        provider: String,
        accountId: Long,
        email: String,
        subject: String,
    ) {
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id, provider, subject, created_at, last_authenticated_at,
                 last_verified_email, last_verified_email_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            provider,
            subject,
            NOW,
            NOW,
            email,
            NOW,
            NOW,
        )
    }

    private fun anyNotificationInsert(): AccountNotificationInsertCommand {
        any<AccountNotificationInsertCommand>()
        return AccountNotificationInsertCommand(
            emptySet(),
            AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
            1L,
            NOW,
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
