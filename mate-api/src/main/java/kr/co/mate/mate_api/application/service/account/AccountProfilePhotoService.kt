package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoResult
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUploadSessionResult
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUseCase
import kr.co.mate.mate_api.application.port.input.account.CreateAccountProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.account.VerifiedAccountPhoto
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.domain.account.AccountProfilePhotoPolicy
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.AccountProfilePhotoErrorCode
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

/** 본인 사진을 검증하고 복사한 뒤 활성 계정의 사진 위치만 한 번 갱신한다. 저장소 호출 중 DB 연결을 점유하지 않는다. */
@Service
class AccountProfilePhotoService(
    private val accounts: AccountPort,
    private val storage: AccountProfilePhotoStoragePort,
    private val photoUrls: AccountProfilePhotoUrlPort,
    private val clock: Clock,
) : AccountProfilePhotoUseCase {
    override fun createUploadSession(command: CreateAccountProfilePhotoUploadSessionCommand): AccountProfilePhotoUploadSessionResult {
        requireActive(command.accountId)
        AccountProfilePhotoPolicy.requireAcceptable(command.contentType, command.sizeBytes)
        if (!SHA256.matches(command.sha256)) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

        // 임시 주소에 형식·크기·해시를 묶는다. 업로드만으로 기존 사진이 바뀌지 않는다.
        val upload = AccountPhotoUpload(command.accountId, UUID.randomUUID())
        val ticket =
            storage.createTicket(
                AccountPhotoTicketCommand(
                    upload,
                    command.contentType,
                    command.sizeBytes,
                    Base64.getEncoder().encodeToString(HexFormat.of().parseHex(command.sha256)),
                    OffsetDateTime.now(clock).plus(AccountProfilePhotoPolicy.urlDuration),
                ),
            )
        return AccountProfilePhotoUploadSessionResult(upload.uploadId, ticket)
    }

    override fun replace(
        accountId: Long,
        uploadId: UUID,
    ): AccountProfilePhotoResult {
        // 계정이 다르면 같은 업로드 번호라도 별개의 임시 위치를 조회한다.
        requireActive(accountId)
        val upload = AccountPhotoUpload(accountId, uploadId)
        val photo = verify(upload)
        val copy = storage.promote(photo)

        // 조회 주소를 만들 수 있는 복사본만 저장한다. 복사 중 계정이 비활성화되면 반영되지 않는다.
        val result =
            try {
                val url =
                    photoUrls.resolve(accountId, copy.location.key)
                        ?: throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
                if (!accounts.replaceProfilePhoto(accountId, copy.location.key, OffsetDateTime.now(clock))) {
                    throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
                }
                AccountProfilePhotoResult(url)
            } catch (failure: RuntimeException) {
                if (!storage.discardCopy(copy)) {
                    AppLog.warn(log, "ACCOUNT_PROFILE_PHOTO_COPY_DELETE_FAILED", "accountId=$accountId")
                }
                throw failure
            }

        // 저장되지 않은 사진으로 바뀌는 것을 막기 위해 DB 반영을 마친 뒤에만 검사한 임시 버전을 정리한다.
        discard(upload, photo.versionId)
        return result
    }

    private fun requireActive(accountId: Long) {
        if (accounts.findAuthenticationStateById(accountId)?.status != AccountStatus.ACTIVE) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    /** 저장소가 확인한 형식·크기와 버전·암호화·무결성 정보를 갖춘 파일만 보관한다. */
    private fun verify(upload: AccountPhotoUpload): VerifiedAccountPhoto {
        val found =
            storage.inspect(upload) as? CompanyDocumentObjectInspection.Found
                ?: throw MateException(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        val version = found.versionId ?: throw MateException(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
        try {
            AccountProfilePhotoPolicy.requireAcceptable(found.contentType, found.sizeBytes)
            val checksum = found.checksumSha256Base64
            if (checksum.isNullOrBlank() || found.encryption == null) throw MateException(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
            return VerifiedAccountPhoto(upload, version, requireNotNull(found.contentType), found.sizeBytes, checksum)
        } catch (rejected: MateException) {
            discard(upload, version)
            throw rejected
        }
    }

    private fun discard(
        upload: AccountPhotoUpload,
        versionId: CompanyDocumentStorageVersionId,
    ) {
        if (!storage.discardUpload(upload, versionId)) {
            AppLog.warn(log, "ACCOUNT_PROFILE_PHOTO_UPLOAD_DELETE_FAILED", "accountId=${upload.accountId}")
        }
    }
}

private val SHA256 = Regex("[0-9a-f]{64}")
private val log = LoggerFactory.getLogger(AccountProfilePhotoService::class.java)
