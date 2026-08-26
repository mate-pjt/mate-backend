package kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation

/** DB에 확정된 초대 링크를 메일 서버로 보내며 발송 상태와 재발송 판단은 호출자가 맡는다. */
fun interface CompanyMembershipInvitationMailPort {
    fun send(command: SendCompanyMembershipInvitationMailCommand)
}

class SendCompanyMembershipInvitationMailCommand(
    val recipient: String,
    val companyName: String,
    val inviterName: String?,
    val message: String?,
    val rawInvitationToken: String,
) {
    override fun toString(): String =
        "SendCompanyMembershipInvitationMailCommand(" +
            "recipient=[REDACTED], companyName=[REDACTED], inviterName=[REDACTED], " +
            "message=[REDACTED], rawInvitationToken=[REDACTED])"
}
