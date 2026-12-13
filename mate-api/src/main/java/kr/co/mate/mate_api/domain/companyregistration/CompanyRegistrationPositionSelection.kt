package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName

/** 최초 가입 시 직급을 선택하거나, 지정한 회사의 현재 직급을 그대로 유지한다. */
sealed interface CompanyRegistrationPosition {
    data class KeepCurrent(
        val companyId: Long,
    ) : CompanyRegistrationPosition {
        init {
            require(companyId > 0L) { "Current company ID must be positive" }
        }
    }
}

/** 회사 최초 소속을 대표자로 만들지, 사용자가 확인한 일반 직급으로 만들지를 나타낸다. */
data class CompanyRegistrationPositionSelection(
    val representative: Boolean,
    val positionName: CompanyPositionName,
) : CompanyRegistrationPosition
