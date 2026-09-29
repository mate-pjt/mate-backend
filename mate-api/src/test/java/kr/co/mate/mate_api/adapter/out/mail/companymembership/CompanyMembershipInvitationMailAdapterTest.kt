package kr.co.mate.mate_api.adapter.out.mail.companymembership

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.PreparedMail
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Properties

class CompanyMembershipInvitationMailAdapterTest {
    private val submitted = mutableListOf<PreparedMail>()
    private val transport =
        MailTransport { message ->
            submitted.add(message)
            MailSubmissionResult(MailSubmissionOutcome.ACCEPTED)
        }
    private val clock = Clock.fixed(Instant.parse("2026-09-06T00:00:00Z"), ZoneOffset.UTC)
    private val composer = MimeMailComposer(clock)
    private val adapter =
        CompanyMembershipInvitationMailAdapter(
            transport = transport,
            composer = composer,
            mailProperties = CompanyMembershipInvitationMailProperties(from = "mate@example.com"),
            httpProperties =
                AuthenticationHttpProperties(
                    frontendOrigin = "http://localhost:3000",
                    allowedFrontendOrigins = listOf("http://localhost:3000"),
                    refreshCookieSecure = false,
                    refreshOriginRequired = false,
                ),
        )

    @Test
    fun `raw token is delivered only in the fixed Web route fragment`() {
        val command =
            SendCompanyMembershipInvitationMailCommand(
                recipient = "invitee@example.com",
                companyName = "Mate Company",
                inviterName = "Inviter",
                message = "함께 일해요",
                rawInvitationToken = "raw-secret-token",
            )
        adapter.send(
            command,
        )

        val prepared = submitted.single()
        val message = MimeMessage(Session.getInstance(Properties()), prepared.copyMimeBytes().inputStream())
        assertThat(prepared.from).isEqualTo("mate@example.com")
        assertThat(prepared.recipient).isEqualTo("invitee@example.com")
        assertThat(message.from.map { it.toString() }).containsExactly(prepared.from)
        assertThat(message.allRecipients.map { it.toString() }).containsExactly(prepared.recipient)
        assertThat(message.subject).isEqualTo("[Mate] Mate Company 팀 초대")
        assertThat(message.content.toString())
            .contains("Mate Company에서 Mate 팀원으로 초대했습니다.", "초대한 사람: Inviter", "함께 일해요", "7일 안에")
            .contains("http://localhost:3000/auth/company/invitations#token=raw-secret-token")
            .doesNotContain("?token=raw-secret-token")
        assertThat(message.contentType).containsIgnoringCase("charset=UTF-8")
        assertThat(prepared.toString()).doesNotContain("invitee@example.com", "raw-secret-token")
        assertThat(command.toString())
            .doesNotContain("invitee@example.com", "Mate Company", "Inviter", "함께 일해요", "raw-secret-token")
    }
}
