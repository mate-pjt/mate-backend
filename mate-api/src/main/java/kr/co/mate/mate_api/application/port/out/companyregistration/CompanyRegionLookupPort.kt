package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import java.time.LocalDate

/** 회사 주소 맨 앞과 일치하는 현재 지역 마스터 후보를 조회한다. */
fun interface CompanyRegionLookupPort {
    /** 기준일에 유효한 지역명만 대상으로 주소의 시작 부분과 정확한 단어 경계로 일치하는 후보를 반환한다. */
    fun findAddressPrefixCandidates(
        normalizedAddress: String,
        referenceDate: LocalDate,
    ): List<CompanyAddressRegionCandidate>
}
