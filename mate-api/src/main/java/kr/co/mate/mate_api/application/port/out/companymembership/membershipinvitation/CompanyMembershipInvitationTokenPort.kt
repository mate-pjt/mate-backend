package kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation

/** 초대 링크와 로그인 후 이어보기에 쓸 비밀값을 만들고 DB에는 원문 대신 되돌릴 수 없는 비교값만 넘긴다. */
interface CompanyMembershipInvitationTokenPort {
    fun generateInvitationToken(): GeneratedCompanyMembershipInvitationToken

    fun digestInvitationToken(rawToken: String): String

    fun generateHandoffToken(): GeneratedCompanyMembershipInvitationHandoff

    fun digestHandoffToken(rawToken: String): String
}

class GeneratedCompanyMembershipInvitationToken(
    val raw: String,
    val digest: String,
) {
    override fun toString(): String = "GeneratedCompanyMembershipInvitationToken([REDACTED])"
}

class GeneratedCompanyMembershipInvitationHandoff(
    val raw: String,
    val digest: String,
) {
    override fun toString(): String = "GeneratedCompanyMembershipInvitationHandoff([REDACTED])"
}
