package kr.co.mate.mate_api.domain.companyregistration

/** 사업자등록증명 확인 결과가 새 회사를 만들었는지 기존 미인증 회사를 인증했는지 구분한다. */
enum class CompanyRegistrationMode {
    CREATED,
    CONVERTED,
}
