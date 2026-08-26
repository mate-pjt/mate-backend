package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber

/** 등록 제안의 미인증 회사 충돌과 요청자 소속·권한 사실을 읽는 경계다. */
fun interface CompanyRegistrationConflictQueryPort {
    fun find(query: FindCompanyRegistrationConflictQuery): CompanyRegistrationConflictReadModel?
}

/** 증명서 확인 화면을 열기 전에 같은 사업자번호의 인증 회사 존재 여부를 확인한다. */
fun interface VerifiedCompanyRegistrationQueryPort {
    fun exists(businessNumber: BusinessNumber): Boolean
}

/** 사업자번호와 현재 사용자만으로 충돌 조회 범위를 제한한다. */
data class FindCompanyRegistrationConflictQuery(
    val accountId: Long,
    val businessNumber: BusinessNumber,
)

/** application 정책이 허용 선택을 계산하는 데 필요한 최소 DB 사실이다. */
data class CompanyRegistrationConflictReadModel(
    val existingCompanyId: Long,
    val existingCompanyName: String,
    val activeMembershipCompanyId: Long?,
    val canManageVerification: Boolean,
) {
    override fun toString(): String = "CompanyRegistrationConflictReadModel(existingCompanyId=$existingCompanyId, values=[REDACTED])"
}
