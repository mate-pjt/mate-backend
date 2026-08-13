package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import java.time.OffsetDateTime
import java.util.UUID

/** 문서 row lock 아래에서 교체 권한·멱등성·단일 후보를 함께 판정하는 영속성 경계다. */
fun interface CompanyDocumentReplacementPersistencePort {
    fun createOrFindCandidate(command: CompanyDocumentReplacementSaveCommand): CompanyDocumentReplacementOutcome
}

/** 새 후보 version의 식별자와 private upload session 정보를 전달한다. */
data class CompanyDocumentReplacementSaveCommand(
    val documentId: UUID,
    val versionId: UUID,
    val replacesVersionId: UUID,
    val uploaderAccountId: Long,
    val idempotencyKey: UUID,
    val upload: CompanyDocumentUpload,
    val storageLocation: CompanyDocumentStorageLocation,
    val uploadUrlIssuedAt: OffsetDateTime,
    val uploadUrlExpiresAt: OffsetDateTime,
    val uploadSessionExpiresAt: OffsetDateTime,
    val createdAt: OffsetDateTime,
) {
    override fun toString(): String =
        "CompanyDocumentReplacementSaveCommand(documentId=$documentId, versionId=$versionId, " +
            "replacesVersionId=$replacesVersionId, uploaderAccountId=$uploaderAccountId, " +
            "idempotencyKey=$idempotencyKey, metadata=[REDACTED])"
}

/** 외부에는 존재 여부를 숨기면서 404와 두 종류의 409를 구분한다. */
sealed interface CompanyDocumentReplacementOutcome {
    data class Accepted(
        val record: CompanyDocumentUploadRecord,
    ) : CompanyDocumentReplacementOutcome

    data object NotFound : CompanyDocumentReplacementOutcome

    data object StaleCurrent : CompanyDocumentReplacementOutcome

    data object CandidateConflict : CompanyDocumentReplacementOutcome

    data object IdempotencyConflict : CompanyDocumentReplacementOutcome
}
