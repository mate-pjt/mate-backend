package kr.co.mate.mate_api.application.service.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.RejectCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestApproveCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRejectCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.companymembership.CompanyMembershipActorLoader
import kr.co.mate.mate_api.application.service.companymembership.membershiprequest.event.CompanyMembershipApprovalMailRequestedEvent
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipRequestErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
@Transactional(readOnly = true)
class CompanyMembershipRequestReviewQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val actors: CompanyMembershipActorLoader,
    private val queries: CompanyMembershipRequestReviewQueryPort,
) : CompanyMembershipRequestReviewQueryUseCase,
    CompanyMembershipRequestReviewDetailUseCase {
    private val policy = CompanyMembershipChangePolicy()
    private val roleResolver = CompanyRoleResolver()

    override fun findPage(query: CompanyMembershipRequestReviewPageQuery): CompanyMembershipRequestReviewPageResult {
        validatePage(query.page, query.size)
        val actor = authorize(query.actorAccountId, query.companyId)
        val page = queries.findPendingPage(CompanyMembershipRequestReviewPageReadQuery(query.companyId, query.page, query.size))
        val capabilities = actor.capabilities(policy)
        return CompanyMembershipRequestReviewPageResult(
            page.content.map { it.toResult(capabilities, roleResolver) },
            capabilities,
            query.page,
            query.size,
            page.totalElements,
        )
    }

    override fun get(query: CompanyMembershipRequestReviewDetailQuery): CompanyMembershipRequestReviewResult {
        val actor = authorize(query.actorAccountId, query.companyId)
        return queries.findPendingDetail(query.companyId, query.requestId)?.toResult(actor.capabilities(policy), roleResolver)
            ?: requestNotFound()
    }

    private fun authorize(
        accountId: Long,
        companyId: Long,
    ): CompanyMembershipRecord {
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW)
        return actors.loadActive(accountId).also {
            if (it.companyId != companyId || CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW !in it.permissions) forbidden()
        }
    }
}

/** 신청자 계정→회사→신청 순서로 잠근 뒤 승인·거절과 최종 소속 정보를 함께 저장한다. */
@Service
class CompanyMembershipRequestDecisionService(
    private val authorization: CompanyAuthorizationUseCase,
    private val actors: CompanyMembershipActorLoader,
    private val accounts: AccountPort,
    private val identities: SocialIdentityPort,
    private val membershipQueries: CompanyMembershipQueryPort,
    private val membershipTransactions: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val requests: CompanyMembershipRequestPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val notifications: AccountNotificationPort,
    private val clock: Clock,
    private val companies: CompanySearchQueryPort,
    private val events: ApplicationEventPublisher,
) : CompanyMembershipRequestDecisionUseCase {
    private val policy = CompanyMembershipChangePolicy()
    private val roleResolver = CompanyRoleResolver()

    @Transactional
    override fun approve(command: ApproveCompanyMembershipRequestCommand): CompanyMembershipRequestReviewResult {
        validateDecisionIdentity(command.companyId, command.requestId, command.expectedVersion)
        authorization.requirePermission(
            command.actorAccountId,
            command.companyId,
            CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
        )
        val hint = requireCompanyRequest(command.companyId, command.requestId)

        // 취소와 승인 모두 신청자 계정부터 잠가 서로 다른 처리 결과가 동시에 확정되지 않게 한다.
        val applicant = requireActiveAccount(accounts.findByIdForUpdate(hint.accountId))
        if (!membershipTransactions.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        // 신청 후 인증 회사가 생겼더라도 원본 회사에 소속을 추가하지 않도록 잠금 이후 가입 대상을 재확인한다.
        if (companies.findActiveById(command.companyId) == null) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val current = requirePendingLocked(command.companyId, command.requestId, command.expectedVersion, hint.accountId)
        val actor = requireCurrentReviewer(command.actorAccountId, command.companyId)
        if (membershipQueries.findActiveByAccountId(current.accountId) != null) {
            throw MateException(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
        }

        val approval = resolveApproval(command, current, actor)
        val now = OffsetDateTime.now(clock)
        val membership =
            try {
                membershipTransactions.insert(
                    CompanyMembershipInsertCommand(
                        accountId = current.accountId,
                        companyId = current.companyId,
                        positionId = approval.position.id,
                        permissions = approval.permissions,
                        joinedAt = now,
                        createdAt = now,
                    ),
                )
            } catch (_: ActiveCompanyMembershipConflictException) {
                throw MateException(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
            }

        // 실제 구성원 권한과 신청 처리 기록에 같은 권한 목록을 저장해 두 결과가 갈라지지 않게 한다.
        if (
            !requests.approve(
                CompanyMembershipRequestApproveCommand(
                    current.id,
                    current.version,
                    command.actorAccountId,
                    approval.representative,
                    approval.position.id,
                    membership.id,
                    approval.permissions.toSet(),
                    now,
                ),
            )
        ) {
            stale()
        }
        requests.cancelOtherPending(current.accountId, current.id, now)
        val verifiedEmail = googleEmail(current.accountId)
        verifiedEmail?.let { email ->
            invitations.cancelOtherPending(current.accountId, email.value, null, now)
        }
        notifications.insert(
            AccountNotificationInsertCommand(
                setOf(current.accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED,
                current.id,
                now,
            ),
        )
        val approved = requireNotNull(requests.findById(current.id))
        // 대기 중인 신청을 승인한 한 건만 발행하고, 소속과 앱 알림이 함께 커밋된 뒤 발송한다.
        verifiedEmail?.let { email ->
            events.publishEvent(CompanyMembershipApprovalMailRequestedEvent(approved.id, email, approved.companyName))
        }
        return approved.toReviewResult(applicant, verifiedEmail, actor.capabilities(policy), roleResolver)
    }

    @Transactional
    override fun reject(command: RejectCompanyMembershipRequestCommand): CompanyMembershipRequestReviewResult {
        validateDecisionIdentity(command.companyId, command.requestId, command.expectedVersion)
        val reason = normalizeReason(command.reason)
        authorization.requirePermission(
            command.actorAccountId,
            command.companyId,
            CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
        )
        val hint = requireCompanyRequest(command.companyId, command.requestId)

        val applicant = accounts.findByIdForUpdate(hint.accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (!membershipTransactions.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val current = requirePendingLocked(command.companyId, command.requestId, command.expectedVersion, hint.accountId)
        val actor = requireCurrentReviewer(command.actorAccountId, command.companyId)
        val now = OffsetDateTime.now(clock)
        if (!requests.reject(CompanyMembershipRequestRejectCommand(current.id, current.version, command.actorAccountId, reason, now))) {
            stale()
        }
        notifications.insert(
            AccountNotificationInsertCommand(
                setOf(current.accountId),
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_REJECTED,
                current.id,
                now,
            ),
        )
        val rejected = requireNotNull(requests.findById(current.id))
        return rejected.toReviewResult(applicant, googleEmail(current.accountId), actor.capabilities(policy), roleResolver)
    }

    private fun resolveApproval(
        command: ApproveCompanyMembershipRequestCommand,
        request: CompanyMembershipRequestRecord,
        actor: CompanyMembershipRecord,
    ): ResolvedApproval {
        if (request.requestedRepresentative && !policy.isAdmin(actor.permissions)) representativeForbidden()
        if (!request.requestedRepresentative && command.representative) {
            throw MateException(CompanyMembershipRequestErrorCode.REPRESENTATIVE_PROMOTION_FORBIDDEN)
        }
        if (command.representative) {
            if (command.positionId != null ||
                command.positionName != null ||
                command.preset != null ||
                command.extraPermissionCodes.isNotEmpty()
            ) {
                invalidInput("대표자 승인에는 직급이나 별도 권한을 지정할 수 없습니다.")
            }
            // 회사 잠금 안에서 기존 대표자를 다시 확인해 동시에 승인된 신청도 두 번째 대표자가 되지 못하게 한다.
            if (membershipQueries.countActiveRepresentatives(command.companyId) > 0) representativeExists()
            val representative = positions.findRepresentative(command.companyId) ?: invalidPosition()
            return ResolvedApproval(true, representative, CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN))
        }

        val selection = normalizePositionSelection(command.positionId, command.positionName)
        val positionChanged = request.positionSelectionChanged(selection)
        if (positionChanged && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT !in actor.permissions) forbidden()

        val permissions = resolvePermissions(command.preset, command.extraPermissionCodes)
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        if (permissions != viewer && CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE !in actor.permissions) forbidden()
        if (policy.classifyNewMembershipGrant(actor.permissions, permissions) != CompanyMembershipChangeDecision.DIRECT) forbidden()
        return ResolvedApproval(false, resolvePosition(command.companyId, selection), permissions)
    }

    private fun resolvePosition(
        companyId: Long,
        selection: PositionSelection,
    ): CompanyPositionRecord =
        when (selection) {
            is PositionSelection.Existing ->
                positions.findActiveById(companyId, selection.id)?.takeIf { it.type == CompanyPositionType.CUSTOM }
                    ?: invalidPosition()
            is PositionSelection.New ->
                positions.findActiveCustomByName(companyId, selection.name)
                    ?: try {
                        positions.insertCustom(companyId, selection.name, OffsetDateTime.now(clock))
                    } catch (_: ActiveCompanyPositionNameConflictException) {
                        positions.findActiveCustomByName(companyId, selection.name) ?: invalidPosition()
                    }
        }

    private fun resolvePermissions(
        preset: CompanyPermissionPreset?,
        extraCodes: List<String>,
    ): CompanyPermissionSet {
        if (extraCodes.size != extraCodes.distinct().size) invalidInput("중복된 추가 권한이 있습니다.")
        val extras =
            extraCodes.map { code ->
                CompanyPermission.entries.firstOrNull { it.name == code } ?: invalidInput("알 수 없는 회사 권한입니다.")
            }
        val base = CompanyPermissionPresetRegistry.permissionsFor(preset ?: CompanyPermissionPreset.VIEWER)
        return CompanyPermissionSet.of(base.toSet() + extras)
    }

    private fun requirePendingLocked(
        companyId: Long,
        requestId: Long,
        expectedVersion: Long,
        accountId: Long,
    ): CompanyMembershipRequestRecord {
        val current = requests.findByIdForUpdate(requestId) ?: requestNotFound()
        if (current.companyId != companyId || current.accountId != accountId) requestNotFound()
        if (current.version != expectedVersion) stale()
        if (current.status != CompanyMembershipRequestStatus.PENDING) stateConflict()
        return current
    }

    private fun requireCurrentReviewer(
        actorAccountId: Long,
        companyId: Long,
    ): CompanyMembershipRecord =
        actors.loadActive(actorAccountId).also {
            if (it.companyId != companyId || CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW !in it.permissions) forbidden()
        }

    private fun requireCompanyRequest(
        companyId: Long,
        requestId: Long,
    ): CompanyMembershipRequestRecord = requests.findById(requestId)?.takeIf { it.companyId == companyId } ?: requestNotFound()

    private fun googleEmail(accountId: Long) =
        identities.findByAccountIdAndProvider(accountId, SocialAuthProvider.GOOGLE)?.lastVerifiedEmail
}

private data class ResolvedApproval(
    val representative: Boolean,
    val position: CompanyPositionRecord,
    val permissions: CompanyPermissionSet,
)

private sealed interface PositionSelection {
    data class Existing(
        val id: Long,
    ) : PositionSelection

    data class New(
        val name: String,
    ) : PositionSelection
}

private fun normalizePositionSelection(
    positionId: Long?,
    positionName: String?,
): PositionSelection {
    if ((positionId == null) == (positionName == null)) invalidInput("일반 승인에는 기존 직급 또는 새 직급 하나만 지정해야 합니다.")
    if (positionId != null) {
        if (positionId <= 0L) invalidInput("직급 ID는 양수여야 합니다.")
        return PositionSelection.Existing(positionId)
    }
    return PositionSelection.New(CompanyPositionName.custom(requireNotNull(positionName)).value)
}

private fun CompanyMembershipRequestRecord.positionSelectionChanged(selection: PositionSelection): Boolean =
    when (selection) {
        is PositionSelection.Existing -> requestedPositionId != selection.id
        is PositionSelection.New -> proposedPositionName != selection.name
    }

private fun CompanyMembershipRecord.capabilities(policy: CompanyMembershipChangePolicy) =
    CompanyMembershipRequestReviewCapabilities(
        canReview = CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW in permissions,
        canEditPosition = CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in permissions,
        canManagePermissions = CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in permissions,
        canApproveRepresentative = policy.isAdmin(permissions),
    )

private fun CompanyMembershipRequestReviewReadModel.toResult(
    capabilities: CompanyMembershipRequestReviewCapabilities,
    roleResolver: CompanyRoleResolver,
): CompanyMembershipRequestReviewResult = request.toReviewResult(applicantName, googleVerifiedEmail, capabilities, roleResolver)

private fun CompanyMembershipRequestRecord.toReviewResult(
    applicant: AccountRecord,
    googleVerifiedEmail: Email?,
    capabilities: CompanyMembershipRequestReviewCapabilities,
    roleResolver: CompanyRoleResolver,
): CompanyMembershipRequestReviewResult = toReviewResult(applicant.name, googleVerifiedEmail, capabilities, roleResolver)

private fun CompanyMembershipRequestRecord.toReviewResult(
    applicantName: String?,
    googleVerifiedEmail: Email?,
    capabilities: CompanyMembershipRequestReviewCapabilities,
    roleResolver: CompanyRoleResolver,
) = CompanyMembershipRequestReviewResult(
    id,
    accountId,
    applicantName,
    googleVerifiedEmail,
    companyId,
    requestedRepresentative,
    requestedPositionId,
    requestedPositionName,
    proposedPositionName,
    message,
    status,
    version,
    rejectionReason,
    appliedRepresentative,
    appliedPositionId,
    appliedPositionName,
    appliedMembershipId,
    appliedPermissions.takeIf { it.isNotEmpty() }?.let { roleResolver.resolve(CompanyPermissionSet.of(it)) },
    appliedPermissions,
    capabilities,
    createdAt,
    updatedAt,
    completedAt,
)

private fun requireActiveAccount(record: AccountRecord?): AccountRecord {
    val account = record ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
    if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
    return account
}

private fun validatePage(
    page: Int,
    size: Int,
) {
    if (page < 0 || size !in 1..100) invalidInput("page는 0 이상, size는 1 이상 100 이하여야 합니다.")
}

private fun validateDecisionIdentity(
    companyId: Long,
    requestId: Long,
    expectedVersion: Long,
) {
    if (companyId <= 0 || requestId <= 0 || expectedVersion <= 0) invalidInput("회사·신청·version은 양수여야 합니다.")
}

private fun normalizeReason(raw: String): String {
    val reason = raw.trim()
    if (reason.isEmpty() || reason.length > 300 || reason.any(Char::isISOControl)) {
        invalidInput("거절 사유는 제어 문자 없이 1자 이상 300자 이하여야 합니다.")
    }
    return reason
}

private fun requestNotFound(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REQUEST_NOT_FOUND)

private fun stateConflict(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REQUEST_STATE_CONFLICT)

private fun stale(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.STALE_REQUEST_VERSION)

private fun representativeForbidden(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REPRESENTATIVE_APPROVAL_FORBIDDEN)

private fun representativeExists(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REPRESENTATIVE_ALREADY_EXISTS)

private fun invalidPosition(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.INVALID_REQUEST_POSITION)

private fun forbidden(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
