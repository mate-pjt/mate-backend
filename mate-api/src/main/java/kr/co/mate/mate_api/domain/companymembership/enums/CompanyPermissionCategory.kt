package kr.co.mate.mate_api.domain.companymembership.enums

/** 구성원 권한을 화면에 표시할 때 사용하는 한 단계 분류다. */
enum class CompanyPermissionCategory(
    val displayName: String,
    val displayOrder: Int,
) {
    COMPANY_INFORMATION("회사 정보", 1),
    MEMBER_MANAGEMENT("직원 관리", 2),
    COMPANY_VERIFICATION_AND_MERGE("회사 인증·합치기", 3),
}
