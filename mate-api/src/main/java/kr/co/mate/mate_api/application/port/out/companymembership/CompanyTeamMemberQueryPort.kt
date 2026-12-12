package kr.co.mate.mate_api.application.port.out.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.LocalDate
import java.time.OffsetDateTime

/** 활성 소속과 활성 계정의 회사 범위 팀원 정보를 읽는다. */
interface CompanyTeamMemberQueryPort {
    /**
     * @param query 대상 회사와 0 기반 페이지 범위
     * @return 팀원 페이지와 전체 개수. 계정 선택 입력의 미등록 값은 각각 null
     */
    fun findPage(query: CompanyTeamMemberPageReadQuery): CompanyTeamMemberPageReadModel

    /**
     * @param companyId 조회할 회사
     * @param membershipId 회사 안의 대상 소속
     * @return 활성 팀원. 다른 회사이거나 조회 대상이 아니면 null
     */
    fun findById(
        companyId: Long,
        membershipId: Long,
    ): CompanyTeamMemberReadModel?
}

data class CompanyTeamMemberPageReadQuery(
    val companyId: Long,
    val page: Int,
    val size: Int,
)

data class CompanyTeamMemberPageReadModel(
    val content: List<CompanyTeamMemberReadModel>,
    val totalElements: Long,
)

/** 팀원의 계정 선택 입력 정보를 포함하며 두 미등록 값은 각각 null이다. */
data class CompanyTeamMemberReadModel(
    val membershipId: Long,
    val accountId: Long,
    val displayName: String?,
    val contactEmail: String,
    val profileImageUrl: String?,
    val birthDate: LocalDate?,
    val mobilePhone: String?,
    val positionId: Long,
    val positionName: String,
    val positionType: CompanyPositionType,
    val permissions: CompanyPermissionSet,
    val joinedAt: OffsetDateTime,
    val lastLoginAt: OffsetDateTime?,
    val version: Long,
) {
    /**
     * 계정 선택 입력 정보가 진단 문자열에 노출되지 않게 한다.
     * @return 식별자와 개인정보 비공개 표시만 포함한 진단 문자열
     */
    override fun toString(): String = "CompanyTeamMemberReadModel(membershipId=$membershipId, accountId=$accountId, profile=[REDACTED])"
}

fun interface CompanyPermissionRecipientQueryPort {
    fun findActiveAccountIdsWithPermission(
        companyId: Long,
        permission: CompanyPermission,
    ): Set<Long>
}
