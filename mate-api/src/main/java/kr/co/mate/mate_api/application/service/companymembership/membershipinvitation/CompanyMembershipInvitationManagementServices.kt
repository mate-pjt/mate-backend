package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CancelCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationManagementUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationResult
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
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.PendingCompanyMembershipInvitationConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.companymembership.CompanyMembershipActorLoader
import kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event.CompanyMembershipInvitationMailRequestedEvent
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.entity.CompanyMembershipInvitationDraft
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationCancelCommand as InvitationCancelWriteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationResendCommand as InvitationResendWriteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationUpdateCommand as InvitationUpdateWriteCommand

/** DB 상태는 바꾸지 않고 유효기간이 지난 대기 초대를 화면에 만료로 표시한다. */
@Service
@Transactional(readOnly = true)
class CompanyMembershipInvitationCompanyQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val actors: CompanyMembershipActorLoader,
    private val memberships: CompanyMembershipQueryPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val clock: Clock,
) : CompanyMembershipInvitationCompanyQueryUseCase,
    CompanyMembershipInvitationCompanyDetailUseCase {
    private val policy = CompanyMembershipChangePolicy()

    override fun findPage(query: CompanyMembershipInvitationCompanyPageQuery): CompanyMembershipInvitationPageResult {
        if (query.page < 0 || query.size !in 1..100) invalidInput()
        val actor = requireViewer(query.actorAccountId, query.companyId)
        val page = invitations.findCompanyPage(CompanyMembershipInvitationPageReadQuery(query.companyId, query.page, query.size))
        val now = OffsetDateTime.now(clock)
        return CompanyMembershipInvitationPageResult(
            page.content.map { it.toResult(now) },
            actor.permissions.toCapabilities(policy, memberships.countActiveRepresentatives(query.companyId) == 0),
            query.page,
            query.size,
            page.totalElements,
        )
    }

    override fun get(query: CompanyMembershipInvitationCompanyDetailQuery): CompanyMembershipInvitationResult {
        requireViewer(query.actorAccountId, query.companyId)
        val invitation = invitations.findById(query.invitationId) ?: notFound()
        if (invitation.companyId != query.companyId) notFound()
        return invitation.toResult(OffsetDateTime.now(clock))
    }

    private fun requireViewer(
        accountId: Long,
        companyId: Long,
    ) = actors.loadActive(accountId).also {
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        if (it.companyId != companyId || CompanyPermission.COMPANY_MEMBER_LIST_VIEW !in it.permissions) forbidden()
    }
}

/** 초대 생성·수정·취소·재발송을 회사 잠금과 실행자의 최신 세부 권한을 확인하며 처리한다. */
@Service
class CompanyMembershipInvitationManagementService(
    private val authorization: CompanyAuthorizationUseCase,
    private val actors: CompanyMembershipActorLoader,
    private val accounts: AccountPort,
    private val identities: SocialIdentityPort,
    private val membershipQueries: CompanyMembershipQueryPort,
    private val membershipTransactions: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val requests: CompanyMembershipRequestPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val tokens: CompanyMembershipInvitationTokenPort,
    private val expiry: CompanyMembershipInvitationExpiryService,
    private val notifications: AccountNotificationPort,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : CompanyMembershipInvitationManagementUseCase {
    private val policy = CompanyMembershipChangePolicy()

    @Transactional
    override fun create(command: CreateCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult {
        authorization.requirePermission(command.actorAccountId, command.companyId, CompanyPermission.COMPANY_MEMBER_INVITE)
        val preliminary = normalizedDraft(command)
        val invitedAccountHint = resolveInvitedAccount(preliminary.email)

        // 이미 가입한 대상이면 계정을 먼저 잠가 다른 회사의 소속 확정과 초대 생성이 동시에 끝나지 않게 한다.
        val invitedAccount = invitedAccountHint?.let { requireActiveAccount(accounts.findByIdForUpdate(it.id)) }
        // 로그인 이메일은 계정을 잠근 채 바뀐다. 잠그기 전에 바뀌었으면 이전 이메일과 이 계정을 묶어 저장하지 않는다.
        if (invitedAccount != null && identities.findAccountIdsByMembershipEmail(preliminary.email) != listOf(invitedAccount.id)) {
            invitedAccountAmbiguous()
        }
        lockCompany(command.companyId)
        val actor = requireCurrentInviter(command.actorAccountId, command.companyId)
        val now = OffsetDateTime.now(clock)
        expireSameEmailIfDue(command.companyId, preliminary.email.value, now)
        if (invitations.findPendingByCompanyAndEmail(command.companyId, preliminary.email.value) != null) pendingExists()
        invitedAccount?.let { account ->
            if (membershipQueries.findActiveByAccountId(account.id) != null) activeMembershipExists()
            requests.findPendingByAccountId(account.id)?.takeIf { it.companyId == command.companyId }?.let { sameCompanyRequestExists() }
        }

        val displayName = invitedAccount?.name ?: preliminary.displayName
        val draft =
            CompanyMembershipInvitationDraft.create(
                preliminary.email.value,
                displayName,
                command.representative,
                command.positionId,
                command.proposedPositionName,
                command.message,
            )
        if (draft.proposedPositionName != null && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT !in actor.permissions) forbidden()
        val permissions = resolveGrant(command.companyId, actor.permissions, draft, command.preset, command.extraPermissionCodes)
        val generated = tokens.generateInvitationToken()
        val stored =
            try {
                invitations.insert(
                    CompanyMembershipInvitationInsertCommand(
                        command.companyId,
                        draft.email.value,
                        invitedAccount?.id,
                        displayName,
                        command.actorAccountId,
                        draft.representative,
                        draft.positionId,
                        draft.proposedPositionName,
                        draft.message,
                        permissions.toSet(),
                        generated.digest,
                        now.plus(INVITATION_VALIDITY),
                        now,
                    ),
                )
            } catch (_: PendingCompanyMembershipInvitationConflictException) {
                pendingExists()
            }
        invitedAccount?.let {
            notifications.insert(
                AccountNotificationInsertCommand(
                    setOf(it.id),
                    AccountNotificationType.COMPANY_MEMBERSHIP_INVITATION_RECEIVED,
                    stored.id,
                    now,
                ),
            )
        }
        publishMail(stored, generated.raw)
        return stored.toResult(now)
    }

    @Transactional
    override fun update(command: UpdateCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult {
        expiry.expireById(command.invitationId)
        authorization.requirePermission(command.actorAccountId, command.companyId, CompanyPermission.COMPANY_MEMBER_INVITE)
        val hint = requireCompanyInvitation(command.companyId, command.invitationId)
        hint.invitedAccountId?.let { requireActiveAccount(accounts.findByIdForUpdate(it)) }
        lockCompany(command.companyId)
        val current = requirePendingLocked(command.companyId, command.invitationId, command.expectedVersion)
        val actor = requireCurrentInviter(command.actorAccountId, command.companyId)
        val draft =
            CompanyMembershipInvitationDraft.create(
                current.invitedEmail,
                command.inviteeDisplayName,
                command.representative,
                command.positionId,
                command.proposedPositionName,
                command.message,
            )
        if (current.invitedAccountId != null && draft.displayName != current.inviteeDisplayName) invalidInput()
        val positionChanged =
            current.representative != draft.representative ||
                current.requestedPositionId != draft.positionId ||
                current.proposedPositionName != draft.proposedPositionName
        if (current.representative != draft.representative && !policy.isAdmin(actor.permissions)) representativeForbidden()
        if (positionChanged && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT !in actor.permissions) forbidden()
        val permissions =
            resolveGrant(command.companyId, actor.permissions, draft, command.preset, command.extraPermissionCodes)
        val now = OffsetDateTime.now(clock)
        if (
            !invitations.update(
                InvitationUpdateWriteCommand(
                    current.id,
                    current.version,
                    draft.displayName,
                    draft.representative,
                    draft.positionId,
                    draft.proposedPositionName,
                    draft.message,
                    now,
                ),
            )
        ) {
            stale()
        }
        invitations.replacePermissions(current.id, permissions.toSet(), now)
        return requireNotNull(invitations.findById(current.id)).toResult(now)
    }

    @Transactional
    override fun cancel(command: CancelCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult {
        expiry.expireById(command.invitationId)
        authorization.requirePermission(command.actorAccountId, command.companyId, CompanyPermission.COMPANY_MEMBER_INVITE)
        val hint = requireCompanyInvitation(command.companyId, command.invitationId)
        hint.invitedAccountId?.let { requireActiveAccount(accounts.findByIdForUpdate(it)) }
        lockCompany(command.companyId)
        val current = requirePendingLocked(command.companyId, command.invitationId, command.expectedVersion)
        requireCurrentInviter(command.actorAccountId, command.companyId)
        val now = OffsetDateTime.now(clock)
        if (!invitations.cancel(InvitationCancelWriteCommand(current.id, current.version, command.actorAccountId, now))) stale()
        return requireNotNull(invitations.findById(current.id)).toResult(now)
    }

    @Transactional
    override fun resend(command: ResendCompanyMembershipInvitationCommand): CompanyMembershipInvitationResult {
        authorization.requirePermission(command.actorAccountId, command.companyId, CompanyPermission.COMPANY_MEMBER_INVITE)
        val hint = requireCompanyInvitation(command.companyId, command.invitationId)
        hint.invitedAccountId?.let { requireActiveAccount(accounts.findByIdForUpdate(it)) }
        lockCompany(command.companyId)
        val current = requirePendingLocked(command.companyId, command.invitationId, command.expectedVersion)
        val actor = requireCurrentInviter(command.actorAccountId, command.companyId)
        requireStoredGrantCanBeSent(actor.permissions, current)
        val now = OffsetDateTime.now(clock)
        val generated = tokens.generateInvitationToken()
        if (!invitations.resend(
                InvitationResendWriteCommand(current.id, current.version, generated.digest, now.plus(INVITATION_VALIDITY), now),
            )
        ) {
            stale()
        }
        val newDeliveryVersion = current.deliveryVersion + 1L
        invitations.supersedePendingDeliveries(current.id, newDeliveryVersion)
        invitations.insertDelivery(current.id, newDeliveryVersion, now)
        val reloaded = requireNotNull(invitations.findById(current.id))
        publishMail(reloaded, generated.raw)
        return reloaded.toResult(now)
    }

    private fun resolveGrant(
        companyId: Long,
        actorPermissions: CompanyPermissionSet,
        draft: CompanyMembershipInvitationDraft,
        preset: CompanyPermissionPreset?,
        extraCodes: List<String>,
    ): CompanyPermissionSet {
        if (draft.representative) {
            if (!policy.isAdmin(actorPermissions)) representativeForbidden()
            if (membershipQueries.countActiveRepresentatives(companyId) > 0) representativeExists()
            return CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
        }
        validatePosition(companyId, draft)
        val permissions = permissionSet(preset, extraCodes)
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        if (permissions != viewer && CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE !in actorPermissions) forbidden()
        if (policy.classifyNewMembershipGrant(actorPermissions, permissions) != CompanyMembershipChangeDecision.DIRECT) forbidden()
        return permissions
    }

    private fun validatePosition(
        companyId: Long,
        draft: CompanyMembershipInvitationDraft,
    ) {
        draft.positionId?.let { id ->
            positions.findActiveById(companyId, id)?.takeIf { it.type == CompanyPositionType.CUSTOM } ?: invalidPosition()
        }
    }

    private fun permissionSet(
        preset: CompanyPermissionPreset?,
        extraCodes: List<String>,
    ): CompanyPermissionSet {
        if (extraCodes.size != extraCodes.distinct().size) invalidInput()
        val extras = extraCodes.map { code -> CompanyPermission.entries.firstOrNull { it.name == code } ?: invalidInput() }
        val base = CompanyPermissionPresetRegistry.permissionsFor(preset ?: CompanyPermissionPreset.VIEWER)
        return CompanyPermissionSet.of(base.toSet() + extras)
    }

    private fun requireStoredGrantCanBeSent(
        actorPermissions: CompanyPermissionSet,
        invitation: CompanyMembershipInvitationRecord,
    ) {
        val stored = CompanyPermissionSet.of(invitation.permissions)
        if (invitation.representative) {
            if (!policy.isAdmin(actorPermissions)) representativeForbidden()
            if (membershipQueries.countActiveRepresentatives(invitation.companyId) > 0) representativeExists()
        } else {
            val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
            if (stored != viewer && CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE !in actorPermissions) forbidden()
            if (policy.classifyNewMembershipGrant(actorPermissions, stored) != CompanyMembershipChangeDecision.DIRECT) forbidden()
        }
    }

    private fun publishMail(
        invitation: CompanyMembershipInvitationRecord,
        rawToken: String,
    ) {
        events.publishEvent(
            CompanyMembershipInvitationMailRequestedEvent(
                invitation.id,
                invitation.deliveryVersion,
                invitation.invitedEmail,
                invitation.companyName,
                invitation.inviterName,
                invitation.message,
                rawToken,
            ),
        )
    }

    private fun normalizedDraft(command: CreateCompanyMembershipInvitationCommand): CompanyMembershipInvitationDraft =
        try {
            CompanyMembershipInvitationDraft.create(
                command.email,
                command.inviteeDisplayName,
                command.representative,
                command.positionId,
                command.proposedPositionName,
                command.message,
            )
        } catch (_: Exception) {
            invalidInput()
        }

    private fun resolveInvitedAccount(email: Email): AccountRecord? {
        val matched = identities.findAccountIdsByMembershipEmail(email)
        if (matched.size > 1) invitedAccountAmbiguous()
        return matched.singleOrNull()?.let { requireActiveAccount(accounts.findById(it)) }
    }

    private fun expireSameEmailIfDue(
        companyId: Long,
        email: String,
        now: OffsetDateTime,
    ) {
        val current = invitations.findPendingByCompanyAndEmail(companyId, email) ?: return
        if (current.expiresAt <= now) invitations.expireIfDue(current.id, current.version, now)
    }

    private fun requireCurrentInviter(
        accountId: Long,
        companyId: Long,
    ) = actors.loadActive(accountId).also {
        if (it.companyId != companyId || CompanyPermission.COMPANY_MEMBER_INVITE !in it.permissions) forbidden()
    }

    private fun requirePendingLocked(
        companyId: Long,
        invitationId: Long,
        expectedVersion: Long,
    ): CompanyMembershipInvitationRecord {
        if (expectedVersion <= 0) invalidInput()
        val current = invitations.findByIdForUpdate(invitationId) ?: notFound()
        if (current.companyId != companyId) notFound()
        if (current.version != expectedVersion) stale()
        if (current.status != CompanyMembershipInvitationStatus.PENDING) stateConflict()
        return current
    }

    private fun requireCompanyInvitation(
        companyId: Long,
        invitationId: Long,
    ): CompanyMembershipInvitationRecord = invitations.findById(invitationId)?.takeIf { it.companyId == companyId } ?: notFound()

    private fun lockCompany(companyId: Long) {
        if (!membershipTransactions.lockCompany(companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
    }
}

private fun CompanyMembershipInvitationRecord.toResult(now: OffsetDateTime): CompanyMembershipInvitationResult =
    CompanyMembershipInvitationResult(
        invitationId = id,
        companyId = companyId,
        companyName = companyName,
        companyBusinessNumber = companyBusinessNumber,
        invitedEmail = invitedEmail,
        inviteeDisplayName = inviteeDisplayName,
        registeredAccount = invitedAccountId != null,
        representative = representative,
        position = positionResult(),
        role =
            kr.co.mate.mate_api.domain.companymembership.service
                .CompanyRoleResolver()
                .resolve(CompanyPermissionSet.of(permissions)),
        permissions = permissions,
        message = message,
        status =
            if (status == CompanyMembershipInvitationStatus.PENDING &&
                expiresAt <= now
            ) {
                CompanyMembershipInvitationStatus.EXPIRED
            } else {
                status
            },
        version = version,
        expiresAt = expiresAt,
        delivery =
            kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation
                .CompanyMembershipInvitationDeliveryResult(
                    deliveryVersion,
                    deliveryStatus,
                ),
        createdAt = createdAt,
        updatedAt = updatedAt,
        completedAt = completedAt,
    )

internal fun CompanyMembershipInvitationRecord.positionResult() =
    if (representative) {
        CompanyMembershipInvitationPositionResult(
            null,
            "대표자",
        )
    } else {
        CompanyMembershipInvitationPositionResult(
            requestedPositionId,
            requestedPositionName ?: proposedPositionName ?: "직급 미지정",
        )
    }

private fun CompanyPermissionSet.toCapabilities(
    policy: CompanyMembershipChangePolicy,
    representativeVacant: Boolean,
) = CompanyMembershipInvitationCapabilities(
    canInvite = CompanyPermission.COMPANY_MEMBER_INVITE in this,
    canEditPosition = CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in this,
    canManagePermissions = CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in this,
    canInviteRepresentative = policy.isAdmin(this) && representativeVacant,
)

private fun requireActiveAccount(record: AccountRecord?): AccountRecord {
    val account = record ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
    if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
    return account
}

private fun pendingExists(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.PENDING_INVITATION_EXISTS)

private fun sameCompanyRequestExists(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.SAME_COMPANY_REQUEST_EXISTS)

private fun invitedAccountAmbiguous(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVITED_ACCOUNT_AMBIGUOUS)

private fun notFound(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVITATION_NOT_FOUND)

private fun stateConflict(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVITATION_STATE_CONFLICT)

private fun stale(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.STALE_INVITATION_VERSION)

private fun representativeForbidden(): Nothing =
    throw MateException(CompanyMembershipInvitationErrorCode.REPRESENTATIVE_INVITATION_FORBIDDEN)

private fun representativeExists(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.REPRESENTATIVE_ALREADY_EXISTS)

private fun invalidPosition(): Nothing = throw MateException(CompanyMembershipInvitationErrorCode.INVALID_INVITATION_POSITION)

private fun activeMembershipExists(): Nothing = throw MateException(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)

private fun forbidden(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

private val INVITATION_VALIDITY: Duration = Duration.ofDays(7)
