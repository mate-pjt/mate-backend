package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCurrent
import java.time.OffsetDateTime

/** capability stable aggregate·typed history·provenance만 소유하는 persistence port다. */
interface CompanyProfileCapabilityEffectivePersistencePort {
    /** 최초 반영과 reactivation을 구분하도록 active·inactive aggregate와 열린 history version을 읽는다. */
    fun findAll(companyId: Long): List<CompanyProfileCapabilityCurrent>

    /** 빈 capability family의 report 후보를 AUTO_INITIAL aggregate와 ADD history로 저장한다. */
    fun insertInitial(
        companyId: Long,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    )

    /** canonical 값이 같은 report observation을 현재 열린 history version에 연결한다. */
    fun addProvenance(
        current: CompanyProfileCapabilityCurrent,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    )
}
