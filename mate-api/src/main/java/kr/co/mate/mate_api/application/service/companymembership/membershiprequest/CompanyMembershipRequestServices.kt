package kr.co.mate.mate_api.application.service.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CancelCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationAvailability
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCompanyResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.MyCompanyMembershipRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.MyCompanyMembershipRequestQueryUseCase
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPermissionRecipientQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestCancelCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.PendingCompanyMembershipRequestConflictException
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.entity.CompanyMembershipRequestDraft
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipInvitationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipRequestErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 신청자와 대상 회사 정보를 조합해 신청 화면이 한 번에 사용할 준비 정보를 만든다. */
@Service
@Transactional(readOnly = true)
class CompanyMembershipApplicationContextService(
    private val accounts: AccountPort,
    private val identities: SocialIdentityPort,
    private val memberships: CompanyMembershipQueryPort,
    private val requests: CompanyMembershipRequestPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val companies: CompanySearchQueryPort,
    private val positions: CompanyPositionPort,
    private val clock: Clock,
) : CompanyMembershipApplicationContextUseCase {
    override fun get(query: CompanyMembershipApplicationContextQuery): CompanyMembershipApplicationContextResult {
        val account = requireActiveAccount(accounts.findById(query.accountId))
        val company = companies.findActiveById(query.companyId) ?: throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val googleIdentity = identities.findByAccountIdAndProvider(query.accountId, SocialAuthProvider.GOOGLE)
        val availability =
            when {
                googleIdentity?.lastVerifiedEmail == null -> CompanyMembershipApplicationAvailability.GOOGLE_VERIFIED_EMAIL_REQUIRED
                memberships.findActiveByAccountId(query.accountId) != null ->
                    CompanyMembershipApplicationAvailability.ACTIVE_MEMBERSHIP_EXISTS
                requests.findPendingByAccountId(query.accountId) != null ->
                    CompanyMembershipApplicationAvailability.PENDING_REQUEST_EXISTS
                googleIdentity
                    ?.lastVerifiedEmail
                    ?.let {
                        invitations.findPendingByCompanyAndEmail(query.companyId, it.value)
                    }?.expiresAt
                    ?.isAfter(OffsetDateTime.now(clock)) == true ->
                    CompanyMembershipApplicationAvailability.PENDING_INVITATION_EXISTS
                else -> CompanyMembershipApplicationAvailability.AVAILABLE
            }
        return CompanyMembershipApplicationContextResult(
            accountName = account.name,
            googleVerifiedEmail = googleIdentity?.lastVerifiedEmail,
            company = company.toResult(),
            positions =
                positions
                    .findAllActive(query.companyId)
                    .filter { it.type == CompanyPositionType.CUSTOM }
                    .map { CompanyMembershipRequestPositionResult(it.id, it.name) },
            availability = availability,
        )
    }
}

/** 소속 신청의 생성·취소 transaction을 account 잠금 순서와 상태 규칙으로 조율한다. */
@Service
class CompanyMembershipRequestCommandService(
    private val accounts: AccountPort,
    private val identities: SocialIdentityPort,
    private val memberships: CompanyMembershipQueryPort,
    private val membershipTransactions: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val requests: CompanyMembershipRequestPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val notificationRecipients: CompanyPermissionRecipientQueryPort,
    private val notifications: AccountNotificationPort,
    private val clock: Clock,
    private val companies: CompanySearchQueryPort,
) : CompanyMembershipRequestCommandUseCase {
    @Transactional
    override fun create(command: CreateCompanyMembershipRequestCommand): CompanyMembershipRequestResult {
        val draft = normalizedDraft(command)

        // 같은 계정의 회사 확정 흐름이 겹치지 않도록 account를 먼저 잠그고 현재 자격을 다시 확인한다.
        requireActiveAccount(accounts.findByIdForUpdate(command.accountId))
        val verifiedEmail = requireGoogleVerifiedEmail(command.accountId)
        if (memberships.findActiveByAccountId(command.accountId) != null) {
            throw MateException(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
        }
        if (requests.findPendingByAccountId(command.accountId) != null) pendingExists()

        // 대상 회사를 잠근 뒤 기존 직급을 선택한 신청만 회사·직급 소속을 검증한다.
        if (!membershipTransactions.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        // 인증 회사 생성과 공유하는 회사 잠금 이후 조회해 숨겨진 원본 회사 ID로의 직접 신청을 막는다.
        if (companies.findActiveById(command.companyId) == null) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val now = OffsetDateTime.now(clock)
        invitations.findPendingByCompanyAndEmail(command.companyId, verifiedEmail.value)?.let { invitation ->
            if (invitation.expiresAt > now) {
                throw MateException(CompanyMembershipInvitationErrorCode.PENDING_INVITATION_EXISTS)
            }
            invitations.expireIfDue(invitation.id, invitation.version, now)
        }
        draft.requestedPositionId?.let { requireJoinablePosition(command.companyId, it) }

        val inserted =
            try {
                requests.insert(
                    CompanyMembershipRequestInsertCommand(
                        accountId = command.accountId,
                        companyId = command.companyId,
                        requestedRepresentative = draft.requestedRepresentative,
                        requestedPositionId = draft.requestedPositionId,
                        proposedPositionName = draft.proposedPositionName,
                        message = draft.message,
                        createdAt = now,
                    ),
                )
            } catch (_: PendingCompanyMembershipRequestConflictException) {
                pendingExists()
            }
        val recipients =
            notificationRecipients.findActiveAccountIdsWithPermission(
                command.companyId,
                CompanyPermission.COMPANY_MEMBERSHIP_REQUEST_REVIEW,
            )
        notifications.insert(
            AccountNotificationInsertCommand(
                recipients,
                AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_RECEIVED,
                inserted.id,
                now,
            ),
        )
        return inserted.toResult()
    }

    @Transactional
    override fun cancel(command: CancelCompanyMembershipRequestCommand): CompanyMembershipRequestResult {
        if (command.requestId <= 0L || command.expectedVersion <= 0L) invalidInput()
        val hint = requests.findById(command.requestId) ?: notFound()
        if (hint.accountId != command.accountId) notFound()

        // 승인과 취소가 경쟁해도 신청자 계정 다음 신청 순서로 잠가 한 가지 처리 결과만 남긴다.
        requireActiveAccount(accounts.findByIdForUpdate(command.accountId))
        val current = requests.findByIdForUpdate(command.requestId) ?: notFound()
        if (current.accountId != command.accountId) notFound()
        if (current.version != command.expectedVersion) stale()
        if (current.status != CompanyMembershipRequestStatus.PENDING) stateConflict()
        val canceledAt = OffsetDateTime.now(clock)
        if (!requests.cancel(CompanyMembershipRequestCancelCommand(current.id, current.version, canceledAt))) stale()
        return requireNotNull(requests.findById(current.id)).toResult()
    }

    private fun normalizedDraft(command: CreateCompanyMembershipRequestCommand): CompanyMembershipRequestDraft =
        try {
            CompanyMembershipRequestDraft.create(
                command.representative,
                command.positionId,
                command.proposedPositionName,
                command.message,
            )
        } catch (_: IllegalArgumentException) {
            invalidInput()
        }

    private fun requireGoogleVerifiedEmail(accountId: Long): Email {
        val identity = identities.findByAccountIdAndProvider(accountId, SocialAuthProvider.GOOGLE)
        return identity?.lastVerifiedEmail ?: run {
            throw MateException(CompanyMembershipRequestErrorCode.GOOGLE_VERIFIED_EMAIL_REQUIRED)
        }
    }

    private fun requireJoinablePosition(
        companyId: Long,
        positionId: Long,
    ) {
        val position = positions.findActiveById(companyId, positionId)
        if (position == null || position.type != CompanyPositionType.CUSTOM) {
            throw MateException(CompanyMembershipRequestErrorCode.INVALID_REQUEST_POSITION)
        }
    }
}

/** 본인의 PENDING 신청을 우선하고 없으면 가장 최근 종료 신청을 반환한다. */
@Service
@Transactional(readOnly = true)
class MyCompanyMembershipRequestQueryService(
    private val requests: CompanyMembershipRequestPort,
) : MyCompanyMembershipRequestQueryUseCase {
    override fun get(query: MyCompanyMembershipRequestQuery): CompanyMembershipRequestResult =
        (requests.findPendingByAccountId(query.accountId) ?: requests.findLatestByAccountId(query.accountId) ?: notFound()).toResult()
}

private fun requireActiveAccount(record: AccountRecord?): AccountRecord {
    val account = record ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
    if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
        throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
    }
    return account
}

private fun CompanySearchRowReadModel.toResult() =
    CompanyMembershipRequestCompanyResult(
        companyId,
        companyName,
        businessNumber,
        baseAddress,
        verificationStatus,
        maskedRepresentativeName,
        primaryIndustryName,
    )

private fun CompanyMembershipRequestRecord.toResult() =
    CompanyMembershipRequestResult(
        requestId = id,
        company =
            CompanyMembershipRequestCompanyResult(
                companyId,
                companyName,
                businessNumber,
                baseAddress,
                verificationStatus,
                maskedRepresentativeName,
                primaryIndustryName,
            ),
        requestedRepresentative = requestedRepresentative,
        requestedPositionId = requestedPositionId,
        requestedPositionName = requestedPositionName,
        proposedPositionName = proposedPositionName,
        message = message,
        status = status,
        version = version,
        rejectionReason = rejectionReason,
        appliedRepresentative = appliedRepresentative,
        appliedPositionId = appliedPositionId,
        appliedPositionName = appliedPositionName,
        appliedMembershipId = appliedMembershipId,
        appliedRole = appliedPermissions.takeIf { it.isNotEmpty() }?.let { CompanyRoleResolver().resolve(CompanyPermissionSet.of(it)) },
        appliedPermissions = appliedPermissions,
        createdAt = createdAt,
        updatedAt = updatedAt,
        completedAt = completedAt,
    )

private fun pendingExists(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.PENDING_REQUEST_EXISTS)

private fun notFound(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REQUEST_NOT_FOUND)

private fun stateConflict(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.REQUEST_STATE_CONFLICT)

private fun stale(): Nothing = throw MateException(CompanyMembershipRequestErrorCode.STALE_REQUEST_VERSION)

private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
