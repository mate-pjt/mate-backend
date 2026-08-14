package kr.co.mate.mate_api.application.port.input.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.util.UUID

/** 권한 있는 Account가 direct upload한 current/candidate private object를 OCR 대기로 확정한다. */
fun interface CompleteCompanyDocumentUploadUseCase {
    /** 같은 문서 version의 중복 완료 요청은 하나의 OCR_PENDING 결과로 수렴한다. */
    fun complete(command: CompleteCompanyDocumentUploadCommand): CompleteCompanyDocumentUploadResult
}

/** 인증 Account와 완료할 문서·version 식별자를 애플리케이션 경계로 전달한다. */
data class CompleteCompanyDocumentUploadCommand(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
)

/** 외부 저장 위치나 checksum 없이 확정된 회사 문서 상태만 반환한다. */
data class CompleteCompanyDocumentUploadResult(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
)
