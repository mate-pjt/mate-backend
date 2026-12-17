package kr.co.mate.mate_api.adapter.out.mail.companymembership

import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipApprovalMailPort
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import org.springframework.stereotype.Component

/** 팀 초대와 같은 발신 주소에서 소속 승인 결과를 일반 텍스트로 안내한다. */
@Component
class CompanyMembershipApprovalMailAdapter(
    private val transport: MailTransport,
    private val composer: MimeMailComposer,
    private val mailProperties: CompanyMembershipInvitationMailProperties,
) : CompanyMembershipApprovalMailPort {
    override fun send(
        recipient: Email,
        companyName: String,
    ) {
        val message =
            composer.compose(
                from = mailProperties.from,
                recipient = recipient.value,
                subject = "[Mate] 회사 소속 신청이 승인됐어요",
                text = "${companyName}의 관리자가 소속 신청을 승인했어요.\nMate에서 내 소속 정보를 확인해 주세요.",
            )
        transport.submit(message).requireAccepted()
    }
}
