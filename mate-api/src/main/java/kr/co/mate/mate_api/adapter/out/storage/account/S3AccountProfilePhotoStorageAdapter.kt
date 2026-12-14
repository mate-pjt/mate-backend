package kr.co.mate.mate_api.adapter.out.storage.account

import kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.account.VerifiedAccountPhoto
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.domain.account.AccountProfilePhotoPolicy
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.springframework.stereotype.Component
import java.net.URI
import java.util.UUID

/** 비공개 저장소 안에서 개인 사진을 회사 사진·문서와 겹치지 않는 계정별 경로로 한정한다. */
@Component
class S3AccountProfilePhotoStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
    private val properties: CompanyDocumentStorageProperties,
) : AccountProfilePhotoStoragePort,
    AccountProfilePhotoUrlPort {
    override fun createTicket(command: AccountPhotoTicketCommand): CompanyDocumentUploadTicket =
        gateway.createUploadTicket(
            CompanyDocumentPresignCommand(
                storageLocation = uploadLocation(command.upload),
                contentType = command.contentType,
                checksumSha256Base64 = command.checksumSha256Base64,
                signatureDuration = AccountProfilePhotoPolicy.urlDuration,
                expiresAt = command.expiresAt,
                contentLength = command.sizeBytes,
            ),
        )

    override fun inspect(upload: AccountPhotoUpload): CompanyDocumentObjectInspection =
        gateway.inspectUploadedObject(uploadLocation(upload))

    override fun promote(photo: VerifiedAccountPhoto): ManagedCompanyDocumentObject {
        val source = uploadLocation(photo.upload)
        val copyId = UUID.randomUUID()
        return gateway.promoteToManaged(
            PromoteCompanyDocumentObjectCommand(
                promotionId = copyId,
                sourceLocation = source,
                sourceVersionId = photo.versionId,
                targetLocation = gateway.resolveManagedLocation(source, copyId),
                expectedContentType = photo.contentType,
                expectedSizeBytes = photo.sizeBytes,
                expectedChecksumSha256Base64 = photo.checksumSha256Base64,
            ),
        )
    }

    override fun discardUpload(
        upload: AccountPhotoUpload,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean = gateway.deleteRejectedObjectVersion(uploadLocation(upload), versionId)

    override fun discardCopy(photo: ManagedCompanyDocumentObject): Boolean =
        gateway.deleteRejectedObjectVersion(photo.location, photo.storageVersionId)

    override fun resolve(
        accountId: Long,
        storedValue: String,
    ): String? {
        // 기존 소셜 사진은 가입에서 허용한 HTTPS 주소만 그대로 돌려준다.
        if (storedValue.startsWith("https://")) {
            val uri = runCatching { URI(storedValue) }.getOrNull() ?: return null
            return storedValue.takeIf { !uri.host.isNullOrBlank() && uri.userInfo == null }
        }
        // DB 값이 다른 회원의 사진이나 회사 서류를 가리키더라도 서명하지 않는다.
        val path = MANAGED_PHOTO.matchEntire(storedValue) ?: return null
        if (path.groupValues[1] != accountId.toString()) return null
        return gateway.createViewUrl(CompanyDocumentStorageLocation(properties.bucket, storedValue), AccountProfilePhotoPolicy.urlDuration)
    }

    private fun uploadLocation(upload: AccountPhotoUpload): CompanyDocumentStorageLocation =
        CompanyDocumentStorageLocation(
            properties.bucket,
            "quarantine/company-documents/${upload.accountId}/account-profile-photo/${upload.uploadId}",
        )
}

private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val MANAGED_PHOTO = Regex("managed/company-documents/([0-9]+)/account-profile-photo/$UUID_PATTERN/$UUID_PATTERN")
