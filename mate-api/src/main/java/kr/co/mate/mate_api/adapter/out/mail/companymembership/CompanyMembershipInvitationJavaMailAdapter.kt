package kr.co.mate.mate_api.adapter.out.mail.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.stereotype.Component

/** 초대 내용을 일반 텍스트 메일로 만들고 비밀 token은 브라우저가 서버에 자동 전송하지 않는 URL # 뒤에만 둔다. */
@Component
class CompanyMembershipInvitationJavaMailAdapter(
    private val mailSender: JavaMailSender,
    private val mailProperties: CompanyMembershipInvitationMailProperties,
    private val httpProperties: AuthenticationHttpProperties,
) : CompanyMembershipInvitationMailPort {
    override fun send(command: SendCompanyMembershipInvitationMailCommand) {
        val link = "${httpProperties.frontendOrigin}$INVITATION_ROUTE#token=${command.rawInvitationToken}"
        mailSender.send(
            SimpleMailMessage().apply {
                from = mailProperties.from
                setTo(command.recipient)
                subject = "[Mate] ${command.companyName} 팀 초대"
                text =
                    buildString {
                        appendLine("${command.companyName}에서 Mate 팀원으로 초대했습니다.")
                        command.inviterName?.let { appendLine("초대한 사람: $it") }
                        command.message?.let {
                            appendLine()
                            appendLine(it)
                        }
                        appendLine()
                        appendLine("7일 안에 아래 링크에서 초대를 확인해 주세요.")
                        append(link)
                    }
            },
        )
    }

    private companion object {
        const val INVITATION_ROUTE = "/auth/company/invitations"
    }
}
