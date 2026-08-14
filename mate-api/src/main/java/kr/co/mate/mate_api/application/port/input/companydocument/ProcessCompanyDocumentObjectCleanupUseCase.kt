package kr.co.mate.mate_api.application.port.input.companydocument

/** OCR job과 독립된 scheduler가 source·managed·promotion cleanup을 한 건씩 처리하는 입력 경계다. */
fun interface ProcessCompanyDocumentObjectCleanupUseCase {
    fun processNext(): Boolean
}
