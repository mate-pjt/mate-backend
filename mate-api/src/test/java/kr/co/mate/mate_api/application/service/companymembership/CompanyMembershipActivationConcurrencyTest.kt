package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptanceUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipRequestErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipActivationConcurrencyTest {
    @Autowired
    private lateinit var requests: CompanyMembershipRequestCommandUseCase

    @Autowired
    private lateinit var decisions: CompanyMembershipRequestDecisionUseCase

    @Autowired
    private lateinit var acceptances: CompanyMembershipInvitationAcceptanceUseCase

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var invitations: CompanyMembershipInvitationPort

    @Autowired
    private lateinit var tokens: CompanyMembershipInvitationTokenPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private lateinit var executor: ExecutorService

    @BeforeEach
    fun setUp() {
        executor = Executors.newFixedThreadPool(2)
        jdbc.execute(
            "TRUNCATE TABLE account_notifications, company_membership_invitation_handoffs, " +
                "company_membership_invitation_mail_deliveries, company_membership_invitation_permissions, " +
                "company_membership_invitations, company_membership_request_applied_permissions, " +
                "company_membership_requests, company_membership_permissions, company_memberships, " +
                "account_social_identities, accounts, company_positions, companies RESTART IDENTITY CASCADE",
        )
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `request approval and invitation acceptance serialize to one active membership`() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val applicantId = insertAccount("activation-applicant@example.com", "신청자")
        val requestCompanyId = insertCompany("신청 회사", "3000000151")
        val invitationCompanyId = insertCompany("초대 회사", "3000000152")
        val reviewerId = insertAccount("activation-reviewer@example.com", "신청 승인자")
        val inviterId = insertAccount("activation-inviter@example.com", "초대 관리자")
        val reviewerPositionId = insertPosition(requestCompanyId, "관리자")
        val inviterPositionId = insertPosition(invitationCompanyId, "관리자")
        val invitedPositionId = insertPosition(invitationCompanyId, "초대 직급")
        val admin = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
        memberships.insert(CompanyMembershipInsertCommand(reviewerId, requestCompanyId, reviewerPositionId, admin, now, now))
        memberships.insert(CompanyMembershipInsertCommand(inviterId, invitationCompanyId, inviterPositionId, admin, now, now))
        insertGoogleIdentity(applicantId, "activation-applicant@example.com", now)

        val request =
            requests.create(
                CreateCompanyMembershipRequestCommand(
                    applicantId,
                    requestCompanyId,
                    false,
                    null,
                    "사원",
                    "신청과 초대 경쟁",
                ),
            )
        val invitation =
            invitations.insert(
                CompanyMembershipInvitationInsertCommand(
                    invitationCompanyId,
                    "activation-applicant@example.com",
                    applicantId,
                    "신청자",
                    inviterId,
                    false,
                    invitedPositionId,
                    null,
                    "동시 초대",
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
                    "a".repeat(64),
                    now.plusDays(7),
                    now,
                ),
            )
        val rawHandoff = "H".repeat(43)
        invitations.insertHandoff(
            CompanyMembershipInvitationHandoffInsertCommand(
                tokens.digestHandoffToken(rawHandoff),
                invitation.id,
                invitation.deliveryVersion,
                now.plusMinutes(15),
                now,
            ),
        )
        val start = CountDownLatch(1)

        val approval =
            CompletableFuture.supplyAsync(
                {
                    start.await()
                    outcome {
                        decisions.approve(
                            ApproveCompanyMembershipRequestCommand(
                                reviewerId,
                                requestCompanyId,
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
                },
                executor,
            )
        val acceptance =
            CompletableFuture.supplyAsync(
                {
                    start.await()
                    outcome {
                        acceptances.accept(
                            AcceptCompanyMembershipInvitationCommand(
                                applicantId,
                                rawHandoff,
                                invitation.version,
                            ),
                        )
                    }
                },
                executor,
            )

        start.countDown()
        val outcomes = listOf(approval.get(20, TimeUnit.SECONDS), acceptance.get(20, TimeUnit.SECONDS))

        assertThat(outcomes.count { it == SUCCESS }).isOne()
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_memberships WHERE account_id = ? AND status = 'ACTIVE'",
                Long::class.java,
                applicantId,
            ),
        ).isOne()
        val requestStatus =
            jdbc.queryForObject(
                "SELECT status FROM company_membership_requests WHERE id = ?",
                String::class.java,
                request.requestId,
            )
        val invitationStatus =
            jdbc.queryForObject(
                "SELECT status FROM company_membership_invitations WHERE id = ?",
                String::class.java,
                invitation.id,
            )
        assertThat(requestStatus to invitationStatus).isIn(
            CompanyMembershipRequestStatus.APPROVED.name to CompanyMembershipInvitationStatus.CANCELED.name,
            CompanyMembershipRequestStatus.CANCELED.name to CompanyMembershipInvitationStatus.ACCEPTED.name,
        )
    }

    @Test
    fun `company lock allows exactly one of two representative requests to be approved`() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val companyId = insertCompany("단일 대표 회사", "3000000153")
        val reviewerId = insertAccount("representative-reviewer@example.com", "승인자")
        val firstApplicantId = insertAccount("first-representative@example.com", "첫 신청자")
        val secondApplicantId = insertAccount("second-representative@example.com", "둘째 신청자")
        val reviewerPositionId = insertPosition(companyId, "관리자")
        insertRepresentativePosition(companyId)
        val admin = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
        memberships.insert(CompanyMembershipInsertCommand(reviewerId, companyId, reviewerPositionId, admin, now, now))
        insertGoogleIdentity(firstApplicantId, "first-representative@example.com", now)
        insertGoogleIdentity(secondApplicantId, "second-representative@example.com", now)
        val firstRequest =
            requests.create(
                CreateCompanyMembershipRequestCommand(
                    firstApplicantId,
                    companyId,
                    true,
                    null,
                    null,
                    "첫 대표 신청",
                ),
            )
        val secondRequest =
            requests.create(
                CreateCompanyMembershipRequestCommand(
                    secondApplicantId,
                    companyId,
                    true,
                    null,
                    null,
                    "둘째 대표 신청",
                ),
            )
        val start = CountDownLatch(1)

        fun approve(
            requestId: Long,
            version: Long,
        ) = CompletableFuture.supplyAsync(
            {
                start.await()
                outcome {
                    decisions.approve(
                        ApproveCompanyMembershipRequestCommand(
                            reviewerId,
                            companyId,
                            requestId,
                            version,
                            true,
                            null,
                            null,
                            null,
                            emptyList(),
                        ),
                    )
                }
            },
            executor,
        )

        val approvals =
            listOf(
                approve(firstRequest.requestId, firstRequest.version),
                approve(secondRequest.requestId, secondRequest.version),
            )
        start.countDown()
        val outcomes = approvals.map { it.get(20, TimeUnit.SECONDS) }

        assertThat(outcomes.count { it == SUCCESS }).isOne()
        assertThat(outcomes.count { it == "REJECTED:${CompanyMembershipRequestErrorCode.REPRESENTATIVE_ALREADY_EXISTS}" }).isOne()
        assertThat(memberships.countActiveRepresentatives(companyId)).isOne()
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_membership_requests WHERE company_id = ? AND status = 'APPROVED'",
                Long::class.java,
                companyId,
            ),
        ).isOne()
    }

    private fun outcome(action: () -> Unit): String =
        try {
            action()
            SUCCESS
        } catch (exception: MateException) {
            "REJECTED:${exception.errorCode}"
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

    private fun insertCompany(
        name: String,
        businessNumber: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', ?, ?, '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
            ),
        )

    private fun insertPosition(
        companyId: Long,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'CUSTOM', ?) RETURNING id",
                Long::class.java,
                companyId,
                name,
            ),
        )

    private fun insertRepresentativePosition(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'REPRESENTATIVE', '대표자') RETURNING id",
                Long::class.java,
                companyId,
            ),
        )

    private fun insertGoogleIdentity(
        accountId: Long,
        email: String,
        now: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id, provider, subject, created_at, last_authenticated_at,
                 last_verified_email, last_verified_email_at, updated_at)
            VALUES (?, 'GOOGLE', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            "mat150-concurrency-$accountId",
            now,
            now,
            email,
            now,
            now,
        )
    }

    private companion object {
        const val SUCCESS = "SUCCESS"
    }
}
