package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CancelCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CreateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResendCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.UpdateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationResendCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.GeneratedCompanyMembershipInvitationToken
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.companymembership.CompanyMembershipActorLoader
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationCancelCommand as InvitationCancelWriteCommand

class CompanyMembershipInvitationManagementServicesTest {
    private val authorization = mock(CompanyAuthorizationUseCase::class.java)
    private val actors = mock(CompanyMembershipActorLoader::class.java)
    private val accounts = mock(AccountPort::class.java)
    private val identities = mock(SocialIdentityPort::class.java)
    private val membershipQueries = mock(CompanyMembershipQueryPort::class.java)
    private val membershipTransactions = mock(CompanyMembershipTransactionPort::class.java)
    private val positions = mock(CompanyPositionPort::class.java)
    private val requests = mock(CompanyMembershipRequestPort::class.java)
    private val invitations = mock(CompanyMembershipInvitationPort::class.java)
    private val tokens = mock(CompanyMembershipInvitationTokenPort::class.java)
    private val expiry = mock(CompanyMembershipInvitationExpiryService::class.java)
    private val notifications = mock(AccountNotificationPort::class.java)
    private val events = mock(ApplicationEventPublisher::class.java)
    private lateinit var service: CompanyMembershipInvitationManagementService

    @BeforeEach
    fun setUp() {
        service =
            CompanyMembershipInvitationManagementService(
                authorization,
                actors,
                accounts,
                identities,
                membershipQueries,
                membershipTransactions,
                positions,
                requests,
                invitations,
                tokens,
                expiry,
                notifications,
                events,
                CLOCK,
            )
    }

    @Test
    fun `resend revives an effectively expired stored pending invitation without terminal expiry`() {
        val expired = invitation(expiresAt = NOW.minusMinutes(1))
        val renewed = expired.copy(version = 2L, deliveryVersion = 2L, expiresAt = NOW.plusDays(7), updatedAt = NOW)
        var capturedResend: CompanyMembershipInvitationResendCommand? = null
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        `when`(invitations.findById(INVITATION_ID)).thenReturn(expired, renewed, renewed)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(expired)
        `when`(tokens.generateInvitationToken()).thenReturn(GeneratedCompanyMembershipInvitationToken("raw-token", "a".repeat(64)))
        `when`(invitations.resend(anyValue())).thenAnswer {
            capturedResend = it.getArgument(0)
            true
        }

        val result = service.resend(ResendCompanyMembershipInvitationCommand(ACTOR_ID, COMPANY_ID, INVITATION_ID, 1L))

        assertThat(result.status).isEqualTo(CompanyMembershipInvitationStatus.PENDING)
        assertThat(result.version).isEqualTo(2L)
        verify(expiry, never()).expireById(INVITATION_ID)
        assertThat(requireNotNull(capturedResend).expiresAt).isEqualTo(NOW.plusDays(7))
        assertThat(requireNotNull(capturedResend).tokenDigest).isEqualTo("a".repeat(64))
    }

    @Test
    fun `cancel locks the company and records the current inviter as the cancel actor`() {
        val current = invitation()
        val canceled =
            current.copy(
                status = CompanyMembershipInvitationStatus.CANCELED,
                version = 2L,
                updatedAt = NOW,
                completedAt = NOW,
            )
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        `when`(invitations.findById(INVITATION_ID)).thenReturn(current, canceled)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(current)
        `when`(invitations.cancel(anyValue())).thenReturn(true)

        val result =
            service.cancel(
                CancelCompanyMembershipInvitationCommand(
                    ACTOR_ID,
                    COMPANY_ID,
                    INVITATION_ID,
                    1L,
                ),
            )

        assertThat(result.status).isEqualTo(CompanyMembershipInvitationStatus.CANCELED)
        assertThat(result.version).isEqualTo(2L)
        verify(membershipTransactions).lockCompany(COMPANY_ID)
        verify(invitations).cancel(
            InvitationCancelWriteCommand(
                INVITATION_ID,
                1L,
                ACTOR_ID,
                NOW,
            ),
        )
    }

    @Test
    fun `changing between normal and representative invitation requires full admin`() {
        val current = invitation()
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findById(INVITATION_ID)).thenReturn(current)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(current)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(
            actor(
                CompanyPermissionSet.of(
                    viewer().toSet() +
                        setOf(
                            CompanyPermission.COMPANY_MEMBER_INVITE,
                            CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT,
                        ),
                ),
            ),
        )

        val error =
            assertThrows<MateException> {
                service.update(
                    UpdateCompanyMembershipInvitationCommand(
                        ACTOR_ID,
                        COMPANY_ID,
                        INVITATION_ID,
                        1L,
                        "초대자",
                        true,
                        null,
                        null,
                        null,
                        emptyList(),
                        null,
                    ),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.REPRESENTATIVE_INVITATION_FORBIDDEN)
        verify(invitations, never()).update(anyValue())
    }

    @Test
    fun `company page projects due pending as expired and hides representative capability when occupied`() {
        val actor = actor(admin())
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor)
        `when`(membershipQueries.countActiveRepresentatives(COMPANY_ID)).thenReturn(1)
        `when`(invitations.findCompanyPage(anyValue())).thenReturn(
            CompanyMembershipInvitationPageReadModel(listOf(invitation(expiresAt = NOW.minusSeconds(1))), 1L),
        )
        val query = CompanyMembershipInvitationCompanyQueryService(authorization, actors, membershipQueries, invitations, CLOCK)

        val result = query.findPage(CompanyMembershipInvitationCompanyPageQuery(ACTOR_ID, COMPANY_ID, 0, 20))

        assertThat(result.content.single().status).isEqualTo(CompanyMembershipInvitationStatus.EXPIRED)
        assertThat(result.capabilities.canInviteRepresentative).isFalse()
        verify(invitations, never()).expireIfDue(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(), anyValue())
    }

    @Test
    fun `create fixes a registered recipient name from the account instead of manager input`() {
        val account = inviteeAccount()
        var capturedInsert: CompanyMembershipInvitationInsertCommand? = null
        var capturedNotification: AccountNotificationInsertCommand? = null
        givenRegisteredRecipient(account)
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(customPosition())
        `when`(tokens.generateInvitationToken()).thenReturn(GeneratedCompanyMembershipInvitationToken("raw-token", "a".repeat(64)))
        `when`(invitations.insert(anyValue<CompanyMembershipInvitationInsertCommand>()))
            .thenAnswer {
                capturedInsert = it.getArgument(0)
                invitation().copy(invitedAccountId = INVITEE_ACCOUNT_ID, inviteeDisplayName = requireNotNull(account.name))
            }
        doAnswer {
            capturedNotification = it.getArgument(0)
            null
        }.`when`(notifications).insert(anyNotificationInsert())

        service.create(createCommand(inviteeDisplayName = "관리자가 입력한 다른 이름"))

        assertThat(requireNotNull(capturedInsert).invitedAccountId).isEqualTo(INVITEE_ACCOUNT_ID)
        assertThat(requireNotNull(capturedInsert).inviteeDisplayName).isEqualTo("가입자 실제 이름")
        assertThat(requireNotNull(capturedNotification).accountIds).containsExactly(INVITEE_ACCOUNT_ID)
        assertThat(requireNotNull(capturedNotification).type)
            .isEqualTo(AccountNotificationType.COMPANY_MEMBERSHIP_INVITATION_RECEIVED)
    }

    @Test
    fun `create rejects a registered recipient who already has an active membership`() {
        givenRegisteredRecipient(inviteeAccount())
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        `when`(membershipQueries.findActiveByAccountId(INVITEE_ACCOUNT_ID)).thenReturn(
            actor(viewer()).copy(id = 81L, accountId = INVITEE_ACCOUNT_ID),
        )

        val error = assertThrows<MateException> { service.create(createCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
        verify(invitations, never()).insert(anyValue<CompanyMembershipInvitationInsertCommand>())
    }

    @Test
    fun `create directs an existing same-company application to review instead of duplicating invitation`() {
        givenRegisteredRecipient(inviteeAccount())
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        val pendingRequest = mock(CompanyMembershipRequestRecord::class.java)
        `when`(pendingRequest.companyId).thenReturn(COMPANY_ID)
        `when`(requests.findPendingByAccountId(INVITEE_ACCOUNT_ID)).thenReturn(pendingRequest)

        val error = assertThrows<MateException> { service.create(createCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.SAME_COMPANY_REQUEST_EXISTS)
        verify(invitations, never()).insert(anyValue<CompanyMembershipInvitationInsertCommand>())
    }

    @Test
    fun `같은 이메일의 가입 계정이 둘 이상이면 누구를 초대할지 정하지 않고 거절한다`() {
        `when`(identities.findAccountIdsByMembershipEmail(Email.of("invitee@example.com")))
            .thenReturn(listOf(INVITEE_ACCOUNT_ID, INVITEE_ACCOUNT_ID + 1))

        val error = assertThrows<MateException> { service.create(createCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.INVITED_ACCOUNT_AMBIGUOUS)
        verify(invitations, never()).insert(anyValue<CompanyMembershipInvitationInsertCommand>())
    }

    @Test
    fun `계정을 잠그는 사이 로그인 이메일이 바뀌면 이전 이메일과 계정을 묶어 초대하지 않는다`() {
        // 잠금을 기다리는 동안 로그인이 끝난 상황이다. 잠그기 전에 다시 확인하면 바뀐 이메일을 볼 수 없다.
        var matched = listOf(INVITEE_ACCOUNT_ID)
        `when`(identities.findAccountIdsByMembershipEmail(Email.of("invitee@example.com"))).thenAnswer { matched }
        `when`(accounts.findById(INVITEE_ACCOUNT_ID)).thenReturn(inviteeAccount())
        `when`(accounts.findByIdForUpdate(INVITEE_ACCOUNT_ID)).thenAnswer {
            matched = emptyList()
            inviteeAccount()
        }
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(actors.loadActive(ACTOR_ID)).thenReturn(actor(admin()))
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(customPosition())
        `when`(tokens.generateInvitationToken()).thenReturn(GeneratedCompanyMembershipInvitationToken("raw-token", "a".repeat(64)))
        `when`(invitations.insert(anyValue<CompanyMembershipInvitationInsertCommand>())).thenReturn(invitation())

        val error = assertThrows<MateException> { service.create(createCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.INVITED_ACCOUNT_AMBIGUOUS)
        verify(invitations, never()).insert(anyValue<CompanyMembershipInvitationInsertCommand>())
    }

    private fun givenRegisteredRecipient(account: AccountRecord) {
        `when`(identities.findAccountIdsByMembershipEmail(Email.of("invitee@example.com"))).thenReturn(listOf(INVITEE_ACCOUNT_ID))
        `when`(accounts.findById(INVITEE_ACCOUNT_ID)).thenReturn(account)
        `when`(accounts.findByIdForUpdate(INVITEE_ACCOUNT_ID)).thenReturn(account)
    }

    private fun createCommand(inviteeDisplayName: String? = "초대 대상") =
        CreateCompanyMembershipInvitationCommand(
            ACTOR_ID,
            COMPANY_ID,
            "invitee@example.com",
            inviteeDisplayName,
            false,
            POSITION_ID,
            null,
            CompanyPermissionPreset.VIEWER,
            emptyList(),
            "함께 일해요",
        )

    private fun inviteeAccount() =
        AccountRecord(
            INVITEE_ACCOUNT_ID,
            Email.of("contact@example.com"),
            "가입자 실제 이름",
            null,
            null,
            NOW.minusDays(10),
            false,
            AccountStatus.ACTIVE,
            NOW.minusDays(10),
            NOW.minusDays(1),
            null,
        )

    private fun customPosition() =
        kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord(
            POSITION_ID,
            COMPANY_ID,
            CompanyPositionType.CUSTOM,
            "사원",
            1L,
            NOW.minusDays(10),
            NOW.minusDays(10),
            null,
        )

    private fun invitation(expiresAt: OffsetDateTime = NOW.plusDays(7)) =
        CompanyMembershipInvitationRecord(
            id = INVITATION_ID,
            companyId = COMPANY_ID,
            companyName = "메이트",
            companyBusinessNumber = "1234567890",
            invitedEmail = "invitee@example.com",
            invitedAccountId = null,
            inviteeDisplayName = "초대자",
            invitedByAccountId = ACTOR_ID,
            inviterName = "관리자",
            representative = false,
            requestedPositionId = POSITION_ID,
            requestedPositionName = "사원",
            proposedPositionName = null,
            message = null,
            permissions = viewer().toSet(),
            status = CompanyMembershipInvitationStatus.PENDING,
            version = 1L,
            deliveryVersion = 1L,
            deliveryStatus = CompanyMembershipInvitationMailStatus.SENT,
            expiresAt = expiresAt,
            appliedPositionId = null,
            appliedMembershipId = null,
            createdAt = NOW.minusDays(1),
            updatedAt = NOW.minusDays(1),
            completedAt = null,
        )

    private fun actor(permissions: CompanyPermissionSet) =
        CompanyMembershipRecord(
            10L,
            ACTOR_ID,
            COMPANY_ID,
            30L,
            "관리자",
            CompanyPositionType.CUSTOM,
            permissions,
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW.minusDays(10),
            null,
            null,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

    private fun anyNotificationInsert(): AccountNotificationInsertCommand {
        org.mockito.ArgumentMatchers.any<AccountNotificationInsertCommand>()
        return AccountNotificationInsertCommand(
            emptySet(),
            AccountNotificationType.COMPANY_MEMBERSHIP_INVITATION_RECEIVED,
            1L,
            NOW,
        )
    }

    private companion object {
        const val ACTOR_ID = 1L
        const val COMPANY_ID = 2L
        const val INVITATION_ID = 3L
        const val POSITION_ID = 4L
        const val INVITEE_ACCOUNT_ID = 5L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}

@Suppress("UNCHECKED_CAST")
private fun <T> anyValue(): T {
    org.mockito.ArgumentMatchers.any<T>()
    return null as T
}
