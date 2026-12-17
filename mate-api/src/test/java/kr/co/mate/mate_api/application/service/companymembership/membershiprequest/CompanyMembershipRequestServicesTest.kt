package kr.co.mate.mate_api.application.service.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationAvailability
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPermissionRecipientQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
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

class CompanyMembershipRequestServicesTest {
    private val accounts = mock(AccountPort::class.java)
    private val identities = mock(SocialIdentityPort::class.java)
    private val membershipQueries = mock(CompanyMembershipQueryPort::class.java)
    private val membershipTransactions = mock(CompanyMembershipTransactionPort::class.java)
    private val positions = mock(CompanyPositionPort::class.java)
    private val requests = mock(CompanyMembershipRequestPort::class.java)
    private val invitations = mock(CompanyMembershipInvitationPort::class.java)
    private val notificationRecipients = mock(CompanyPermissionRecipientQueryPort::class.java)
    private val notifications = mock(AccountNotificationPort::class.java)
    private val companies = mock(CompanySearchQueryPort::class.java)
    private val commandService =
        CompanyMembershipRequestCommandService(
            accounts,
            identities,
            membershipQueries,
            membershipTransactions,
            positions,
            requests,
            invitations,
            notificationRecipients,
            notifications,
            FIXED_CLOCK,
            companies,
        )

    @Test
    fun `normal request stores exactly one existing custom position after account and company checks`() {
        var capturedNotification: AccountNotificationInsertCommand? = null
        givenEligibleAccount()
        `when`(
            notificationRecipients.findActiveAccountIdsWithPermission(
                COMPANY_ID,
                CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
            ),
        ).thenReturn(setOf(91L))
        doAnswer {
            capturedNotification = it.getArgument(0)
            null
        }.`when`(notifications).insert(anyNotificationInsert())
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(position(CompanyPositionType.CUSTOM))
        `when`(requests.insert(anyInsert())).thenReturn(requestRecord())

        val result =
            commandService.create(
                CreateCompanyMembershipRequestCommand(
                    ACCOUNT_ID,
                    COMPANY_ID,
                    false,
                    POSITION_ID,
                    null,
                    "  함께 일하고 싶습니다.  ",
                ),
            )

        assertThat(result.status).isEqualTo(CompanyMembershipRequestStatus.PENDING)
        assertThat(result.company.maskedRepresentativeName).isEqualTo("김*찬")
        assertThat(result.company.primaryIndustryName).isEqualTo("지반조성ㆍ포장공사업")
        val captor = ArgumentCaptor.forClass(CompanyMembershipRequestInsertCommand::class.java)
        verify(requests).insert(captor.capture() ?: requestInsertPlaceholder())
        assertThat(captor.value.message).isEqualTo("함께 일하고 싶습니다.")
        assertThat(captor.value.requestedPositionId).isEqualTo(POSITION_ID)
        assertThat(requireNotNull(capturedNotification).accountIds).containsExactly(91L)
        assertThat(requireNotNull(capturedNotification).type)
            .isEqualTo(AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED)
    }

    @Test
    fun `representative request with a position fails before locking persistence`() {
        val error =
            assertThrows<MateException> {
                commandService.create(
                    CreateCompanyMembershipRequestCommand(ACCOUNT_ID, COMPANY_ID, true, POSITION_ID, null, null),
                )
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verify(accounts, never()).findByIdForUpdate(ACCOUNT_ID)
    }

    @Test
    fun `application context exposes only custom positions and never substitutes contact email`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity(null))
        `when`(companies.findActiveById(COMPANY_ID)).thenReturn(company())
        `when`(positions.findAllActive(COMPANY_ID)).thenReturn(
            listOf(position(CompanyPositionType.REPRESENTATIVE), position(CompanyPositionType.CUSTOM)),
        )
        val service =
            CompanyMembershipApplicationContextService(
                accounts,
                identities,
                membershipQueries,
                requests,
                invitations,
                companies,
                positions,
                FIXED_CLOCK,
            )

        val result = service.get(CompanyMembershipApplicationContextQuery(ACCOUNT_ID, COMPANY_ID))

        assertThat(result.googleVerifiedEmail).isNull()
        assertThat(result.company.maskedRepresentativeName).isEqualTo("김*찬")
        assertThat(result.company.primaryIndustryName).isEqualTo("지반조성ㆍ포장공사업")
        assertThat(result.availability).isEqualTo(CompanyMembershipApplicationAvailability.GOOGLE_VERIFIED_EMAIL_REQUIRED)
        assertThat(result.positions.map { it.positionId }).containsExactly(POSITION_ID)
        assertThat(account().email).isEqualTo(Email.of("contact@example.com"))
    }

    @Test
    fun `expired stored invitation is finalized under company lock and no longer blocks application`() {
        givenEligibleAccount()
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findPendingByCompanyAndEmail(COMPANY_ID, GOOGLE_EMAIL.value)).thenReturn(expiredInvitation())
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(position(CompanyPositionType.CUSTOM))
        `when`(requests.insert(anyInsert())).thenReturn(requestRecord())

        val result =
            commandService.create(
                CreateCompanyMembershipRequestCommand(ACCOUNT_ID, COMPANY_ID, false, POSITION_ID, null, null),
            )

        assertThat(result.status).isEqualTo(CompanyMembershipRequestStatus.PENDING)
        verify(invitations).expireIfDue(91L, 1L, NOW)
        verify(requests).insert(anyInsert())
    }

    @Test
    fun `application context treats an expired stored invitation as available without mutating it`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity(GOOGLE_EMAIL))
        `when`(companies.findActiveById(COMPANY_ID)).thenReturn(company())
        `when`(positions.findAllActive(COMPANY_ID)).thenReturn(listOf(position(CompanyPositionType.CUSTOM)))
        `when`(invitations.findPendingByCompanyAndEmail(COMPANY_ID, GOOGLE_EMAIL.value)).thenReturn(expiredInvitation())
        val service =
            CompanyMembershipApplicationContextService(
                accounts,
                identities,
                membershipQueries,
                requests,
                invitations,
                companies,
                positions,
                FIXED_CLOCK,
            )

        val result = service.get(CompanyMembershipApplicationContextQuery(ACCOUNT_ID, COMPANY_ID))

        assertThat(result.availability).isEqualTo(CompanyMembershipApplicationAvailability.AVAILABLE)
        verify(invitations, never()).expireIfDue(91L, 1L, NOW)
    }

    private fun givenEligibleAccount() {
        `when`(
            companies.findActiveById(COMPANY_ID),
        ).thenReturn(CompanySearchRowReadModel(COMPANY_ID, "회사", "1234567891", null, CompanyVerificationStatus.VERIFIED))
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity(GOOGLE_EMAIL))
        `when`(membershipQueries.findActiveByAccountId(ACCOUNT_ID)).thenReturn(null)
        `when`(requests.findPendingByAccountId(ACCOUNT_ID)).thenReturn(null)
        `when`(
            notificationRecipients.findActiveAccountIdsWithPermission(
                COMPANY_ID,
                CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
            ),
        ).thenReturn(emptySet())
    }

    private fun requestInsertPlaceholder() =
        CompanyMembershipRequestInsertCommand(ACCOUNT_ID, COMPANY_ID, false, POSITION_ID, null, null, NOW)

    private fun account() =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("contact@example.com"),
            "가입자",
            null,
            null,
            NOW.minusDays(1),
            false,
            AccountStatus.ACTIVE,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun identity(email: Email?) =
        SocialIdentityRecord(
            1L,
            ACCOUNT_ID,
            SocialAuthProvider.GOOGLE,
            SocialSubject.of("google-subject"),
            NOW.minusDays(1),
            NOW.minusDays(1),
            email,
            email?.let { NOW.minusDays(1) },
        )

    private fun company() =
        CompanySearchRowReadModel(
            COMPANY_ID,
            "메이트 회사",
            "1234567890",
            "서울특별시",
            CompanyVerificationStatus.VERIFIED,
            maskedRepresentativeName = "김*찬",
            primaryIndustryName = "지반조성ㆍ포장공사업",
        )

    private fun position(type: CompanyPositionType) =
        CompanyPositionRecord(
            id = if (type == CompanyPositionType.CUSTOM) POSITION_ID else POSITION_ID + 1,
            companyId = COMPANY_ID,
            type = type,
            name = if (type == CompanyPositionType.CUSTOM) "사원" else "대표자",
            version = 1L,
            createdAt = NOW,
            updatedAt = NOW,
            deletedAt = null,
        )

    private fun requestRecord() =
        CompanyMembershipRequestRecord(
            1L,
            ACCOUNT_ID,
            COMPANY_ID,
            "메이트 회사",
            "1234567890",
            "서울특별시",
            CompanyVerificationStatus.VERIFIED,
            false,
            POSITION_ID,
            "사원",
            null,
            "함께 일하고 싶습니다.",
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
            NOW,
            NOW,
            null,
            maskedRepresentativeName = "김*찬",
            primaryIndustryName = "지반조성ㆍ포장공사업",
        )

    private fun expiredInvitation() =
        CompanyMembershipInvitationRecord(
            91L,
            COMPANY_ID,
            "메이트 회사",
            "1234567890",
            GOOGLE_EMAIL.value,
            ACCOUNT_ID,
            "가입자",
            99L,
            "관리자",
            false,
            POSITION_ID,
            "사원",
            null,
            null,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
            CompanyMembershipInvitationStatus.PENDING,
            1L,
            1L,
            CompanyMembershipInvitationMailStatus.SENT,
            NOW.minusSeconds(1),
            null,
            null,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun anyInsert(): CompanyMembershipRequestInsertCommand {
        any<CompanyMembershipRequestInsertCommand>()
        return CompanyMembershipRequestInsertCommand(1L, 1L, false, 1L, null, null, NOW)
    }

    private fun anyNotificationInsert(): AccountNotificationInsertCommand {
        any<AccountNotificationInsertCommand>()
        return AccountNotificationInsertCommand(emptySet(), AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED, 1L, NOW)
    }

    private companion object {
        const val ACCOUNT_ID = 10L
        const val COMPANY_ID = 20L
        const val POSITION_ID = 30L
        val GOOGLE_EMAIL: Email = Email.of("google@example.com")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}
