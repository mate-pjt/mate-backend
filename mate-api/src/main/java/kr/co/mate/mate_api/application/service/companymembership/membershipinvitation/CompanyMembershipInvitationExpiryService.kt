package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 이어진 작업이 실패하더라도 이미 기한이 지난 초대는 만료로 남도록 별도의 짧은 DB 작업으로 확정한다. */
@Service
class CompanyMembershipInvitationExpiryService(
    private val memberships: CompanyMembershipTransactionPort,
    private val invitations: CompanyMembershipInvitationPort,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun expireById(invitationId: Long) {
        val hint = invitations.findById(invitationId) ?: return
        if (hint.status != CompanyMembershipInvitationStatus.PENDING || hint.expiresAt > OffsetDateTime.now(clock)) return
        if (!memberships.lockCompany(hint.companyId)) return
        val current = invitations.findByIdForUpdate(invitationId) ?: return
        val now = OffsetDateTime.now(clock)
        if (current.status == CompanyMembershipInvitationStatus.PENDING && current.expiresAt <= now) {
            invitations.expireIfDue(current.id, current.version, now)
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun expireByTokenDigest(tokenDigest: String) {
        invitations.findByTokenDigest(tokenDigest)?.let { expireByIdInCurrentTransaction(it.id, it.companyId) }
    }

    private fun expireByIdInCurrentTransaction(
        invitationId: Long,
        companyId: Long,
    ) {
        if (!memberships.lockCompany(companyId)) return
        val current = invitations.findByIdForUpdate(invitationId) ?: return
        val now = OffsetDateTime.now(clock)
        if (current.status == CompanyMembershipInvitationStatus.PENDING && current.expiresAt <= now) {
            invitations.expireIfDue(current.id, current.version, now)
        }
    }
}
