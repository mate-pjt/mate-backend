package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber

/** 관리자 조회를 만들거나 결과를 반영할 때 회사와 그 시점의 사업자번호를 함께 잠그는 저장 경계다. */
fun interface CompanyProfileEnrichmentRunTargetPort {
    /** 삭제되지 않은 회사를 잠그고 조회 생성과 결과 반영 동안 바뀌지 않을 사업자번호를 반환한다. */
    fun lockBusinessNumber(companyId: Long): BusinessNumber?
}
