package kr.co.mate.mate_api.application.service.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestApproveCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.companymembership.CompanyMembershipActorLoader
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.CompanyMembershipRequestErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMembershipRequestDecisionServiceTest {
    private lateinit var authorization: CompanyAuthorizationUseCase
    private lateinit var actors: CompanyMembershipActorLoader
    private lateinit var accounts: AccountPort
    private lateinit var identities: SocialIdentityPort
    private lateinit var membershipQueries: CompanyMembershipQueryPort
    private lateinit var membershipTransactions: CompanyMembershipTransactionPort
    private lateinit var positions: CompanyPositionPort
    private lateinit var requests: CompanyMembershipRequestPort
    private lateinit var invitations: CompanyMembershipInvitationPort
    private lateinit var notifications: AccountNotificationPort
    private lateinit var companies: CompanySearchQueryPort
    private lateinit var service: CompanyMembershipRequestDecisionService

    @BeforeEach
    fun setUp() {
        authorization = mock(CompanyAuthorizationUseCase::class.java)
        actors = mock(CompanyMembershipActorLoader::class.java)
        accounts = mock(AccountPort::class.java)
        identities = mock(SocialIdentityPort::class.java)
        membershipQueries = mock(CompanyMembershipQueryPort::class.java)
        membershipTransactions = mock(CompanyMembershipTransactionPort::class.java)
        positions = mock(CompanyPositionPort::class.java)
        requests = mock(CompanyMembershipRequestPort::class.java)
        invitations = mock(CompanyMembershipInvitationPort::class.java)
        notifications = mock(AccountNotificationPort::class.java)
        companies = mock(CompanySearchQueryPort::class.java)
        `when`(
            companies.findActiveById(COMPANY_ID),
        ).thenReturn(CompanySearchRowReadModel(COMPANY_ID, "회사", "1234567891", null, CompanyVerificationStatus.VERIFIED))
        service =
            CompanyMembershipRequestDecisionService(
                authorization,
                actors,
                accounts,
                identities,
                membershipQueries,
                membershipTransactions,
                positions,
                requests,
                invitations,
                notifications,
                CLOCK,
                companies,
            )
    }

    @Test
    fun `normal approval stores the same viewer permissions in membership and request snapshot`() {
        var capturedNotification: AccountNotificationInsertCommand? = null
        val pending = request()
        val approved = approvedRequest()
        val actor = membership(ACTOR_ACCOUNT_ID, admin())
        givenLockedApproval(pending, approved, actor)
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(position())
        `when`(membershipTransactions.insert(anyMembershipInsert())).thenReturn(applicantMembership(viewer()))
        `when`(requests.approve(anyApprove())).thenReturn(true)
        doAnswer {
            capturedNotification = it.getArgument(0)
            null
        }.`when`(notifications).insert(anyNotificationInsert())

        val result = service.approve(approvalCommand())

        assertThat(result.status).isEqualTo(CompanyMembershipRequestStatus.APPROVED)
        val membershipCaptor = ArgumentCaptor.forClass(CompanyMembershipInsertCommand::class.java)
        val requestCaptor = ArgumentCaptor.forClass(CompanyMembershipRequestApproveCommand::class.java)
        verify(membershipTransactions).insert(membershipCaptor.capture() ?: membershipInsertPlaceholder())
        verify(requests).approve(requestCaptor.capture() ?: approvePlaceholder())
        assertThat(membershipCaptor.value.permissions.toSet()).isEqualTo(viewer().toSet())
        assertThat(requestCaptor.value.appliedPermissions).isEqualTo(viewer().toSet())
        verify(requests).cancelOtherPending(APPLICANT_ACCOUNT_ID, REQUEST_ID, NOW)
        assertThat(requireNotNull(capturedNotification).accountIds).containsExactly(APPLICANT_ACCOUNT_ID)
        assertThat(requireNotNull(capturedNotification).type)
            .isEqualTo(AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED)
    }

    @Test
    fun `representative request can be changed to normal only by a full admin`() {
        val pending = request(requestedRepresentative = true)
        givenLockedApproval(pending, pending, membership(ACTOR_ACCOUNT_ID, delegatedReviewer()))

        val error = assertThrows<MateException> { service.approve(approvalCommand()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipRequestErrorCode.REPRESENTATIVE_APPROVAL_FORBIDDEN)
        assertThat(error.message).contains("대표자 승인 권한이 없습니다.")
        verify(membershipTransactions, never()).insert(anyMembershipInsert())
    }

    @Test
    fun `general request cannot be promoted to representative`() {
        val pending = request()
        givenLockedApproval(pending, pending, membership(ACTOR_ACCOUNT_ID, admin()))

        val error =
            assertThrows<MateException> {
                service.approve(
                    approvalCommand(
                        representative = true,
                        positionId = null,
                        preset = null,
                    ),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipRequestErrorCode.REPRESENTATIVE_PROMOTION_FORBIDDEN)
        verify(membershipTransactions, never()).insert(anyMembershipInsert())
    }

    @Test
    fun `representative approval stops when the locked company already has a representative`() {
        val pending = request(requestedRepresentative = true)
        givenLockedApproval(pending, pending, membership(ACTOR_ACCOUNT_ID, admin()))
        `when`(membershipQueries.countActiveRepresentatives(COMPANY_ID)).thenReturn(1)

        val error =
            assertThrows<MateException> {
                service.approve(
                    approvalCommand(
                        representative = true,
                        positionId = null,
                        preset = null,
                    ),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipRequestErrorCode.REPRESENTATIVE_ALREADY_EXISTS)
        verify(membershipTransactions, never()).insert(anyMembershipInsert())
    }

    private fun givenLockedApproval(
        pending: CompanyMembershipRequestRecord,
        completed: CompanyMembershipRequestRecord,
        actor: CompanyMembershipRecord,
    ) {
        `when`(
            authorization.requirePermission(
                ACTOR_ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
            ),
        ).thenReturn(CompanyAuthorizationContext(actor.id, ACTOR_ACCOUNT_ID, COMPANY_ID))
        `when`(requests.findById(REQUEST_ID)).thenReturn(pending, completed)
        `when`(accounts.findByIdForUpdate(APPLICANT_ACCOUNT_ID)).thenReturn(account())
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(requests.findByIdForUpdate(REQUEST_ID)).thenReturn(pending)
        `when`(actors.loadActive(ACTOR_ACCOUNT_ID)).thenReturn(actor)
        `when`(membershipQueries.findActiveByAccountId(APPLICANT_ACCOUNT_ID)).thenReturn(null)
    }

    private fun approvalCommand(
        representative: Boolean = false,
        positionId: Long? = POSITION_ID,
        preset: CompanyPermissionPreset? = null,
    ) = ApproveCompanyMembershipRequestCommand(
        ACTOR_ACCOUNT_ID,
        COMPANY_ID,
        REQUEST_ID,
        1L,
        representative,
        positionId,
        null,
        preset,
        emptyList(),
    )

    private fun request(requestedRepresentative: Boolean = false) =
        CompanyMembershipRequestRecord(
            REQUEST_ID,
            APPLICANT_ACCOUNT_ID,
            COMPANY_ID,
            "메이트",
            "1234567890",
            "서울",
            CompanyVerificationStatus.VERIFIED,
            requestedRepresentative,
            POSITION_ID.takeUnless { requestedRepresentative },
            "사원".takeUnless { requestedRepresentative },
            null,
            "가입 신청",
            CompanyMembershipRequestStatus.PENDING,
            1L,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            emptySet(),
            NOW.minusMinutes(1),
            NOW.minusMinutes(1),
            null,
        )

    private fun approvedRequest() =
        request().copy(
            status = CompanyMembershipRequestStatus.APPROVED,
            version = 2L,
            decidedByAccountId = ACTOR_ACCOUNT_ID,
            decisionAt = NOW,
            appliedRepresentative = false,
            appliedPositionId = POSITION_ID,
            appliedPositionName = "사원",
            appliedMembershipId = MEMBERSHIP_ID,
            appliedPermissions = viewer().toSet(),
            updatedAt = NOW,
            completedAt = NOW,
        )

    private fun membership(
        accountId: Long,
        permissions: CompanyPermissionSet,
    ) = CompanyMembershipRecord(
        id = if (accountId == ACTOR_ACCOUNT_ID) ACTOR_MEMBERSHIP_ID else MEMBERSHIP_ID,
        accountId = accountId,
        companyId = COMPANY_ID,
        positionId = POSITION_ID,
        positionName = "관리자",
        positionType = CompanyPositionType.CUSTOM,
        permissions = permissions,
        version = 1L,
        status = CompanyMembershipStatus.ACTIVE,
        joinedAt = NOW,
        endedAt = null,
        endedByAccountId = null,
        createdAt = NOW,
        updatedAt = NOW,
    )

    private fun applicantMembership(permissions: CompanyPermissionSet) = membership(APPLICANT_ACCOUNT_ID, permissions)

    private fun position() = CompanyPositionRecord(POSITION_ID, COMPANY_ID, CompanyPositionType.CUSTOM, "사원", 1L, NOW, NOW, null)

    private fun account() =
        AccountRecord(
            APPLICANT_ACCOUNT_ID,
            Email.of("contact@example.com"),
            "신청자",
            null,
            null,
            NOW,
            false,
            AccountStatus.ACTIVE,
            NOW,
            NOW,
            null,
        )

    private fun delegatedReviewer() = CompanyPermissionSet.of(viewer().toSet() + CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW)

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

    private fun anyMembershipInsert(): CompanyMembershipInsertCommand {
        any<CompanyMembershipInsertCommand>()
        return membershipInsertPlaceholder()
    }

    private fun membershipInsertPlaceholder() = CompanyMembershipInsertCommand(1L, 1L, 1L, viewer(), NOW, NOW)

    private fun anyApprove(): CompanyMembershipRequestApproveCommand {
        any<CompanyMembershipRequestApproveCommand>()
        return approvePlaceholder()
    }

    private fun approvePlaceholder() = CompanyMembershipRequestApproveCommand(1L, 1L, 1L, false, 1L, 1L, viewer().toSet(), NOW)

    private fun anyNotificationInsert(): AccountNotificationInsertCommand {
        any<AccountNotificationInsertCommand>()
        return AccountNotificationInsertCommand(
            emptySet(),
            AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED,
            1L,
            NOW,
        )
    }

    private companion object {
        const val ACTOR_ACCOUNT_ID = 10L
        const val APPLICANT_ACCOUNT_ID = 20L
        const val COMPANY_ID = 30L
        const val POSITION_ID = 40L
        const val REQUEST_ID = 50L
        const val ACTOR_MEMBERSHIP_ID = 60L
        const val MEMBERSHIP_ID = 70L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}
