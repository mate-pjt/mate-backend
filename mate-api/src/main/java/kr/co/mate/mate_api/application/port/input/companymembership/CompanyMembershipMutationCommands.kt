package kr.co.mate.mate_api.application.port.input.companymembership

data class CompanyMembershipPermissionChangeCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val expectedVersion: Long,
    val permissionCodes: List<String>,
)

data class CompanyMembershipPositionChangeCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val expectedVersion: Long,
    val positionId: Long,
)

data class CompanyMembershipSelfDemotionCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val expectedVersion: Long,
    val permissionCodes: List<String>,
    val positionId: Long? = null,
)
