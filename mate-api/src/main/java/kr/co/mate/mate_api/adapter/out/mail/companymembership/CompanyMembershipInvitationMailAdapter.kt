package kr.co.mate.mate_api.adapter.out.mail.companymembership

import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.SendCompanyMembershipInvitationMailCommand
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.springframework.stereotype.Component

/** 초대 내용을 일반 텍스트 메일로 만들고 비밀 token은 브라우저가 서버에 자동 전송하지 않는 URL # 뒤에만 둔다. */
@Component
class CompanyMembershipInvitationMailAdapter(
    private val transport: MailTransport,
    private val composer: MimeMailComposer,
    private val mailProperties: CompanyMembershipInvitationMailProperties,
    private val httpProperties: AuthenticationHttpProperties,
) : CompanyMembershipInvitationMailPort {
    /**
     * @param command 저장이 확정된 초대의 수신처·안내 문구·비밀 링크 재료
     * MIME 작성과 전송 실패는 원문·cause 없는 예외로 전달해 기존 호출자가 발송 결과를 기록하도록 한다.
     */
    override fun send(command: SendCompanyMembershipInvitationMailCommand) {
        val link = "${httpProperties.frontendOrigin}$INVITATION_ROUTE#token=${command.rawInvitationToken}"
        val text =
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
        val message =
            composer.compose(
                from = mailProperties.from,
                recipient = command.recipient,
                subject = "[Mate] ${command.companyName} 팀 초대",
                text = text,
            )
        transport.submit(message).requireAccepted()
    }

    private companion object {
        const val INVITATION_ROUTE = "/auth/company/invitations"
    }
}
