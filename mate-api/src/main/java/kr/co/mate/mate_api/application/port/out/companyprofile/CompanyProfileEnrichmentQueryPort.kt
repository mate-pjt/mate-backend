package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import java.util.UUID

/** polling 응답에 허용된 run/step 상태만 읽는 persistence query 경계다. */
fun interface CompanyProfileEnrichmentQueryPort {
    /** run과 모든 step을 하나의 DB statement snapshot으로 읽는다. */
    fun findRun(runId: UUID): CompanyProfileEnrichmentRunResult?
}
