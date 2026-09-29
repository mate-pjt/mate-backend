package kr.co.mate.mate_api.application.service.companymembership.membershipinvitation.event

import kr.co.mate.mate_api.adapter.out.mail.companymembership.CompanyMembershipInvitationMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionReason
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@ExtendWith(OutputCaptureExtension::class)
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

    @ParameterizedTest
    @EnumSource(MailSubmissionOutcome::class)
    @DisplayName("실제 초대 Adapter의 SES 결과는 선점한 발송 번호에 SENT 또는 FAILED로 기록하며 재제출하지 않는다")
    fun on_sesOutcome_recordsClaimedDeliveryOnce(
        outcome: MailSubmissionOutcome,
        output: CapturedOutput,
    ) {
        val sequence = mutableListOf<String>()
        `when`(transaction.claim(3L, 1L, NOW)).thenAnswer {
            sequence.add("claimed")
            true
        }
        val reason =
            when (outcome) {
                MailSubmissionOutcome.ACCEPTED -> null
                MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED -> MailSubmissionReason.SES_THROTTLED
                MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED -> MailSubmissionReason.SES_ACCESS_DENIED
                MailSubmissionOutcome.UNKNOWN -> MailSubmissionReason.SES_RESULT_UNKNOWN
            }
        val adapter =
            adapter(
                MailTransport {
                    sequence.add("submitted")
                    MailSubmissionResult(outcome, reason)
                },
            )

        CompanyMembershipInvitationMailRequestedListener(transaction, adapter, CLOCK).on(event())

        val expected =
            if (outcome == MailSubmissionOutcome.ACCEPTED) {
                CompanyMembershipInvitationMailStatus.SENT
            } else {
                CompanyMembershipInvitationMailStatus.FAILED
            }
        assertThat(sequence).containsExactly("claimed", "submitted")
        verify(transaction).claim(3L, 1L, NOW)
        verify(transaction).complete(3L, 1L, expected, NOW)
        verifyNoMoreInteractions(transaction)
        assertThat(output.all).doesNotContain("recipient@example.com", "raw-token")
    }

    @Test
    @DisplayName("이미 선점된 초대 발송 번호는 실제 Adapter와 전송 경계에 도달하지 않는다")
    fun on_claimRefused_doesNotSubmitOrRecord() {
        var submissions = 0
        val adapter =
            adapter(
                MailTransport {
                    submissions++
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
                },
            )
        `when`(transaction.claim(3L, 1L, NOW)).thenReturn(false)

        CompanyMembershipInvitationMailRequestedListener(transaction, adapter, CLOCK).on(event())

        assertThat(submissions).isZero()
        verify(transaction).claim(3L, 1L, NOW)
        verifyNoMoreInteractions(transaction)
    }

    private fun adapter(transport: MailTransport): CompanyMembershipInvitationMailAdapter =
        CompanyMembershipInvitationMailAdapter(
            transport,
            MimeMailComposer(CLOCK),
            CompanyMembershipInvitationMailProperties("sender@example.invalid"),
            AuthenticationHttpProperties(
                frontendOrigin = "https://frontend.example.invalid",
                allowedFrontendOrigins = listOf("https://frontend.example.invalid"),
                refreshCookieSecure = true,
                refreshOriginRequired = true,
            ),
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
