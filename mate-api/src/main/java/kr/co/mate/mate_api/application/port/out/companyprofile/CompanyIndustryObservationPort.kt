package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import java.time.OffsetDateTime
import java.util.UUID

/** NARA step의 ordered 관측을 append-only로 저장하는 경계다. */
fun interface CompanyIndustryObservationWritePort {
    /** 한 step에서 준비한 bounded 관측을 provider 순서대로 append한다. */
    fun insertAll(command: InsertCompanyIndustryObservationsCommand): List<CompanyIndustryObservation>
}

/** 가입 확정 흐름이 완료된 SIGNUP run의 동결 관측만 읽도록 제한하는 경계다. */
fun interface CompanyIndustryObservationReadPort {
    /** COMPLETED SIGNUP run의 SUCCESS NARA step 관측만 반환한다. */
    fun findSuccessfulRun(runId: UUID): List<CompanyIndustryObservation>
}

/** 한 fenced step의 전체 관측을 동일 observedAt으로 저장하는 명령이다. */
data class InsertCompanyIndustryObservationsCommand(
    val runId: UUID,
    val stepId: UUID,
    val observedAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
    val observations: List<CompanyIndustryObservationCandidate>,
) {
    init {
        require(observations.isNotEmpty() && observations.size <= 2000) { "Industry observations must be bounded" }
        require(observations.map(CompanyIndustryObservationCandidate::registrationOrder).distinct().size == observations.size) {
            "Industry observation order must be unique"
        }
    }
}
