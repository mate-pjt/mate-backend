package kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest

import kr.co.mate.mate_api.domain.common.vo.Email

interface CompanyMembershipRequestReviewQueryPort {
    fun findPendingPage(query: CompanyMembershipRequestReviewPageReadQuery): CompanyMembershipRequestReviewPageReadModel

    fun findPendingDetail(
        companyId: Long,
        requestId: Long,
    ): CompanyMembershipRequestReviewReadModel?
}

data class CompanyMembershipRequestReviewPageReadQuery(
    val companyId: Long,
    val page: Int,
    val size: Int,
) {
    val offset: Int = Math.multiplyExact(page, size)
}

data class CompanyMembershipRequestReviewPageReadModel(
    val content: List<CompanyMembershipRequestReviewReadModel>,
    val totalElements: Long,
)

data class CompanyMembershipRequestReviewReadModel(
    val request: CompanyMembershipRequestRecord,
    val applicantName: String?,
    val googleVerifiedEmail: Email?,
)
