package kr.co.mate.mate_api.application.port.input.companydocument

/** scheduler가 due OCR job 또는 소진된 stale lease 한 건씩 처리하는 입력 경계다. */
fun interface ProcessCompanyDocumentOcrUseCase {
    fun processNext(): Boolean
}
