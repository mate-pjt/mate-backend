package kr.co.mate.mate_api.domain.companymembership.enums

/** 저장 값이 아니라 실제 permission set에서 계산해 기존 API에 표시하는 호환 등급이다. */
enum class CompanyRole {
    ADMIN,
    AGENT,
    VIEWER,
}
