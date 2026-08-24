package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName

/** 회사 최초 소속을 대표자로 만들지, 사용자가 확인한 일반 직급으로 만들지를 나타낸다. */
data class CompanyRegistrationPositionSelection(
    val representative: Boolean,
    val positionName: CompanyPositionName,
)
