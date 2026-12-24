package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptanceUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptedResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationContextResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPreviewUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.DeclineCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.PreviewCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResumeCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptCommand as InvitationAcceptWriteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationDeclineCommand as InvitationDeclineWriteCommand

/** 메일 링크의 비밀값을 한 번 확인하고 공개 가능한 초대 정보와 로그인 뒤 15분간 이어볼 cookie를 만든다. */
@Service
class CompanyMembershipInvitationPreviewService(
    private val memberships: CompanyMembershipTransactionPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val tokens: CompanyMembershipInvitationTokenPort,
    private val expiry: CompanyMembershipInvitationExpiryService,
    private val clock: Clock,
) : CompanyMembershipInvitationPreviewUseCase {
    @Transactional
    override fun preview(command: PreviewCompanyMembershipInvitationCommand): CompanyMembershipInvitationHandoffResult {
        val raw = requireRaw(command.rawInvitationToken)
        val digest = tokens.digestInvitationToken(raw)
        expiry.expireByTokenDigest(digest)
        val hint = invitations.findByTokenDigest(digest) ?: invalidLink()
        if (!memberships.lockCompany(hint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val current = invitations.findPendingByTokenDigestForUpdate(digest) ?: invalidLink()
        val now = OffsetDateTime.now(clock)
        if (current.expiresAt <= now) invalidLink()

        val handoff = tokens.generateHandoffToken()
        val handoffExpiresAt = now.plus(HANDOFF_VALIDITY)
        invitations.insertHandoff(
            CompanyMembershipInvitationHandoffInsertCommand(
                handoff.digest,
                current.id,
                current.deliveryVersion,
                handoffExpiresAt,
                now,
            ),
        )
        return CompanyMembershipInvitationHandoffResult(current.toContext(null), handoff.raw, handoffExpiresAt)
    }
}

/** 로그인 뒤 이어보기 cookie와 로그인 제공자의 이메일을 다시 검사하고 수락 또는 거절을 한 번에 확정한다. */
@Service
class CompanyMembershipInvitationAcceptanceService(
    private val accounts: AccountPort,
    private val identities: SocialIdentityPort,
    private val membershipQueries: CompanyMembershipQueryPort,
    private val membershipTransactions: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val requests: CompanyMembershipRequestPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val tokens: CompanyMembershipInvitationTokenPort,
    private val expiry: CompanyMembershipInvitationExpiryService,
    private val clock: Clock,
    private val mergeAccess: CompanyMergeAccessQueryPort,
) : CompanyMembershipInvitationAcceptanceUseCase {
    @Transactional
    override fun resume(command: ResumeCompanyMembershipInvitationCommand): CompanyMembershipInvitationContextResult {
        val locked = lockCurrent(command.accountId, command.rawHandoff, null)
        val hasMembership = membershipQueries.findActiveByAccountId(command.accountId) != null
        val representativeUnavailable =
            locked.invitation.representative && membershipQueries.countActiveRepresentatives(locked.invitation.companyId) > 0
        val acceptanceBlocked = mergeAccess.isInvitationAcceptanceBlocked(locked.invitation.companyId)
        return locked.invitation.toContext(true, canAccept = !hasMembership && !representativeUnavailable && !acceptanceBlocked)
    }

    @Transactional
    override fun accept(command: AcceptCompanyMembershipInvitationCommand): CompanyMembershipInvitationAcceptedResult {
        if (command.expectedVersion <= 0) invalidInput()
        val locked = lockCurrent(command.accountId, command.rawHandoff, command.expectedVersion)
        val invitation = locked.invitation
        // 회사 행을 잠근 뒤 충돌 상태를 다시 확인해 검토 시작과 초대 수락이 엇갈리지 않게 한다.
        if (mergeAccess.isInvitationAcceptanceBlocked(invitation.companyId)) companyChangeLocked()
        if (membershipQueries.findActiveByAccountId(command.accountId) != null) activeMembershipExists()
        val now = OffsetDateTime.now(clock)
        val position = resolvePosition(invitation, now)
        val permissions = CompanyPermissionSet.of(invitation.permissions)
        val membership =
            try {
                membershipTransactions.insert(
                    CompanyMembershipInsertCommand(
                        command.accountId,
                        invitation.companyId,
                        position.id,
                        permissions,
                        now,
                        now,
                    ),
                )
            } catch (_: ActiveCompanyMembershipConflictException) {
                activeMembershipExists()
            }

        // 새 소속과 초대 완료 기록에 같은 직급·권한을 남기고 이 계정의 다른 대기 신청과 초대도 함께 닫는다.
        if (
            !invitations.accept(
                InvitationAcceptWriteCommand(
                    invitation.id,
                    invitation.version,
                    command.accountId,
                    membership.id,
                    position.id,
                    now,
                ),
            )
        ) {
            invalidLink()
        }
        requests.cancelAllPending(command.accountId, now)
        invitations.cancelOtherPending(command.accountId, invitation.invitedEmail, invitation.id, now)
        if (!invitations.consumeHandoff(locked.handoff.id, now)) invalidHandoff()
        return CompanyMembershipInvitationAcceptedResult(
            invitation.id,
            membership.id,
            invitation.companyId,
            CompanyMembershipInvitationPositionResult(
                position.id,
                position.name,
            ),
            CompanyRoleResolver().resolve(permissions),
            permissions.toSet(),
        )
    }

    @Transactional
    override fun decline(command: DeclineCompanyMembershipInvitationCommand): CompanyMembershipInvitationContextResult {
        if (command.expectedVersion <= 0) invalidInput()
        val locked = lockCurrent(command.accountId, command.rawHandoff, command.expectedVersion)
        val now = OffsetDateTime.now(clock)
        if (!invitations.decline(InvitationDeclineWriteCommand(locked.invitation.id, locked.invitation.version, command.accountId, now))) {
            invalidLink()
        }
        if (!invitations.consumeHandoff(locked.handoff.id, now)) invalidHandoff()
        return locked.invitation.toContext(true, canAccept = false)
    }

    private fun lockCurrent(
        accountId: Long,
        rawHandoff: String?,
        expectedVersion: Long?,
    ): LockedInvitationHandoff {
        val raw = requireRawHandoff(rawHandoff)
        val digest = tokens.digestHandoffToken(raw)
        val hint = invitations.findHandoffByDigest(digest) ?: invalidHandoff()
        expiry.expireById(hint.invitationId)

        // 계정 → 회사 → 초대 → 이어보기 순서로 잠가 신청 승인과 초대 수락이 동시에 와도 서로 다른 순서로 기다리지 않게 한다.
        requireActiveRecipientAccount(accounts.findByIdForUpdate(accountId))
        val invitationHint = invitations.findById(hint.invitationId) ?: invalidHandoff()
        if (!membershipTransactions.lockCompany(invitationHint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val invitation = invitations.findByIdForUpdate(hint.invitationId) ?: invalidHandoff()
        val handoff = invitations.findHandoffByDigestForUpdate(digest) ?: invalidHandoff()
        val now = OffsetDateTime.now(clock)
        if (handoff.consumedAt != null || handoff.expiresAt <= now) invalidHandoff()
        if (
            invitation.status != CompanyMembershipInvitationStatus.PENDING ||
            invitation.expiresAt <= now ||
            handoff.invitationDeliveryVersion != invitation.deliveryVersion
        ) {
            invalidLink()
        }
        if (expectedVersion != null && invitation.version != expectedVersion) stale()

        // 링크를 가진 사람이 초대받은 이메일의 계정으로 로그인했는지 확인한다. 링크만으로는 수락할 수 없다.
        if (identities.findMembershipEmail(accountId)?.value != invitation.invitedEmail) accountMismatch()
        // 보낼 때 대상 계정이 정해진 초대는 그 계정만 처리한다. 같은 이메일로 따로 만든 계정에 회사 권한을 주지 않는다.
        if (invitation.invitedAccountId != null && invitation.invitedAccountId != accountId) accountMismatch()
        return LockedInvitationHandoff(invitation, handoff)
    }

    private fun resolvePosition(
        invitation: CompanyMembershipInvitationRecord,
        now: OffsetDateTime,
    ): CompanyPositionRecord {
        if (invitation.representative) {
            if (membershipQueries.countActiveRepresentatives(invitation.companyId) > 0) {
                throw MateException(CompanyMembershipInvitationErrorCode.REPRESENTATIVE_ALREADY_EXISTS)
            }
            val admin =
                CompanyPermissionPresetRegistry.permissionsFor(
                    CompanyPermissionPreset.ADMIN,
                )
            if (CompanyPermissionSet.of(invitation.permissions) != admin) invalidLink()
            return positions.findRepresentative(invitation.companyId) ?: invalidPosition()
        }
        invitation.requestedPositionId?.let { id ->
            return positions.findActiveById(invitation.companyId, id)?.takeIf { it.type == CompanyPositionType.CUSTOM }
                ?: invalidPosition()
        }
        val name = invitation.proposedPositionName ?: invalidPosition()
        return positions.findActiveCustomByName(invitation.companyId, name)
            ?: try {
                positions.insertCustom(invitation.companyId, name, now)
            } catch (_: ActiveCompanyPositionNameConflictException) {
                positions.findActiveCustomByName(invitation.companyId, name) ?: invalidPosition()
            }
    }
}

private data class LockedInvitationHandoff(
    val invitation: CompanyMembershipInvitationRecord,
    val handoff: CompanyMembershipInvitationHandoffRecord,
)

private fun CompanyMembershipInvitationRecord.toContext(
    emailMatched: Boolean?,
    canAccept: Boolean = emailMatched == true,
): CompanyMembershipInvitationContextResult =
    CompanyMembershipInvitationContextResult(
        id,
        companyId,
        companyName,
        companyBusinessNumber,
        inviteeDisplayName,
        representative,
        positionResult(),
        CompanyRoleResolver().resolve(CompanyPermissionSet.of(permissions)),
        permissions,
        message,
        version,
        expiresAt,
        emailMatched,
        canAccept,
    )

private fun requireRaw(raw: String): String = raw.takeIf { it.length in 32..256 && it.none(Char::isWhitespace) } ?: invalidLink()

private fun requireRawHandoff(raw: String?): String =
    raw?.takeIf { it.length in 32..256 && it.none(Char::isWhitespace) } ?: invalidHandoff()

private fun requireActiveRecipientAccount(record: AccountRecord?) =
    record?.takeIf { it.status == AccountStatus.ACTIVE && it.deletedAt == null }
        ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)

private fun invalidLink(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVALID_OR_PROCESSED_LINK)

private fun invalidHandoff(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.HANDOFF_REQUIRED)

private fun accountMismatch(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.GOOGLE_EMAIL_MISMATCH)

private fun stale(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.STALE_INVITATION_VERSION)

private fun invalidPosition(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVALID_INVITATION_POSITION)

private fun activeMembershipExists(): Nothing = throw MateException(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)

private fun companyChangeLocked(): Nothing = throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)

private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

private val HANDOFF_VALIDITY: Duration = Duration.ofMinutes(15)
