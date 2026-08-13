package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.ActiveCompanyDocumentSeriesConflictException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** 최초 사업자등록증 v1을 저장한 뒤 같은 식별자에 대한 presigned PUT 티켓을 발급한다. */
@Service
class CreateCompanyDocumentService(
    private val persistencePort: CompanyDocumentUploadPersistencePort,
    private val storagePort: CompanyDocumentStoragePort,
    private val clock: Clock,
) : CreateCompanyDocumentUseCase {
    /** 정규화 payload 멱등성을 확인하고 PUT 10분·session 30분 수명주기를 반환한다. */
    override fun create(command: CreateCompanyDocumentCommand): CreateCompanyDocumentResult {
        val now = OffsetDateTime.now(clock)
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val storageLocation = storagePort.resolveUploadLocation(documentId, versionId, now)
        val record =
            try {
                persistencePort.createOrFind(
                    InitialCompanyDocumentSaveCommand(
                        documentId = documentId,
                        versionId = versionId,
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
            } catch (exception: ActiveCompanyDocumentSeriesConflictException) {
                throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
            }

        if (record.upload != command.upload) {
            throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
        }
        if (record.status != CompanyDocumentVersionStatus.UPLOAD_READY) {
            throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }
        val ticketRecord = ensureActiveUploadWindow(record, now)

        val checksumBase64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(ticketRecord.upload.sha256))
        val signatureDuration = java.time.Duration.between(now, ticketRecord.uploadUrlExpiresAt)
        val ticket =
            storagePort.createUploadTicket(
                CompanyDocumentPresignCommand(
                    storageLocation = ticketRecord.storageLocation,
                    contentType = ticketRecord.upload.contentType,
                    checksumSha256Base64 = checksumBase64,
                    signatureDuration = signatureDuration,
                    expiresAt = ticketRecord.uploadUrlExpiresAt,
                ),
            )
        return CreateCompanyDocumentResult(
            documentId = ticketRecord.documentId,
            versionId = ticketRecord.versionId,
            versionNumber = ticketRecord.versionNumber,
            status = ticketRecord.status,
            upload = ticket,
            sessionExpiresAt = ticketRecord.uploadSessionExpiresAt,
        )
    }

    /** session 만료를 차단하고 만료된 PUT URL만 최대 10분, session 이내로 갱신한다. */
    private fun ensureActiveUploadWindow(
        record: CompanyDocumentUploadRecord,
        now: OffsetDateTime,
    ): CompanyDocumentUploadRecord {
        val sessionRemaining = java.time.Duration.between(now, record.uploadSessionExpiresAt)
        if (sessionRemaining < CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) {
            throw MateException(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        val currentUrlRemaining = java.time.Duration.between(now, record.uploadUrlExpiresAt)
        if (currentUrlRemaining >= CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) {
            return record
        }
        val renewedExpiresAt = minOf(now.plus(CompanyDocumentUploadPolicy.PRESIGN_DURATION), record.uploadSessionExpiresAt)
        return persistencePort.renewUploadUrl(
            RenewCompanyDocumentUploadUrlCommand(record.versionId, now, renewedExpiresAt),
        ) ?: throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
    }
}
