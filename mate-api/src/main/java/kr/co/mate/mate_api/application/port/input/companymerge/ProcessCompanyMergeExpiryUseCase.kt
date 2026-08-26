package kr.co.mate.mate_api.application.port.input.companymerge

/** 보호 기한이 끝난 원본 회사 한 곳을 즉시 사용 불가 상태로 전환한다. */
fun interface ProcessCompanyMergeExpiryUseCase {
    fun processNext(): Boolean
}
