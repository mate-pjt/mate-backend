package kr.co.mate.mate_api.application.port.input.companymembership

data class CompanyMembershipRemoveCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val expectedVersion: Long,
)
