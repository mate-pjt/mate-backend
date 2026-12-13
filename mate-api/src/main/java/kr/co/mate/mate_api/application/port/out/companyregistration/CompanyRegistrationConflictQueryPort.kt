package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus

/** 등록 제안의 미인증 회사 충돌과 요청자 소속·권한 사실을 읽는 경계다. */
fun interface CompanyRegistrationConflictQueryPort {
    fun find(query: FindCompanyRegistrationConflictQuery): CompanyRegistrationConflictReadModel?
}

/** 증명서 확인 화면을 열기 전에 같은 사업자번호의 인증 회사 존재 여부를 확인한다. */
fun interface VerifiedCompanyRegistrationQueryPort {
    fun exists(businessNumber: BusinessNumber): Boolean
}

/** 로그인 사용자가 현재 이용 중인 회사와 문서 관리·회사 정보 편집 권한을 읽는 경계다. */
fun interface CurrentCompanyRegistrationContextQueryPort {
    /** 현재 소속이 없으면 null을 반환하고 삭제된 회사는 조회하지 않는다. */
    fun find(accountId: Long): CurrentCompanyRegistrationContextReadModel?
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

/** 증명서 번호와 비교할 현재 회사의 최소 식별값과 회사 인증·업종 변경 권한이다. */
data class CurrentCompanyRegistrationContextReadModel(
    val companyId: Long,
    val companyName: String,
    val businessNumber: BusinessNumber,
    val verificationStatus: CompanyVerificationStatus,
    val canManageVerification: Boolean,
    val hasRegistrationHistory: Boolean,
    val canEditCompanyInformation: Boolean = false,
) {
    override fun toString(): String = "CurrentCompanyRegistrationContextReadModel(companyId=$companyId, values=[REDACTED])"
}
