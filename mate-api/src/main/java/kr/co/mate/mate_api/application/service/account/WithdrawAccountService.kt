package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountWithdrawalPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDeparturePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionClearOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.OffsetDateTime

/** 소속 승인과 같은 순서로 계정과 회사를 잠그고 탈퇴 전체를 한 번에 확정한다. */
@Service
class WithdrawAccountService(
    private val accounts: AccountPort,
    private val sessions: AccountLoginSessionPort,
    private val memberships: CompanyMembershipPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val requests: CompanyMembershipRequestPort,
    private val connections: AccountBusinessConnectionPersistencePort,
    private val documents: CompanyDocumentDeletionPersistencePort,
    private val withdrawal: AccountWithdrawalPort,
    private val memberDeparture: CompanyMergeMemberDeparturePort,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) : WithdrawAccountUseCase {
    private val transaction = TransactionTemplate(transactionManager)

    override fun withdraw(principal: AccountPrincipal) {
        val accountId = principal.accountId
        repeat(3) {
            val finished =
                try {
                    transaction.execute { status ->
                        // 로그인 완료와 같은 인증 시도 → 계정 → 세션 순서로 잠근다.
                        withdrawal.deleteLoginAttempts(accountId)
                        if (!accounts.lockActiveAccount(accountId)) {
                            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
                        }
                        // 계정을 기다리는 동안 완료된 콜백은 계정을 놓은 뒤 처음부터 정리해야 잠금 순서가 뒤집히지 않는다.
                        if (withdrawal.hasLoginAttempts(accountId)) {
                            status.setRollbackOnly()
                            return@execute false
                        }
                        withdrawLocked(principal)
                        true
                    }
                } catch (_: PessimisticLockingFailureException) {
                    // 서류 자동 확인 등과 서로 기다려 DB가 탈퇴를 중단한 경우다. 모두 되돌아갔으므로 처음부터 다시 한다.
                    false
                }
            if (finished == true) return
        }
        // 로그인이나 다른 작업과 계속 겹쳐 모두 되돌린 경우에는 소속 여부와 관계없이 다시 시도할 수 있다.
        throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    private fun withdrawLocked(principal: AccountPrincipal) {
        val accountId = principal.accountId
        val session = sessions.findByIdForUpdate(principal.loginSessionId)
        val hint = memberships.findActiveByAccountId(accountId)
        if (hint != null) {
            withdrawal.lockBusinessIdentity(hint.companyId)
            if (!memberships.lockCompany(hint.companyId)) conflict()
        }
        // 신청·초대가 DB 시계로 방금 생성돼도 취소 시각이 생성 시각보다 이르지 않도록 한다.
        val now = maxOf(OffsetDateTime.now(clock), withdrawal.databaseNow())
        if (session == null ||
            session.id != principal.loginSessionId ||
            session.clientType != AuthClientType.WEB ||
            session.accountId != accountId ||
            session.revokedAt != null ||
            session.refreshTokenDigest == null ||
            session.refreshExpiresAt <= now
        ) {
            throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        }
        if (memberships.findActiveByAccountId(accountId)?.id != hint?.id) conflict()
        if (hint != null) leaveCompany(accountId, hint.companyId, hint.id, now)

        requests.cancelAllPending(accountId, now)
        when (connections.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(accountId, now))) {
            AccountBusinessConnectionClearOutcome.NotConnected, is AccountBusinessConnectionClearOutcome.Cleared -> Unit
            else -> conflict()
        }
        withdrawal.lockPersonalDocuments(accountId).forEach { documentId ->
            val result = documents.delete(DeleteCompanyDocumentPersistenceCommand(accountId, documentId))
            if (result !is CompanyDocumentDeletionOutcome.Deleted) conflict()
        }
        if (!withdrawal.withdraw(accountId, now)) conflict()
        events.publishEvent(WithdrawnPhotoCleanupRequested())
    }

    private fun leaveCompany(
        accountId: Long,
        companyId: Long,
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val member = memberships.findByIdForUpdate(membershipId) ?: conflict()
        if (member.accountId != accountId || member.companyId != companyId || member.status != CompanyMembershipStatus.ACTIVE) conflict()
        val lastMember = !withdrawal.hasOtherMembers(companyId, accountId)
        if (withdrawal.isMembershipLocked(companyId, membershipId, lastMember)) {
            throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
        memberDeparture.removeFromMemberReview(membershipId, now)
        val endedAt = maxOf(now, member.joinedAt, member.updatedAt)
        val command = CompanyMembershipEndCommand(member.id, member.version, CompanyMembershipStatus.LEFT, endedAt, accountId, endedAt)
        if (!memberships.end(command)) conflict()
        if (lastMember) {
            if (!withdrawal.deactivateCompany(companyId, endedAt)) conflict()
            invitations.cancelPendingByCompany(companyId, accountId, endedAt)
            // 서류 자동 확인과 겹치면 기다리지 않고 모두 되돌려 사용자가 다시 시도하게 한다.
            if (!withdrawal.eraseClosedCompanyRecords(companyId, endedAt)) throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        } else if (memberships.countActiveAdmins(companyId) == 0) {
            // 같은 트랜잭션의 소속 종료도 함께 되돌린다.
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
    }

    private fun conflict(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
}
