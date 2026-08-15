package kr.co.mate.mate_api.application.port.input.companyprofile

/** 한 scheduler tick에서 report fan-out stale recovery 또는 bounded page 한 건만 처리한다. */
fun interface ProcessCompanyProfileReportProjectionPageUseCase {
    /** 한 건을 회수하거나 처리했으면 true, due job이 없으면 false를 반환한다. */
    fun processNext(): Boolean
}
