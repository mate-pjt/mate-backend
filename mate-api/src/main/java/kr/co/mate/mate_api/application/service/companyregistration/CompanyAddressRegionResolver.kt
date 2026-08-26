package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionSelectionPolicy
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

/** 회사 주소를 현재 지역 마스터의 가장 구체적인 단일 지역 ID로 바꾼다. */
@Component
class CompanyAddressRegionResolver(
    private val lookupPort: CompanyRegionLookupPort,
    private val clock: Clock,
) {
    private val selectionPolicy = CompanyAddressRegionSelectionPolicy()

    /** 주소 공백을 정리한 뒤 시작 부분과 일치하는 현재 지역 후보가 하나로 확정될 때만 ID를 반환한다. */
    fun resolve(baseAddress: String?): Long? {
        val normalizedAddress = selectionPolicy.normalizeAddress(baseAddress) ?: return null
        val candidates = lookupPort.findAddressPrefixCandidates(normalizedAddress, LocalDate.now(clock))
        return selectionPolicy.select(candidates)
    }
}
