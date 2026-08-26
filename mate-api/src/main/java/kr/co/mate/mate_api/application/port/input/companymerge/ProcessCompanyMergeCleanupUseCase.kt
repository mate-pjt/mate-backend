package kr.co.mate.mate_api.application.port.input.companymerge

/** 문서 정리가 끝난 원본 회사 한 곳의 허용된 DB 데이터만 정리한다. */
fun interface ProcessCompanyMergeCleanupUseCase {
    fun processNext(): Boolean
}
