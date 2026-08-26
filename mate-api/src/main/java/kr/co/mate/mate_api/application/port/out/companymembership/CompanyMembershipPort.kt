package kr.co.mate.mate_api.application.port.out.companymembership

import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord

interface CompanyMembershipQueryPort {
    fun findActiveByAccountId(accountId: Long): CompanyMembershipRecord?

    fun findById(membershipId: Long): CompanyMembershipRecord?

    fun countActiveRepresentatives(companyId: Long): Int
}

interface CompanyMembershipTransactionPort : CompanyMutationLockPort {
    fun findByIdForUpdate(membershipId: Long): CompanyMembershipRecord?

    fun countActiveAdmins(companyId: Long): Int

    fun insert(command: CompanyMembershipInsertCommand): CompanyMembershipRecord

    fun replacePermissions(command: CompanyMembershipPermissionReplaceCommand): Boolean

    fun changePosition(command: CompanyMembershipPositionChangeCommand): Boolean

    fun replaceState(command: CompanyMembershipStateReplaceCommand): Boolean

    fun end(command: CompanyMembershipEndCommand): Boolean
}

interface CompanyMembershipPort :
    CompanyMembershipQueryPort,
    CompanyMembershipTransactionPort
