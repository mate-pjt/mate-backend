package kr.co.mate.mate_api.application.port.input.companyregistration

/** due 나라장터 보강 job 또는 만료 lease 한 건만 처리해 외부 API 부하를 제한한다. */
fun interface ProcessAccountBusinessConnectionEnrichmentUseCase {
    fun processNext(): Boolean
}
