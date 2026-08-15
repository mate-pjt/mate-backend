package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCurrent
import java.time.OffsetDateTime

/** certification stable aggregate·typed history·provenance만 소유하는 persistence port다. */
interface CompanyProfileCertificationEffectivePersistencePort {
    /** 최초 반영과 reactivation을 구분하도록 active·inactive aggregate와 열린 history version을 읽는다. */
    fun findAll(companyId: Long): List<CompanyProfileCertificationCurrent>

    /** 빈 certification family의 report 후보를 AUTO_INITIAL aggregate와 ADD history로 저장한다. */
    fun insertInitial(
        companyId: Long,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    )

    /** 동일 certification observation을 현재 열린 history version에 연결한다. */
    fun addProvenance(
        current: CompanyProfileCertificationCurrent,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    )
}
