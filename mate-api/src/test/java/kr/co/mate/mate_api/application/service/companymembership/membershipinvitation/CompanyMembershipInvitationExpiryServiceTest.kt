package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMembershipInvitationExpiryServiceTest {
    private val memberships = mock(CompanyMembershipTransactionPort::class.java)
    private val invitations = mock(CompanyMembershipInvitationPort::class.java)
    private val service = CompanyMembershipInvitationExpiryService(memberships, invitations, CLOCK)

    @Test
    fun `expiry by id ignores a future invitation and closes a due invitation under company lock`() {
        val future = invitation(NOW.plusMinutes(1))
        val due = invitation(NOW.minusMinutes(1))
        `when`(invitations.findById(INVITATION_ID)).thenReturn(future, due)
        `when`(memberships.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(due)

        service.expireById(INVITATION_ID)
        verify(memberships, never()).lockCompany(COMPANY_ID)

        service.expireById(INVITATION_ID)
        verify(invitations).expireIfDue(INVITATION_ID, 1L, NOW)
    }

    @Test
    fun `expiry by token ignores unknown digest and rechecks a due invitation after locking`() {
        val due = invitation(NOW.minusMinutes(1))
        `when`(invitations.findByTokenDigest("missing")).thenReturn(null)
        `when`(invitations.findByTokenDigest("digest")).thenReturn(due)
        `when`(memberships.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(due)

        service.expireByTokenDigest("missing")
        service.expireByTokenDigest("digest")

        verify(invitations).expireIfDue(INVITATION_ID, 1L, NOW)
    }

    @ParameterizedTest
    @ValueSource(strings = ["ID", "TOKEN"])
    fun expire_atExactDeadline_expiresUnderCompanyLock(entry: String) {
        val due = invitation(NOW)
        `when`(memberships.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(invitations.findByIdForUpdate(INVITATION_ID)).thenReturn(due)
        if (entry == "ID") {
            `when`(invitations.findById(INVITATION_ID)).thenReturn(due)
            service.expireById(INVITATION_ID)
        } else {
            `when`(invitations.findByTokenDigest("digest")).thenReturn(due)
            service.expireByTokenDigest("digest")
        }

        val ordered = org.mockito.Mockito.inOrder(memberships, invitations)
        ordered.verify(memberships).lockCompany(COMPANY_ID)
        ordered.verify(invitations).findByIdForUpdate(INVITATION_ID)
        ordered.verify(invitations).expireIfDue(INVITATION_ID, 1L, NOW)
    }

    private fun invitation(expiresAt: OffsetDateTime): CompanyMembershipInvitationRecord {
        val record = mock(CompanyMembershipInvitationRecord::class.java)
        `when`(record.id).thenReturn(INVITATION_ID)
        `when`(record.companyId).thenReturn(COMPANY_ID)
        `when`(record.status).thenReturn(CompanyMembershipInvitationStatus.PENDING)
        `when`(record.version).thenReturn(1L)
        `when`(record.expiresAt).thenReturn(expiresAt)
        return record
    }

    private companion object {
        const val INVITATION_ID = 3L
        const val COMPANY_ID = 2L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}
