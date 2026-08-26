package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class CompanyMembershipInvitationMailRequestedListenerTest {
    private val transaction = mock(CompanyMembershipInvitationMailDeliveryTransaction::class.java)
    private val mail = mock(CompanyMembershipInvitationMailPort::class.java)
    private val listener = CompanyMembershipInvitationMailRequestedListener(transaction, mail, CLOCK)

    @Test
    fun `claim failure after commit never turns successful invitation HTTP into failure`() {
        doThrow(IllegalStateException("db unavailable")).`when`(transaction).claim(3L, 1L, NOW)

        listener.on(event())

        verify(mail, never()).send(anyMail())
        verify(transaction, never()).complete(3L, 1L, CompanyMembershipInvitationMailStatus.FAILED, NOW)
    }

    @Test
    fun `smtp failure records failed for the claimed delivery`() {
        `when`(transaction.claim(3L, 1L, NOW)).thenReturn(true)
        doThrow(IllegalStateException("smtp unavailable")).`when`(mail).send(anyMail())

        listener.on(event())

        verify(transaction).complete(3L, 1L, CompanyMembershipInvitationMailStatus.FAILED, NOW)
    }

    @Test
    fun `status recording failure is contained after smtp and leaves resend recovery path`() {
        `when`(transaction.claim(3L, 1L, NOW)).thenReturn(true)
        doNothing().`when`(mail).send(anyMail())
        doThrow(IllegalStateException("db unavailable"))
            .`when`(transaction)
            .complete(3L, 1L, CompanyMembershipInvitationMailStatus.SENT, NOW)

        listener.on(event())

        verify(mail).send(anyMail())
        verify(transaction).complete(3L, 1L, CompanyMembershipInvitationMailStatus.SENT, NOW)
    }

    @Test
    fun `delivery transaction delegates claim and terminal status to the persistence boundary`() {
        val invitations = mock(CompanyMembershipInvitationPort::class.java)
        val delivery = CompanyMembershipInvitationMailDeliveryTransaction(invitations)
        `when`(invitations.claimDelivery(3L, 1L, NOW)).thenReturn(true)

        val claimed = delivery.claim(3L, 1L, NOW)
        delivery.complete(3L, 1L, CompanyMembershipInvitationMailStatus.SENT, NOW)

        assertThat(claimed)
            .isTrue()
        verify(invitations).claimDelivery(3L, 1L, NOW)
        verify(invitations).completeDelivery(3L, 1L, CompanyMembershipInvitationMailStatus.SENT, NOW)
    }

    private fun event() =
        CompanyMembershipInvitationMailRequestedEvent(
            3L,
            1L,
            "recipient@example.com",
            "메이트",
            "관리자",
            "초대합니다",
            "raw-token",
        )

    private fun anyMail(): SendCompanyMembershipInvitationMailCommand {
        any<SendCompanyMembershipInvitationMailCommand>()
        return SendCompanyMembershipInvitationMailCommand("placeholder@example.com", "placeholder", null, null, "placeholder-token")
    }

    private companion object {
        val NOW = java.time.OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    }
}
