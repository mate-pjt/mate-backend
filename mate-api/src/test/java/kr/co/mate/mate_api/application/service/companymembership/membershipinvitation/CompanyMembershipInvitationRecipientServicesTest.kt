package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.DeclineCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.PreviewCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResumeCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.GeneratedCompanyMembershipInvitationHandoff
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMembershipInvitationRecipientServicesTest {
    private val accounts = mock(AccountPort::class.java)
    private val identities = mock(SocialIdentityPort::class.java)
    private val membershipQueries = mock(CompanyMembershipQueryPort::class.java)
    private val membershipTransactions = mock(CompanyMembershipTransactionPort::class.java)
    private val positions = mock(CompanyPositionPort::class.java)
    private val requests = mock(CompanyMembershipRequestPort::class.java)
    private val invitations = mock(CompanyMembershipInvitationPort::class.java)
    private val tokens = mock(CompanyMembershipInvitationTokenPort::class.java)
    private val expiry = mock(CompanyMembershipInvitationExpiryService::class.java)
    private val mergeAccess = mock(CompanyMergeAccessQueryPort::class.java)

    @Test
    fun `preview exchanges raw invitation token for digest-bound handoff without authenticating recipient`() {
        val current = invitation()
        var capturedHandoff: CompanyMembershipInvitationHandoffInsertCommand? = null
        `when`(tokens.digestInvitationToken(RAW_INVITATION)).thenReturn(INVITATION_DIGEST)
        `when`(invitations.findByTokenDigest(INVITATION_DIGEST)).thenReturn(current)
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findPendingByTokenDigestForUpdate(INVITATION_DIGEST)).thenReturn(current)
        `when`(tokens.generateHandoffToken()).thenReturn(GeneratedCompanyMembershipInvitationHandoff(RAW_HANDOFF, HANDOFF_DIGEST))
        `when`(invitations.insertHandoff(anyValue())).thenAnswer {
            capturedHandoff = it.getArgument(0)
            handoff()
        }
        val service = CompanyMembershipInvitationPreviewService(membershipTransactions, invitations, tokens, expiry, CLOCK)

        val result = service.preview(PreviewCompanyMembershipInvitationCommand(RAW_INVITATION))

        assertThat(result.context.emailMatched).isNull()
        assertThat(result.context.canAccept).isFalse()
        assertThat(result.rawHandoff).isEqualTo(RAW_HANDOFF)
        assertThat(requireNotNull(capturedHandoff).handoffDigest).isEqualTo(HANDOFF_DIGEST)
        assertThat(requireNotNull(capturedHandoff).invitationDeliveryVersion).isEqualTo(1L)
        assertThat(result.toString()).doesNotContain(RAW_HANDOFF)
    }

    @Test
    fun `resume verifies handoff version and Google email but reports active membership as not acceptable`() {
        givenLockedHandoff(invitation())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity())
        `when`(membershipQueries.findActiveByAccountId(ACCOUNT_ID)).thenReturn(activeMembership())
        val service = acceptanceService()

        val result = service.resume(ResumeCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF))

        assertThat(result.emailMatched).isTrue()
        assertThat(result.canAccept).isFalse()
    }

    @Test
    fun `rotated invitation rejects old handoff before Google identity can authorize it`() {
        givenLockedHandoff(invitation().copy(deliveryVersion = 2L))
        val service = acceptanceService()

        val error = assertThrows<MateException> { service.resume(ResumeCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF)) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK)
    }

    @Test
    fun `accept creates membership from invitation snapshot and closes competing paths`() {
        val current = invitation()
        val position = customPosition()
        val membership = acceptedMembership()
        var capturedMembership: CompanyMembershipInsertCommand? = null
        givenLockedHandoff(current)
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity())
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(position)
        `when`(membershipTransactions.insert(anyValue<CompanyMembershipInsertCommand>()))
            .thenAnswer {
                capturedMembership = it.getArgument(0)
                membership
            }
        `when`(invitations.accept(anyValue())).thenReturn(true)
        `when`(invitations.consumeHandoff(HANDOFF_ID, NOW)).thenReturn(true)
        val service = acceptanceService()

        val result = service.accept(AcceptCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF, 1L))

        assertThat(requireNotNull(capturedMembership).companyId).isEqualTo(COMPANY_ID)
        assertThat(requireNotNull(capturedMembership).positionId).isEqualTo(POSITION_ID)
        assertThat(requireNotNull(capturedMembership).permissions)
            .isEqualTo(CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER))
        verify(requests).cancelAllPending(ACCOUNT_ID, NOW)
        verify(invitations).cancelOtherPending(ACCOUNT_ID, GOOGLE_EMAIL.value, INVITATION_ID, NOW)
        verify(invitations).consumeHandoff(HANDOFF_ID, NOW)
        assertThat(result.membershipId).isEqualTo(membership.id)
        assertThat(result.permissions).isEqualTo(current.permissions)
    }

    @Test
    fun `Google email mismatch rejects acceptance before membership creation`() {
        givenLockedHandoff(invitation())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE))
            .thenReturn(identity(Email.of("different@example.com")))
        val service = acceptanceService()

        val error =
            assertThrows<MateException> {
                service.accept(AcceptCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF, 1L))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH)
        verify(membershipTransactions, never()).insert(anyValue<CompanyMembershipInsertCommand>())
    }

    @Test
    fun `회사 잠금 뒤 충돌 검토가 시작된 초대 수락은 소속 생성 전에 거부한다`() {
        givenLockedHandoff(invitation())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity())
        `when`(mergeAccess.isInvitationAcceptanceBlocked(COMPANY_ID)).thenReturn(true)
        val service = acceptanceService()

        val error =
            assertThrows<MateException> {
                service.accept(AcceptCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF, 1L))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        verify(membershipTransactions, never()).insert(anyValue<CompanyMembershipInsertCommand>())
    }

    @Test
    fun `decline completes invitation and consumes handoff without creating membership`() {
        givenLockedHandoff(invitation())
        `when`(identities.findByAccountIdAndProvider(ACCOUNT_ID, SocialAuthProvider.GOOGLE)).thenReturn(identity())
        `when`(invitations.decline(anyValue())).thenReturn(true)
        `when`(invitations.consumeHandoff(HANDOFF_ID, NOW)).thenReturn(true)
        val service = acceptanceService()

        val result = service.decline(DeclineCompanyMembershipInvitationCommand(ACCOUNT_ID, RAW_HANDOFF, 1L))

        assertThat(result.canAccept).isFalse()
        verify(invitations).decline(anyValue())
        verify(invitations).consumeHandoff(HANDOFF_ID, NOW)
        verify(membershipTransactions, never()).insert(anyValue<CompanyMembershipInsertCommand>())
    }

    private fun givenLockedHandoff(current: CompanyMembershipInvitationRecord) {
        `when`(tokens.digestHandoffToken(RAW_HANDOFF)).thenReturn(HANDOFF_DIGEST)
        `when`(invitations.findHandoffByDigest(HANDOFF_DIGEST)).thenReturn(handoff())
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(invitations.findById(INVITATION_ID)).thenReturn(current)
        `when`(membershipTransactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(current)
        `when`(invitations.findHandoffByDigestForUpdate(HANDOFF_DIGEST)).thenReturn(handoff())
    }

    private fun acceptanceService() =
        CompanyMembershipInvitationAcceptanceService(
            accounts,
            identities,
            membershipQueries,
            membershipTransactions,
            positions,
            requests,
            invitations,
            tokens,
            expiry,
            CLOCK,
            mergeAccess,
        )

    private fun invitation() =
        CompanyMembershipInvitationRecord(
            INVITATION_ID,
            COMPANY_ID,
            "메이트",
            "1234567890",
            GOOGLE_EMAIL.value,
            ACCOUNT_ID,
            "초대자",
            9L,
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
            NOW.plusDays(7),
            null,
            null,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun handoff() = CompanyMembershipInvitationHandoffRecord(HANDOFF_ID, INVITATION_ID, 1L, NOW.plusMinutes(15), null)

    private fun account() =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("contact@example.com"),
            "초대자",
            null,
            null,
            NOW.minusDays(1),
            false,
            AccountStatus.ACTIVE,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun identity(email: Email = GOOGLE_EMAIL) =
        SocialIdentityRecord(
            2L,
            ACCOUNT_ID,
            SocialAuthProvider.GOOGLE,
            SocialSubject.of("google-subject"),
            NOW.minusDays(1),
            NOW,
            email,
            NOW,
        )

    private fun customPosition() =
        CompanyPositionRecord(
            POSITION_ID,
            COMPANY_ID,
            CompanyPositionType.CUSTOM,
            "사원",
            1L,
            NOW.minusDays(10),
            NOW.minusDays(10),
            null,
        )

    private fun acceptedMembership() =
        CompanyMembershipRecord(
            11L,
            ACCOUNT_ID,
            COMPANY_ID,
            POSITION_ID,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private fun activeMembership() =
        CompanyMembershipRecord(
            8L,
            ACCOUNT_ID,
            99L,
            98L,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW.minusDays(1),
            null,
            null,
            NOW.minusDays(1),
            NOW.minusDays(1),
        )

    private companion object {
        const val ACCOUNT_ID = 1L
        const val COMPANY_ID = 2L
        const val INVITATION_ID = 3L
        const val POSITION_ID = 4L
        const val HANDOFF_ID = 7L
        const val RAW_INVITATION = "invitation-token-that-is-long-enough-123456789"
        const val RAW_HANDOFF = "handoff-token-that-is-long-enough-123456789"
        val INVITATION_DIGEST: String = "a".repeat(64)
        val HANDOFF_DIGEST: String = "b".repeat(64)
        val GOOGLE_EMAIL: Email = Email.of("invitee@example.com")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}

@Suppress("UNCHECKED_CAST")
private fun <T> anyValue(): T {
    org.mockito.ArgumentMatchers.any<T>()
    return null as T
}
