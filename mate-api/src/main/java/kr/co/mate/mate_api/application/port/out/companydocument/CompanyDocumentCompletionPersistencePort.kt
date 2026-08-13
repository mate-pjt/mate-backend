package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadFailureCode
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.OffsetDateTime
import java.util.UUID

/** current 또는 replacement candidate의 권한 있는 완료 조회와 짧은 원자적 상태 전이를 제공한다. */
interface CompanyDocumentCompletionPersistencePort {
    /** 미귀속 current/candidate 또는 귀속 회사 candidate를 완료할 권한까지 함께 확인한다. */
    fun findCompletionCandidate(query: CompanyDocumentCompletionQuery): CompanyDocumentCompletionCandidate?

    /** UPLOAD_READY를 OCR_PENDING으로 조건부 전환하면서 OCR job 한 건을 같은 transaction에 만든다. */
    fun confirmAndEnqueue(command: ConfirmCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord?

    /** UPLOAD_READY를 REUPLOAD_REQUIRED로 조건부 전환하고 안전한 실패 코드만 저장한다. */
    fun rejectIntegrity(command: RejectCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord?
}

/** 완료할 문서 version을 인증된 Account의 처리 권한 범위에서 찾는 조건이다. */
data class CompanyDocumentCompletionQuery(
    val accountId: Long,
    val documentId: UUID,
    val versionId: UUID,
)

/** 외부 HEAD 전에 읽는 기대 metadata와 private object 위치다. */
data class CompanyDocumentCompletionCandidate(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
    val upload: CompanyDocumentUpload,
    val storageLocation: CompanyDocumentStorageLocation,
    val uploadSessionExpiresAt: OffsetDateTime,
) {
    /** 파일명·checksum·bucket·key를 진단 문자열에서 숨긴다. */
    override fun toString(): String =
        "CompanyDocumentCompletionCandidate(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, status=$status, metadata=[REDACTED])"
}

/** HEAD로 검증된 불변 object version과 OCR job 식별자를 원자적 확정에 전달한다. */
class ConfirmCompanyDocumentUploadCommand(
    val query: CompanyDocumentCompletionQuery,
    val sha256: String,
    val contentType: String,
    val sizeBytes: Long,
    val storageVersionId: CompanyDocumentStorageVersionId,
    val storageEncryption: CompanyDocumentStorageEncryption,
    val storageUploadedAt: OffsetDateTime,
    val confirmedAt: OffsetDateTime,
    val ocrJobId: UUID,
) {
    /** object version ID를 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "ConfirmCompanyDocumentUploadCommand(query=$query, contentType=$contentType, sizeBytes=$sizeBytes, " +
            "storageEncryption=$storageEncryption, confirmedAt=$confirmedAt, checksumAndStorageIdentity=[REDACTED])"
}

/** 영구적인 upload metadata 불일치를 안전한 분류로 상태에 반영한다. */
data class RejectCompanyDocumentUploadCommand(
    val query: CompanyDocumentCompletionQuery,
    val failureCode: CompanyDocumentUploadFailureCode,
    val failedAt: OffsetDateTime,
)

/** 완료 경쟁 뒤 최종 DB 상태를 저장소 내부 정보 없이 애플리케이션에 돌려준다. */
data class CompanyDocumentCompletionRecord(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val status: CompanyDocumentVersionStatus,
)
