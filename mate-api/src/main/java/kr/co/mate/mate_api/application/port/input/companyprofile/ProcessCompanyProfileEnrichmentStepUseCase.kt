package kr.co.mate.mate_api.application.port.input.companyprofile

/** 한 scheduler tick에서 stale recovery 또는 지원 source step 한 건만 처리하는 경계다. */
fun interface ProcessCompanyProfileEnrichmentStepUseCase {
    /** 한 건을 회수하거나 처리했으면 true, due 대상이 없으면 false를 반환한다. */
    fun processNext(): Boolean
}
