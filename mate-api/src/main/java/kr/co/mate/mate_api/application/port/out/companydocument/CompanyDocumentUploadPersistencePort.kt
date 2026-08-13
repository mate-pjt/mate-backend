package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 최초 회사 문서와 v1을 한 transaction으로 저장하고 멱등 요청을 조회하는 영속성 경계다. */
interface CompanyDocumentUploadPersistencePort {
    /** 동시 unique race를 포함해 같은 업로더·멱등 키가 있으면 저장된 결과로 수렴한다. */
    fun createOrFind(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord

    /** 만료된 PUT URL을 남은 session 안에서 다시 발급할 수 있도록 최신 발급 시각을 원자적으로 갱신한다. */
    fun renewUploadUrl(command: RenewCompanyDocumentUploadUrlCommand): CompanyDocumentUploadRecord?
}

/** DB에 저장할 최초 문서·version 식별자, 비공개 저장 위치와 수명주기다. */
data class InitialCompanyDocumentSaveCommand(
    val documentId: UUID,
    val versionId: UUID,
    val uploaderAccountId: Long,
    val idempotencyKey: UUID,
    val upload: CompanyDocumentUpload,
    val storageLocation: CompanyDocumentStorageLocation,
    val uploadUrlIssuedAt: OffsetDateTime,
    val uploadUrlExpiresAt: OffsetDateTime,
    val uploadSessionExpiresAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
) {
    /** 파일명·저장 위치·checksum을 로그에 노출하지 않는다. */
    override fun toString(): String =
        "InitialCompanyDocumentSaveCommand(documentId=$documentId, versionId=$versionId, " +
            "uploaderAccountId=$uploaderAccountId, idempotencyKey=$idempotencyKey, metadata=[REDACTED])"
}

/** UPLOAD_READY version의 PUT URL 발급 시각과 만료 시각을 갱신한다. */
data class RenewCompanyDocumentUploadUrlCommand(
    val versionId: UUID,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
)

/** DB에서 조회한 최초 문서와 v1의 멱등 비교·응답용 read model이다. */
data class CompanyDocumentUploadRecord(
    val documentId: UUID,
    val versionId: UUID,
    val versionNumber: Int,
    val uploaderAccountId: Long,
    val idempotencyKey: UUID,
    val status: CompanyDocumentVersionStatus,
    val upload: CompanyDocumentUpload,
    val storageLocation: CompanyDocumentStorageLocation,
    val uploadUrlIssuedAt: OffsetDateTime,
    val uploadUrlExpiresAt: OffsetDateTime,
    val uploadSessionExpiresAt: OffsetDateTime,
    val replacesVersionId: UUID? = null,
) {
    /** 저장 위치·파일명·checksum이 진단 문자열에 포함되지 않게 한다. */
    override fun toString(): String =
        "CompanyDocumentUploadRecord(documentId=$documentId, versionId=$versionId, " +
            "versionNumber=$versionNumber, uploaderAccountId=$uploaderAccountId, status=$status, metadata=[REDACTED])"
}

/** Account에 이미 다른 ACTIVE 사업자등록증 series가 있을 때 영속성 adapter가 알리는 충돌이다. */
class ActiveCompanyDocumentSeriesConflictException(
    cause: Throwable,
) : RuntimeException("active company document conflict", cause)
