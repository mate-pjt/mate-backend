package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat

/** 서류를 처음 올릴 때와 새 파일로 교체할 때, 저장된 업로드 기록을 브라우저가 파일을 직접 올릴 수 있는 허가 URL로 바꾼다. */
@Component
class CompanyDocumentUploadTicketIssuer(
    private val persistencePort: CompanyDocumentUploadPersistencePort,
    private val storagePort: CompanyDocumentStoragePort,
) {
    /**
     * 아직 파일을 기다리는 기록에만 허가 URL을 발급한다. 같은 요청이 다시 와서 URL만 만료됐으면 업로드 제한 시간 안에서 새로 발급한다.
     *
     * @param record 요청 내용과 같다고 호출자가 확인한 업로드 기록
     * @param now 기록을 저장할 때와 같은 마이크로초 단위의 기준 시각
     * @return 문서·버전 식별자와 파일을 올릴 URL, 업로드 제한 시각
     * @throws MateException 이미 파일을 받은 기록이면 VERSION_CONFLICT, 업로드 제한 시간이 지났으면 UPLOAD_SESSION_EXPIRED
     */
    fun issue(
        record: CompanyDocumentUploadRecord,
        now: OffsetDateTime,
    ): CreateCompanyDocumentResult {
        if (record.status != CompanyDocumentVersionStatus.UPLOAD_READY) {
            throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
        }
        // 저장된 업로드 상태와 남은 세션을 확인한 뒤 유효한 URL 창에 대해서만 서명한다.
        val ticketRecord = ensureActiveUploadWindow(record, now)
        val ticket =
            storagePort.createUploadTicket(
                CompanyDocumentPresignCommand(
                    storageLocation = ticketRecord.storageLocation,
                    contentType = ticketRecord.upload.contentType,
                    checksumSha256Base64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(ticketRecord.upload.sha256)),
                    signatureDuration = Duration.between(now, ticketRecord.uploadUrlExpiresAt),
                    expiresAt = ticketRecord.uploadUrlExpiresAt,
                    contentLength = ticketRecord.upload.sizeBytes,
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
        val sessionRemaining = Duration.between(now, record.uploadSessionExpiresAt)
        if (sessionRemaining < CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) {
            throw MateException(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
        }
        val currentUrlRemaining = Duration.between(now, record.uploadUrlExpiresAt)
        if (currentUrlRemaining >= CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION) {
            return record
        }
        val renewedExpiresAt = minOf(now.plus(CompanyDocumentUploadPolicy.PRESIGN_DURATION), record.uploadSessionExpiresAt)
        return persistencePort.renewUploadUrl(
            RenewCompanyDocumentUploadUrlCommand(record.versionId, now, renewedExpiresAt),
        ) ?: throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT)
    }
}
