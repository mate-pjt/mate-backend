package kr.co.mate.mate_api.application.port.input.companydocument

/** 만료된 soft-deleted 회사 문서 한 건의 저장 객체와 상세 metadata를 purge한다. */
fun interface ProcessCompanyDocumentPurgeUseCase {
    fun processNext(): Boolean
}
