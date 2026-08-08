package kr.co.mate.mate_api.application.port.out.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord

interface CompanyMembershipPort {
    fun lockCompany(companyId: Long): Boolean

    fun findActiveByAccountId(accountId: Long): CompanyMembershipRecord?

    fun findById(membershipId: Long): CompanyMembershipRecord?

    fun findByIdForUpdate(membershipId: Long): CompanyMembershipRecord?

    fun countActiveAdmins(companyId: Long): Int

    fun insert(command: CompanyMembershipInsertCommand): CompanyMembershipRecord

    fun changeRole(command: CompanyMembershipRoleChangeCommand): Boolean

    fun end(command: CompanyMembershipEndCommand): Boolean
}
