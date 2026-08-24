package kr.co.mate.mate_api.domain.companymembership.enums

/** 권한 선택을 시작할 때 제공하는 고정 등급 이름이다. 실제 권한은 별도 집합으로 저장한다. */
enum class CompanyPermissionPreset {
    ADMIN,
    AGENT,
    VIEWER,
}
