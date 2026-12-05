package kr.co.mate.mate_api.application.service.companyprofile.photo

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfilePhotoUploadSessionResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoUseCase
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUploadTicketCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PromoteCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.service.companyprofile.query.toBasicProfileResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfilePhotoPolicy
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/**
 * 회사 프로필 사진 업로드 세션 발급과 교체를 조정한다.
 *
 * 저장소 호출(HEAD·복사)은 DB transaction 밖에서 하고, 회사 행 잠금·권한 재확인·사진 key 저장만 짧은 transaction으로 묶는다.
 * 저장소가 느려도 회사 행 잠금과 DB 연결을 오래 잡지 않기 위해서다.
 */
@Service
class CompanyProfilePhotoService(
    private val authorization: CompanyAuthorizationUseCase,
    private val companyLocks: CompanyMutationLockPort,
    private val storage: CompanyProfilePhotoStoragePort,
    private val viewUrls: CompanyProfilePhotoViewUrlPort,
    private val updatePort: CompanyProfilePhotoUpdatePort,
    private val readPort: CompanyBasicProfileReadPort,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) : CreateCompanyProfilePhotoUploadSessionUseCase,
    ReplaceCompanyProfilePhotoUseCase {
    private val transaction = TransactionTemplate(transactionManager)

    override fun create(command: CreateCompanyProfilePhotoUploadSessionCommand): CompanyProfilePhotoUploadSessionResult {
        // 다른 회사의 입력 오류를 알려 주지 않도록 입력 검증보다 편집 권한을 먼저 확인한다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)

        // JPG·PNG, 5MB 이하만 받고, 저장소가 받은 파일과 비교할 SHA-256 형식을 확인한다.
        CompanyProfilePhotoPolicy.requireAcceptable(command.contentType, command.sizeBytes)
        if (!SHA256_PATTERN.matches(command.sha256)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "sha256은 64자리 소문자 16진수여야 합니다.")
        }

        // 형식과 checksum을 서명한 PUT 티켓을 만든다. 회사 사진은 확정 요청 전까지 바뀌지 않는다.
        val uploadId = UUID.randomUUID()
        val now = OffsetDateTime.now(clock)
        val ticket =
            storage.createUploadTicket(
                CompanyProfilePhotoUploadTicketCommand(
                    companyId = command.companyId,
                    uploadId = uploadId,
                    contentType = command.contentType,
                    checksumSha256Base64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(command.sha256)),
                    signatureDuration = CompanyProfilePhotoPolicy.UPLOAD_URL_DURATION,
                    expiresAt = now.plus(CompanyProfilePhotoPolicy.UPLOAD_URL_DURATION),
                    contentLength = command.sizeBytes,
                ),
            )
        return CompanyProfilePhotoUploadSessionResult(uploadId, ticket)
    }

    override fun replace(command: ReplaceCompanyProfilePhotoCommand): CompanyBasicProfileResult {
        // 권한 없는 요청이 저장소 파일을 옮기지 못하도록 저장소 호출 전에 편집 권한을 확인한다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)

        // 실제로 올라온 파일의 형식·크기를 다시 확인한다. 실패하면 파일만 지우고 기존 사진은 그대로 둔다.
        val upload = acceptedUpload(command)

        // 확인한 version을 영구 보관 위치로 복사해 저장할 key를 얻는다. 임시 보관 version은 DB 저장이 끝난 뒤 지운다.
        val promoted = storage.promoteUpload(upload)

        // 회사 행을 잠근 뒤 권한을 다시 확인하고 사진 key만 바꾼다. 복사하는 동안 권한이 회수됐을 수 있기 때문이다.
        val stored =
            try {
                requireNotNull(
                    transaction.execute {
                        if (!companyLocks.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
                        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)
                        if (!updatePort.replace(command.companyId, promoted.storageKey, OffsetDateTime.now(clock))) {
                            throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
                        }
                        readPort.findActive(command.companyId) ?: throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
                    },
                )
            } catch (failure: RuntimeException) {
                // 어떤 회사도 가리키지 않는 복사본을 남기지 않는다. 임시 보관 파일은 남겨 같은 uploadId로 다시 확정할 수 있다.
                if (!storage.discardPromoted(promoted)) {
                    AppLog.warn(log, "COMPANY_PROFILE_PHOTO_UNSAVED_COPY_DELETE_FAILED", "companyId=${command.companyId}")
                }
                throw failure
            }

        // 새 사진 key가 저장된 뒤에만 임시 보관 version을 지운다. bucket에 만료 규칙이 없어 남겨 두면 계속 쌓인다.
        if (!storage.discardUpload(command.companyId, command.uploadId, upload.versionId)) {
            AppLog.warn(log, "COMPANY_PROFILE_PHOTO_UPLOAD_DELETE_FAILED", "companyId=${command.companyId}")
        }
        return stored.toBasicProfileResult(viewUrls)
    }

    /**
     * 임시 보관 위치의 파일이 프로필 사진 규칙과 저장소 무결성 조건(version·checksum)을 모두 만족하면 복사 명령으로 바꾼다.
     * 하나라도 어긋나면 그 version을 지우고(실패하면 경고만 남김) 업무 오류를 던진다.
     */
    private fun acceptedUpload(command: ReplaceCompanyProfilePhotoCommand): PromoteCompanyProfilePhotoCommand {
        val found =
            when (val inspection = storage.inspectUpload(command.companyId, command.uploadId)) {
                CompanyDocumentObjectInspection.Missing -> throw MateException(CompanyProfilePhotoErrorCode.UPLOAD_INVALID)
                is CompanyDocumentObjectInspection.Found -> inspection
            }
        val versionId = found.versionId
        try {
            CompanyProfilePhotoPolicy.requireAcceptable(found.contentType, found.sizeBytes)
            val checksum = found.checksumSha256Base64
            if (versionId == null || checksum == null || found.encryption == null) {
                throw MateException(CompanyProfilePhotoErrorCode.UPLOAD_INVALID)
            }
            return PromoteCompanyProfilePhotoCommand(
                companyId = command.companyId,
                uploadId = command.uploadId,
                versionId = versionId,
                contentType = requireNotNull(found.contentType),
                sizeBytes = found.sizeBytes,
                checksumSha256Base64 = checksum,
            )
        } catch (rejected: MateException) {
            val isDeleted = versionId?.let { storage.discardUpload(command.companyId, command.uploadId, it) } ?: false
            if (!isDeleted) {
                AppLog.warn(log, "COMPANY_PROFILE_PHOTO_REJECTED_OBJECT_DELETE_FAILED", "companyId=${command.companyId}")
            }
            throw rejected
        }
    }
}

private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
private val log = LoggerFactory.getLogger(CompanyProfilePhotoService::class.java)
