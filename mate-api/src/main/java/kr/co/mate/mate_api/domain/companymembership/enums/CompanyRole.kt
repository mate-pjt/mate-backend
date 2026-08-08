package kr.co.mate.mate_api.domain.companymembership.enums

enum class CompanyRole {
    ADMIN,
    AGENT,
    VIEWER,
    ;

    fun includes(requiredRole: CompanyRole): Boolean =
        when (this) {
            ADMIN -> true
            AGENT -> requiredRole == AGENT || requiredRole == VIEWER
            VIEWER -> requiredRole == VIEWER
        }
}
