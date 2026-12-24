package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CancelCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptanceUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationManagementUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPreviewUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CreateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.DeclineCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.PreviewCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResendCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.UpdateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.config.AsyncConfig
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.core.task.SyncTaskExecutor
import org.springframework.core.task.support.TaskExecutorAdapter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.convention.TestBean
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipInvitationDecisionRetentionIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var identities: SocialIdentityPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var management: CompanyMembershipInvitationManagementUseCase

    @Autowired private lateinit var preview: CompanyMembershipInvitationPreviewUseCase

    @Autowired private lateinit var acceptance: CompanyMembershipInvitationAcceptanceUseCase

    @MockitoBean private lateinit var mail: CompanyMembershipInvitationMailPort

    /** 초대 직후 발송 기록까지 끝난 상태에서 시작하도록 이 테스트에서만 메일을 호출 스레드에서 보낸다. */
    @TestBean(name = AsyncConfig.COMPANY_MEMBERSHIP_MAIL_TASK_EXECUTOR, methodName = "directMailExecutor")
    private lateinit var mailExecutor: AsyncTaskExecutor
    private val deliveredToken = AtomicReference<String>()
    private lateinit var issuer: CompanyMembershipRecord
    private lateinit var otherAdmin: CompanyMembershipRecord
    private var company = 0L
    private var position = 0L
    private var recipient = 0L

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        doAnswer { invocation ->
            deliveredToken.set(invocation.getArgument<SendCompanyMembershipInvitationMailCommand>(0).rawInvitationToken)
            null
        }.`when`(mail).send(anyMail())
        company =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name,opening_date,verified_at," +
                        "verification_evidence_purged_at,verification_status) " +
                        "VALUES ('CONSTRUCTION','초대 회사','4910000001','대표',DATE '2020-01-01'," +
                        "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'VERIFIED') RETURNING id",
                    Long::class.java,
                ),
            )
        position =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','직원') RETURNING id",
                    Long::class.java,
                    company,
                ),
            )
        issuer = member("issuer@example.com")
        otherAdmin = member("remaining-admin@example.com")
        recipient = account("recipient@example.com")
        val now = OffsetDateTime.now()
        assertThat(
            identities.insertIfAbsent(
                SocialIdentityInsertCommand(
                    recipient,
                    SocialAuthProvider.GOOGLE,
                    SocialSubject.of("synthetic-google-recipient"),
                    now,
                    Email.of("recipient@example.com"),
                    now,
                ),
            ),
        ).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["LEAVE", "DEMOTE"])
    fun accept_validIssueThenIssuerLosesRights_preservesIssuedPermissions(change: String) {
        val issued = issue()
        val token = deliveredToken.get()
        if (change == "LEAVE") {
            mutations.leave(CompanyMembershipLeaveCommand(issuer.accountId, issuer.id, 1L))
            assertThat(memberships.findById(issuer.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
        } else {
            mutations.selfDemote(
                CompanyMembershipSelfDemotionCommand(
                    issuer.accountId,
                    issuer.id,
                    1L,
                    CompanyPermissionPresetRegistry.viewerPermissions.map { it.name },
                ),
            )
            assertThat(memberships.findById(issuer.id)?.permissions?.toSet()).isEqualTo(CompanyPermissionPresetRegistry.viewerPermissions)
        }
        val notificationBaseline = rows("account_notifications")
        val handoff = preview.preview(PreviewCompanyMembershipInvitationCommand(token))
        val result = acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, handoff.rawHandoff, issued.version))
        assertAccepted(issued, result.membershipId)
        assertThat(rows("account_notifications")).isEqualTo(notificationBaseline)
        assertThat(memberships.countActiveAdmins(company)).isGreaterThanOrEqualTo(1)
    }

    @Test
    @DisplayName("네이버로 가입한 회원도 초대 링크와 이메일이 모두 맞을 때만 초대를 수락한다")
    fun accept_naverMember_requiresLinkAndMatchingEmail() {
        jdbc.update("UPDATE account_social_identities SET provider='NAVER' WHERE account_id=?", recipient)
        val issued = issue()
        val handoff = preview.preview(PreviewCompanyMembershipInvitationCommand(deliveredToken.get()))
        changeVerifiedEmail("different@example.com")
        assertError(CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH) {
            acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, handoff.rawHandoff, issued.version))
        }

        changeVerifiedEmail("recipient@example.com")
        assertError(CompanyMembershipInvitationErrorCode.HANDOFF_REQUIRED) {
            acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, "x".repeat(43), issued.version))
        }
        val result = acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, handoff.rawHandoff, issued.version))

        assertAccepted(issued, result.membershipId)
    }

    @Test
    @DisplayName("대상 계정이 정해진 초대는 이메일이 같은 다른 계정이 링크를 열어도 수락·거절할 수 없다")
    fun accept_sameEmailOtherAccount_isRejected() {
        val now = OffsetDateTime.now()
        val sameEmailAccount = account("naver-contact@example.com")
        identities.insertIfAbsent(
            SocialIdentityInsertCommand(
                sameEmailAccount,
                SocialAuthProvider.NAVER,
                SocialSubject.of("synthetic-naver-same-email"),
                now,
                Email.of("recipient@example.com"),
                now,
            ),
        )
        val issued = issue()
        val handoff = preview.preview(PreviewCompanyMembershipInvitationCommand(deliveredToken.get()))

        assertError(CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH) {
            acceptance.accept(AcceptCompanyMembershipInvitationCommand(sameEmailAccount, handoff.rawHandoff, issued.version))
        }
        assertError(CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH) {
            acceptance.decline(DeclineCompanyMembershipInvitationCommand(sameEmailAccount, handoff.rawHandoff, issued.version))
        }
        assertThat(memberships.findActiveByAccountId(sameEmailAccount)).isNull()

        val result = acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, handoff.rawHandoff, issued.version))
        assertAccepted(issued, result.membershipId)
    }

    @ParameterizedTest
    @ValueSource(strings = ["ACTIVE", "LEFT", "REMOVED"])
    fun accept_consumedInvitationNeverRejoinsAfterRecipientExit(change: String) {
        val issued = issue()
        val token = deliveredToken.get()
        // 서로 다른 두 handoff도 하나의 초대만 소비할 수 있어야 한다.
        val first = preview.preview(PreviewCompanyMembershipInvitationCommand(token))
        val second = preview.preview(PreviewCompanyMembershipInvitationCommand(token))
        val accepted = acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, first.rawHandoff, issued.version))
        if (change == "LEFT") mutations.leave(CompanyMembershipLeaveCommand(recipient, accepted.membershipId, 1L))
        if (change == "REMOVED") mutations.remove(CompanyMembershipRemoveCommand(otherAdmin.accountId, accepted.membershipId, 1L))
        val before = snapshot()
        assertError(CompanyMembershipInvitationErrorCode.HANDOFF_REQUIRED) {
            acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, first.rawHandoff, issued.version))
        }
        assertError(CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK) {
            acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, second.rawHandoff, issued.version))
        }
        assertError(CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK) {
            preview.preview(PreviewCompanyMembershipInvitationCommand(token))
        }
        assertThat(snapshot()).isEqualTo(before)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE account_id=?", Int::class.java, recipient),
        ).isEqualTo(1)
        assertThat(memberships.findById(accepted.membershipId)?.status).isEqualTo(CompanyMembershipStatus.valueOf(change))
    }

    @Test
    fun accept_twoConcurrentHandoffs_createExactlyOneMembershipAndPermissionSet() {
        val issued = issue()
        val token = deliveredToken.get()
        val handoffs = (1..2).map { preview.preview(PreviewCompanyMembershipInvitationCommand(token)).rawHandoff }
        val notificationBaseline = rows("account_notifications")
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        val releaseFirst = CountDownLatch(1)
        val firstPid = AtomicInteger()
        val secondPid = AtomicInteger()
        val transaction = TransactionTemplate(transactionManager).apply { timeout = 20 }
        try {
            val first =
                executor.submit<Result<Long>> {
                    runCatching {
                        requireNotNull(
                            transaction.execute {
                                jdbc.execute("SET LOCAL lock_timeout = '15s'")
                                jdbc.execute("SET LOCAL statement_timeout = '20s'")
                                firstPid.set(requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)))
                                jdbc.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", Long::class.java, recipient)
                                barrier.await(10, TimeUnit.SECONDS)
                                check(releaseFirst.await(15, TimeUnit.SECONDS))
                                acceptance
                                    .accept(
                                        AcceptCompanyMembershipInvitationCommand(recipient, handoffs.first(), issued.version),
                                    ).membershipId
                            },
                        )
                    }
                }
            val second =
                executor.submit<Result<Long>> {
                    runCatching {
                        barrier.await(10, TimeUnit.SECONDS)
                        requireNotNull(
                            transaction.execute {
                                jdbc.execute("SET LOCAL lock_timeout = '15s'")
                                jdbc.execute("SET LOCAL statement_timeout = '20s'")
                                secondPid.set(requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)))
                                acceptance
                                    .accept(
                                        AcceptCompanyMembershipInvitationCommand(recipient, handoffs.last(), issued.version),
                                    ).membershipId
                            },
                        )
                    }
                }
            // 첫 수락의 실제 계정 행 잠금에 두 번째 DB 연결이 막힌 것을 확인한 뒤 첫 transaction을 완료한다.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked = secondPid.get() != 0 &&
                    jdbc.queryForObject(
                        "SELECT ? = ANY(pg_blocking_pids(?))",
                        Boolean::class.java,
                        firstPid.get(),
                        secondPid.get(),
                    ) == true
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).describedAs("second acceptance waits on the first account row lock").isTrue()
            releaseFirst.countDown()
            val futures = listOf(first, second)
            val results = futures.map { it.get(30, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            val failure = results.single { it.isFailure }.exceptionOrNull()
            assertThat(failure).isInstanceOf(MateException::class.java)
            assertThat((failure as MateException).errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK)
            assertAccepted(issued, results.single { it.isSuccess }.getOrThrow())
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM company_membership_invitation_handoffs WHERE consumed_at IS NOT NULL",
                    Int::class.java,
                ),
            ).isEqualTo(1)
            assertThat(rows("account_notifications")).isEqualTo(notificationBaseline)
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["UPDATE", "RESEND", "CANCEL", "EMAIL_MISMATCH", "EXPIRED"])
    fun accept_changedOrInvalidInvitation_rejectsBeforeMembershipCreation(change: String) {
        val issued = issue()
        val old = preview.preview(PreviewCompanyMembershipInvitationCommand(deliveredToken.get()))
        when (change) {
            "UPDATE" ->
                management.update(
                    UpdateCompanyMembershipInvitationCommand(
                        otherAdmin.accountId,
                        company,
                        issued.invitationId,
                        issued.version,
                        issued.inviteeDisplayName,
                        false,
                        position,
                        null,
                        CompanyPermissionPreset.VIEWER,
                        emptyList(),
                        "수정한 내용",
                    ),
                )
            "RESEND" ->
                management.resend(
                    ResendCompanyMembershipInvitationCommand(otherAdmin.accountId, company, issued.invitationId, issued.version),
                )
            "CANCEL" ->
                management.cancel(
                    CancelCompanyMembershipInvitationCommand(otherAdmin.accountId, company, issued.invitationId, issued.version),
                )
            "EMAIL_MISMATCH" ->
                jdbc.update(
                    "UPDATE account_social_identities SET last_verified_email='different@example.com' WHERE account_id=?",
                    recipient,
                )
            "EXPIRED" ->
                jdbc.update(
                    "UPDATE company_membership_invitations SET created_at=CURRENT_TIMESTAMP-INTERVAL '8 days', " +
                        "expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                    issued.invitationId,
                )
        }
        val beforeMemberships = rows("company_memberships")
        val beforePermissions = rows("company_membership_permissions")
        val beforeNotifications = rows("account_notifications")
        val error =
            when (change) {
                "UPDATE" -> CompanyMembershipInvitationErrorCode.STALE_INVITATION_VERSION
                "EMAIL_MISMATCH" -> CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH
                else -> CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK
            }
        assertError(error) { acceptance.accept(AcceptCompanyMembershipInvitationCommand(recipient, old.rawHandoff, issued.version)) }
        assertThat(rows("company_memberships")).isEqualTo(beforeMemberships)
        assertThat(rows("company_membership_permissions")).isEqualTo(beforePermissions)
        assertThat(rows("account_notifications")).isEqualTo(beforeNotifications)
        if (change == "EXPIRED") {
            // 만료 기록은 수락 실패와 별도 transaction으로 보존된다.
            assertThat(
                jdbc.queryForObject(
                    "SELECT status FROM company_membership_invitations WHERE id=?",
                    String::class.java,
                    issued.invitationId,
                ),
            ).isEqualTo("EXPIRED")
        }
    }

    private fun anyMail(): SendCompanyMembershipInvitationMailCommand {
        any<SendCompanyMembershipInvitationMailCommand>()
        return SendCompanyMembershipInvitationMailCommand("synthetic@example.com", "테스트 회사", null, null, "synthetic-token")
    }

    private fun issue(): CompanyMembershipInvitationResult {
        val result =
            management.create(
                CreateCompanyMembershipInvitationCommand(
                    issuer.accountId,
                    company,
                    "recipient@example.com",
                    "테스트 수신자",
                    false,
                    position,
                    null,
                    CompanyPermissionPreset.AGENT,
                    emptyList(),
                    "테스트 초대",
                ),
            )
        // 이 테스트의 메일 실행기는 호출 스레드에서 바로 실행한다. 가짜 메일 완료와 실제 delivery 쓰기가 끝난 뒤 기준 행을 읽는다.
        assertThat(deliveredToken.get()).isNotBlank()
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_membership_invitation_mail_deliveries WHERE invitation_id=? AND delivery_version=1",
                String::class.java,
                result.invitationId,
            ),
        ).isEqualTo("SENT")
        assertThat(rows("account_notifications")).hasSize(1)
        return result
    }

    private fun assertAccepted(
        issued: CompanyMembershipInvitationResult,
        membershipId: Long,
    ) {
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE account_id=?", Int::class.java, recipient),
        ).isEqualTo(1)
        val stored = requireNotNull(memberships.findById(membershipId))
        assertThat(stored.accountId).isEqualTo(recipient)
        assertThat(stored.companyId).isEqualTo(company)
        assertThat(stored.positionId).isEqualTo(position)
        assertThat(stored.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(stored.permissions.toSet()).isEqualTo(issued.permissions)
        assertThat(issued.permissions).isEqualTo(CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT).toSet())
        val permissionRows =
            jdbc.queryForList(
                "SELECT permission_code FROM company_membership_permissions WHERE membership_id=?",
                String::class.java,
                membershipId,
            )
        val invitationRows =
            jdbc.queryForList(
                "SELECT permission_code FROM company_membership_invitation_permissions WHERE invitation_id=?",
                String::class.java,
                issued.invitationId,
            )
        assertThat(permissionRows).containsExactlyInAnyOrderElementsOf(invitationRows).doesNotHaveDuplicates()
        val invitation =
            jdbc.queryForMap(
                "SELECT status, applied_membership_id FROM company_membership_invitations WHERE id=?",
                issued.invitationId,
            )
        assertThat(invitation["status"]).isEqualTo("ACCEPTED")
        assertThat(invitation["applied_membership_id"]).isEqualTo(membershipId)
    }

    private fun member(email: String): CompanyMembershipRecord {
        val now = OffsetDateTime.now()
        return memberships.insert(
            CompanyMembershipInsertCommand(
                account(email),
                company,
                position,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                now,
                now,
            ),
        )
    }

    private fun account(email: String): Long =
        requireNotNull(jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email))

    private fun changeVerifiedEmail(email: String) =
        jdbc.update("UPDATE account_social_identities SET last_verified_email=? WHERE account_id=?", email, recipient)

    private fun rows(table: String): List<String> =
        jdbc.queryForList("SELECT row_to_json(t)::text FROM $table t ORDER BY 1", String::class.java)

    private fun snapshot() =
        listOf(
            "company_memberships",
            "company_membership_permissions",
            "company_membership_invitations",
            "company_membership_invitation_permissions",
            "company_membership_invitation_handoffs",
            "company_membership_invitation_mail_deliveries",
            "account_notifications",
        ).associateWith(::rows)

    private fun assertError(
        error: CompanyMembershipInvitationErrorCode,
        action: () -> Unit,
    ) {
        assertThat(assertThrows<MateException> { action() }.errorCode).isEqualTo(error)
    }

    private companion object {
        @JvmStatic
        fun directMailExecutor(): AsyncTaskExecutor = TaskExecutorAdapter(SyncTaskExecutor())
    }
}
