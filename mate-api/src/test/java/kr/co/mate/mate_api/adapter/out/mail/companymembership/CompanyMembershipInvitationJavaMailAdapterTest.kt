package kr.co.mate.mate_api.adapter.out.mail.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender

class CompanyMembershipInvitationJavaMailAdapterTest {
    private val mailSender = mock(JavaMailSender::class.java)
    private val adapter =
        CompanyMembershipInvitationJavaMailAdapter(
            mailSender = mailSender,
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

        val captor = ArgumentCaptor.forClass(SimpleMailMessage::class.java)
        verify(mailSender).send(captor.capture())
        val message = captor.value

        assertThat(message.to).containsExactly("invitee@example.com")
        assertThat(message.text)
            .contains("http://localhost:3000/auth/company/invitations#token=raw-secret-token")
            .doesNotContain("?token=raw-secret-token")
        assertThat(command.toString())
            .doesNotContain("invitee@example.com", "Mate Company", "Inviter", "함께 일해요", "raw-secret-token")
    }
}
