package kr.co.mate.mate_api.application.port.input.companymembership

interface CompanyMembershipCommandUseCase {
    fun create(command: CompanyMembershipCreateCommand): CompanyMembershipResult

    fun changeRole(command: CompanyMembershipRoleChangeCommand): CompanyMembershipResult

    fun leave(command: CompanyMembershipLeaveCommand): CompanyMembershipResult

    fun remove(command: CompanyMembershipRemoveCommand): CompanyMembershipResult
}
