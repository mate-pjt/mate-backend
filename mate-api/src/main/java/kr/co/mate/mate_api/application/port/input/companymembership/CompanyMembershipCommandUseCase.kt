package kr.co.mate.mate_api.application.port.input.companymembership

interface CompanyMembershipCommandUseCase {
    fun changePermissions(command: CompanyMembershipPermissionChangeCommand): CompanyMembershipResult

    fun changePosition(command: CompanyMembershipPositionChangeCommand): CompanyMembershipResult

    fun selfDemote(command: CompanyMembershipSelfDemotionCommand): CompanyMembershipResult

    fun leave(command: CompanyMembershipLeaveCommand): CompanyMembershipResult

    fun remove(command: CompanyMembershipRemoveCommand): CompanyMembershipResult
}
