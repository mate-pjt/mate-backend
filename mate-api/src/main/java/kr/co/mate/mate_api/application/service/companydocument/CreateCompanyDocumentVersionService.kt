package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** 권한 있는 Account가 current를 교체 기준으로 단일 후보 upload session을 만들게 한다. */
@Service
class CreateCompanyDocumentVersionService(
    private val replacementPersistencePort: CompanyDocumentReplacementPersistencePort,
    private val uploadPersistencePort: CompanyDocumentUploadPersistencePort,
    private val storagePort: CompanyDocumentStoragePort,
    private val clock: Clock,
) : CreateCompanyDocumentVersionUseCase {
    /** DB에서 다시 읽은 교체 후보와 같은 시간 정밀도로 업로드 티켓 발급을 조율한다. */
    override fun create(command: CreateCompanyDocumentVersionCommand): CreateCompanyDocumentResult {
        // DB 왕복 전후 기준을 마이크로초로 맞춰 만료 시각 반올림이 서명 상한을 넘기지 않게 한다.
        val now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        val versionId = UUID.randomUUID()
        // 새 업로드 위치와 수명을 준비하고, 같은 멱등 요청이면 저장된 문서 버전을 사용한다.
        val storageLocation = storagePort.resolveUploadLocation(command.documentId, versionId, now)
        val outcome =
            replacementPersistencePort.createOrFindCandidate(
                CompanyDocumentReplacementSaveCommand(
                    documentId = command.documentId,
                    versionId = versionId,
                    replacesVersionId = command.replacesVersionId,
                    uploaderAccountId = command.accountId,
                    idempotencyKey = command.idempotencyKey,
                    upload = command.upload,
                    storageLocation = storageLocation,
                    uploadUrlIssuedAt = now,
                    uploadUrlExpiresAt = now.plus(CompanyDocumentUploadPolicy.PRESIGN_DURATION),
                    uploadSessionExpiresAt = now.plus(CompanyDocumentUploadPolicy.SESSION_DURATION),
                    createdAt = now,
                ),
            )
        val record =
            when (outcome) {
                is CompanyDocumentReplacementOutcome.Accepted -> outcome.record
                CompanyDocumentReplacementOutcome.NotFound -> throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)
                CompanyDocumentReplacementOutcome.IdempotencyConflict ->
                    throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
                CompanyDocumentReplacementOutcome.CandidateConflict,
                CompanyDocumentReplacementOutcome.StaleCurrent,
                -> throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
            }

        if (
            record.documentId != command.documentId ||
            record.replacesVersionId != command.replacesVersionId ||
            record.upload != command.upload
        ) {
            throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
        }
        if (record.status != CompanyDocumentVersionStatus.UPLOAD_READY) {
            throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }
        // 저장된 업로드 상태와 남은 세션을 확인한 뒤 유효한 URL 창에 대해서만 서명한다.
        val ticketRecord = ensureActiveUploadWindow(record, now)
        val checksumBase64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(ticketRecord.upload.sha256))
        val signatureDuration = java.time.Duration.between(now, ticketRecord.uploadUrlExpiresAt)
        val ticket =
            storagePort.createUploadTicket(
                CompanyDocumentPresignCommand(
                    ticketRecord.storageLocation,
                    ticketRecord.upload.contentType,
                    checksumBase64,
                    signatureDuration,
                    ticketRecord.uploadUrlExpiresAt,
                ),
            )
        return CreateCompanyDocumentResult(
            ticketRecord.documentId,
            ticketRecord.versionId,
            ticketRecord.versionNumber,
            ticketRecord.status,
            ticket,
            ticketRecord.uploadSessionExpiresAt,
        )
    }

    /** 마이크로초 기준 now로 세션 잔여를 확인하고, 부족한 URL 창만 원래 세션 종료 이내에서 갱신한다. */
    private fun ensureActiveUploadWindow(
        record: CompanyDocumentUploadRecord,
        now: OffsetDateTime,
    ): CompanyDocumentUploadRecord {
        val sessionRemaining = java.time.Duration.between(now, record.uploadSessionExpiresAt)
        if (sessionRemaining < CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) {
            throw MateException(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        val currentUrlRemaining = java.time.Duration.between(now, record.uploadUrlExpiresAt)
        if (currentUrlRemaining >= CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) return record

        val expiresAt = minOf(now.plus(CompanyDocumentUploadPolicy.PRESIGN_DURATION), record.uploadSessionExpiresAt)
        return uploadPersistencePort.renewUploadUrl(
            RenewCompanyDocumentUploadUrlCommand(record.versionId, now, expiresAt),
        ) ?: throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
    }
}
