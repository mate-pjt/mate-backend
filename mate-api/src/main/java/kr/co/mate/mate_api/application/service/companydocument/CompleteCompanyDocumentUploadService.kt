package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionCandidate
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionRecord
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.ConfirmCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RejectCompanyDocumentUploadCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadFailureCode
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** 저장소 HEAD를 transaction 밖에서 수행하고 검증 성공만 OCR job과 함께 원자적으로 확정한다. */
@Service
class CompleteCompanyDocumentUploadService(
    private val persistencePort: CompanyDocumentCompletionPersistencePort,
    private val storagePort: CompanyDocumentStoragePort,
    private val clock: Clock,
) : CompleteCompanyDocumentUploadUseCase {
    /** 소유권·session·object metadata를 확인하며 중복·동시 완료를 하나의 상태로 수렴시킨다. */
    override fun complete(command: CompleteCompanyDocumentUploadCommand): CompleteCompanyDocumentUploadResult {
        val query = CompanyDocumentCompletionQuery(command.accountId, command.documentId, command.versionId)
        val candidate =
            persistencePort.findCompletionCandidate(query)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)
        terminalResult(candidate)?.let { return it }
        if (!candidate.uploadSessionExpiresAt.isAfter(OffsetDateTime.now(clock))) {
            throw MateException(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }

        return when (val inspection = storagePort.inspectUploadedObject(candidate.storageLocation)) {
            CompanyDocumentObjectInspection.Missing -> throw integrityFailure()
            is CompanyDocumentObjectInspection.Found -> completeInspected(query, candidate, inspection)
        }
    }

    /** HEAD 결과가 기대 계약과 같으면 확정하고, 다르면 재업로드 상태와 정확한 version 삭제를 시도한다. */
    private fun completeInspected(
        query: CompanyDocumentCompletionQuery,
        candidate: CompanyDocumentCompletionCandidate,
        inspection: CompanyDocumentObjectInspection.Found,
    ): CompleteCompanyDocumentUploadResult {
        if (!matchesExpectedUpload(candidate, inspection)) {
            val rejected =
                persistencePort.rejectIntegrity(
                    RejectCompanyDocumentUploadCommand(
                        query,
                        CompanyDocumentUploadFailureCode.UPLOAD_INTEGRITY_MISMATCH,
                        OffsetDateTime.now(clock),
                    ),
                ) ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)
            if (rejected.status == CompanyDocumentVersionStatus.OCR_PENDING) {
                return rejected.toResult()
            }
            if (rejected.status.isOcrAccepted()) return rejected.toResult()
            deleteRejectedVersion(candidate, inspection)
            throw integrityFailure()
        }

        val confirmedAt = OffsetDateTime.now(clock)
        if (!candidate.uploadSessionExpiresAt.isAfter(confirmedAt)) {
            throw MateException(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        val confirmed =
            persistencePort.confirmAndEnqueue(
                ConfirmCompanyDocumentUploadCommand(
                    query = query,
                    sha256 = candidate.upload.sha256,
                    contentType = requireNotNull(inspection.contentType),
                    sizeBytes = inspection.sizeBytes,
                    storageVersionId = requireNotNull(inspection.versionId),
                    storageEncryption = requireNotNull(inspection.encryption),
                    storageUploadedAt = requireNotNull(inspection.uploadedAt),
                    confirmedAt = confirmedAt,
                    ocrJobId = UUID.randomUUID(),
                ),
            ) ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)
        return when (confirmed.status) {
            CompanyDocumentVersionStatus.OCR_PENDING -> confirmed.toResult()
            CompanyDocumentVersionStatus.OCR_PROCESSING,
            CompanyDocumentVersionStatus.OCR_RETRY_WAIT,
            CompanyDocumentVersionStatus.OCR_FAILED,
            CompanyDocumentVersionStatus.OCR_SUCCEEDED,
            CompanyDocumentVersionStatus.VERIFICATION_PENDING,
            CompanyDocumentVersionStatus.VERIFICATION_FAILED,
            CompanyDocumentVersionStatus.VERIFICATION_REJECTED,
            CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
            CompanyDocumentVersionStatus.VERIFIED,
            -> confirmed.toResult()
            CompanyDocumentVersionStatus.REUPLOAD_REQUIRED -> throw integrityFailure()
            CompanyDocumentVersionStatus.UPLOAD_READY,
            CompanyDocumentVersionStatus.REPLACED,
            CompanyDocumentVersionStatus.DELETED,
            CompanyDocumentVersionStatus.PURGED,
            -> throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }
    }

    /** 중복 완료는 저장소를 다시 조회하지 않고 이미 확정된 OCR_PENDING 결과를 반환한다. */
    private fun terminalResult(candidate: CompanyDocumentCompletionCandidate): CompleteCompanyDocumentUploadResult? =
        when (candidate.status) {
            CompanyDocumentVersionStatus.OCR_PENDING -> candidate.toResult()
            CompanyDocumentVersionStatus.OCR_PROCESSING,
            CompanyDocumentVersionStatus.OCR_RETRY_WAIT,
            CompanyDocumentVersionStatus.OCR_FAILED,
            CompanyDocumentVersionStatus.OCR_SUCCEEDED,
            CompanyDocumentVersionStatus.VERIFICATION_PENDING,
            CompanyDocumentVersionStatus.VERIFICATION_FAILED,
            CompanyDocumentVersionStatus.VERIFICATION_REJECTED,
            CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
            CompanyDocumentVersionStatus.VERIFIED,
            -> candidate.toResult()
            CompanyDocumentVersionStatus.REUPLOAD_REQUIRED -> throw integrityFailure()
            CompanyDocumentVersionStatus.UPLOAD_READY -> null
            CompanyDocumentVersionStatus.REPLACED,
            CompanyDocumentVersionStatus.DELETED,
            CompanyDocumentVersionStatus.PURGED,
            -> throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }

    private fun CompanyDocumentVersionStatus.isOcrAccepted(): Boolean =
        this in
            setOf(
                CompanyDocumentVersionStatus.OCR_PENDING,
                CompanyDocumentVersionStatus.OCR_PROCESSING,
                CompanyDocumentVersionStatus.OCR_RETRY_WAIT,
                CompanyDocumentVersionStatus.OCR_FAILED,
                CompanyDocumentVersionStatus.OCR_SUCCEEDED,
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                CompanyDocumentVersionStatus.VERIFICATION_REJECTED,
                CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                CompanyDocumentVersionStatus.VERIFIED,
            )

    /** 크기·MIME·checksum·암호화·불변 version·업로드 시각이 모두 있어야 확정할 수 있다. */
    private fun matchesExpectedUpload(
        candidate: CompanyDocumentCompletionCandidate,
        inspection: CompanyDocumentObjectInspection.Found,
    ): Boolean {
        val expectedChecksum =
            Base64.getEncoder().encodeToString(HexFormat.of().parseHex(candidate.upload.sha256))
        return inspection.contentType == candidate.upload.contentType &&
            inspection.sizeBytes == candidate.upload.sizeBytes &&
            inspection.checksumSha256Base64 == expectedChecksum &&
            inspection.versionId != null &&
            inspection.encryption != null &&
            inspection.uploadedAt != null
    }

    private fun CompanyDocumentCompletionCandidate.toResult(): CompleteCompanyDocumentUploadResult =
        CompleteCompanyDocumentUploadResult(documentId, versionId, versionNumber, status)

    private fun CompanyDocumentCompletionRecord.toResult(): CompleteCompanyDocumentUploadResult =
        CompleteCompanyDocumentUploadResult(documentId, versionId, versionNumber, status)

    /** 삭제 실패나 versioning 미보장은 저장 위치 없이 문서 식별자만 남겨 cleanup 관측 대상으로 만든다. */
    private fun deleteRejectedVersion(
        candidate: CompanyDocumentCompletionCandidate,
        inspection: CompanyDocumentObjectInspection.Found,
    ) {
        val isDeleted =
            inspection.versionId?.let { storagePort.deleteRejectedObjectVersion(candidate.storageLocation, it) }
                ?: false
        if (!isDeleted) {
            AppLog.warn(
                log,
                "COMPANY_DOCUMENT_REJECTED_OBJECT_DELETE_FAILED",
                "documentId=${candidate.documentId}, versionId=${candidate.versionId}",
            )
        }
    }

    private fun integrityFailure(): MateException = MateException(CompanyDocumentErrorCode.UPLOAD_INTEGRITY_FAILED)

    private companion object {
        val log = LoggerFactory.getLogger(CompleteCompanyDocumentUploadService::class.java)
    }
}
