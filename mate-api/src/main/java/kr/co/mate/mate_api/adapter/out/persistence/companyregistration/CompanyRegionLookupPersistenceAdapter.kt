package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.LocalDate

/** 현재 지역 마스터와 검증된 지역명 색인에서 회사 주소의 시작 부분과 일치하는 후보를 찾는다. */
@Repository
class CompanyRegionLookupPersistenceAdapter(
    private val dsl: DSLContext,
    private val candidateReader: CompanyRegionAddressCandidateReader,
) : CompanyRegionLookupPort {
    /** 주소 중간의 우연한 문자열은 제외하고 전체 주소가 지역명과 같거나 `지역명 + 공백`으로 시작할 때만 반환한다. */
    override fun findAddressPrefixCandidates(
        normalizedAddress: String,
        referenceDate: LocalDate,
    ): List<CompanyAddressRegionCandidate> = candidateReader.find(dsl, normalizedAddress, referenceDate)
}
