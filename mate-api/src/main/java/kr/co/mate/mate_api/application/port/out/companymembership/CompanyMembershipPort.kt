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

    /**
     * 승인되어 소속 반영을 마친 ACTIVE 구성원 중 현재 모든 회사 leaf를 가진 관리자 수를 센다.
     * 같은 회사 이어받기 검토의 기존 구성원은 APPROVED 초안도 최종화 전에는 가입 반영이 아니므로 제외한다.
     * 검토 snapshot 밖 소속, 다른 회사 합치기의 원본 소속과 완료 후 승인 소속은 제외하지 않는다.
     * 변경 허용 판단에는 회사 잠금 안에서 호출하고, 화면 안내용 조회는 이후 변경으로 달라질 수 있다.
     *
     * @param companyId 관리자 유지 여부를 확인할 회사의 양수 ID
     * @return 반영된 활성 관리자 수. 0이면 현재 반영된 관리자가 없다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 회사 ID가 양수가 아닌 경우 입력 오류
     */
    fun countActiveAdmins(companyId: Long): Int

    /**
     * 한 소속이 떠난 뒤에도 회사에 남는 관리자 수를 [countActiveAdmins]와 같은 기준으로 센다.
     *
     * 떠나는 소속은 검토 대상이라 원래 세지 않는 경우도 있어, 전체 수에서 하나를 빼지 않고 그 소속을 빼고 센다.
     *
     * @param companyId 관리자 유지 여부를 확인할 회사의 양수 ID
     * @param membershipId 떠나려는 소속
     * @return 그 소속을 뺀 활성 관리자 수. 0이면 떠날 수 없다.
     */
    fun countActiveAdminsExcept(
        companyId: Long,
        membershipId: Long,
    ): Int

    fun insert(command: CompanyMembershipInsertCommand): CompanyMembershipRecord

    fun replacePermissions(command: CompanyMembershipPermissionReplaceCommand): Boolean

    fun changePosition(command: CompanyMembershipPositionChangeCommand): Boolean

    fun replaceState(command: CompanyMembershipStateReplaceCommand): Boolean

    fun end(command: CompanyMembershipEndCommand): Boolean
}

interface CompanyMembershipPort :
    CompanyMembershipQueryPort,
    CompanyMembershipTransactionPort
