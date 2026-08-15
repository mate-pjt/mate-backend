package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.AuthoritativeReportSnapshotProcessedFact

/** authoritative snapshot CAS transaction 안에서 durable projection job을 기록하는 경계다. */
fun interface CompanyProfileReportProjectionJobPort {
    /** snapshot별 job과 enqueue 시점의 활성 등록 회사 ID upper bound를 멱등 기록한다. */
    fun record(fact: AuthoritativeReportSnapshotProcessedFact)
}
