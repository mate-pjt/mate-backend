package kr.co.mate.mate_api.adapter.out.storage.companyprofile

import kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoStoragePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUploadTicketCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.application.port.out.companyprofile.PromoteCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.PromotedCompanyProfilePhoto
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfilePhotoPolicy
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * 회사 프로필 사진을 회사 문서 bucket에 저장한다.
 *
 * 운영 IAM이 문서 bucket에서 `quarantine/company-documents/`, `managed/company-documents/` 아래만 허용하므로 그 안에 사진 영역을 둔다.
 * - 임시 보관: `quarantine/company-documents/{companyId}/profile-photo/{uploadId}`
 * - 영구 보관: 회사 문서와 같은 복사 방식으로 `managed/company-documents/{companyId}/profile-photo/{uploadId}/{복사 ID}`
 * 회사 문서 key(`.../{연}/{월}/{문서 ID}/{version ID}`)와는 두 번째 단계가 `profile-photo`라 겹치지 않는다.
 */
@Component
class S3CompanyProfilePhotoStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
    private val properties: CompanyDocumentStorageProperties,
) : CompanyProfilePhotoStoragePort,
    CompanyProfilePhotoViewUrlPort {
    override fun createUploadTicket(command: CompanyProfilePhotoUploadTicketCommand): CompanyDocumentUploadTicket =
        gateway.createUploadTicket(
            CompanyDocumentPresignCommand(
                storageLocation = uploadLocation(command.companyId, command.uploadId),
                contentType = command.contentType,
                checksumSha256Base64 = command.checksumSha256Base64,
                signatureDuration = command.signatureDuration,
                expiresAt = command.expiresAt,
                contentLength = command.contentLength,
            ),
        )

    override fun inspectUpload(
        companyId: Long,
        uploadId: UUID,
    ): CompanyDocumentObjectInspection = gateway.inspectUploadedObject(uploadLocation(companyId, uploadId))

    /** 회사 문서 승격과 같은 복사·재검증을 쓴다. 임시 보관 version은 호출자가 DB 저장 뒤 지운다. */
    override fun promoteUpload(command: PromoteCompanyProfilePhotoCommand): PromotedCompanyProfilePhoto {
        val source = uploadLocation(command.companyId, command.uploadId)
        val promotionId = UUID.randomUUID()
        val managed =
            gateway.promoteToManaged(
                PromoteCompanyDocumentObjectCommand(
                    promotionId = promotionId,
                    sourceLocation = source,
                    sourceVersionId = command.versionId,
                    targetLocation = gateway.resolveManagedLocation(source, promotionId),
                    expectedContentType = command.contentType,
                    expectedSizeBytes = command.sizeBytes,
                    expectedChecksumSha256Base64 = command.checksumSha256Base64,
                ),
            )
        return PromotedCompanyProfilePhoto(managed.location.key, managed.storageVersionId)
    }

    override fun discardPromoted(photo: PromotedCompanyProfilePhoto): Boolean =
        gateway.deleteRejectedObjectVersion(CompanyDocumentStorageLocation(properties.bucket, photo.storageKey), photo.versionId)

    override fun discardUpload(
        companyId: Long,
        uploadId: UUID,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean = gateway.deleteRejectedObjectVersion(uploadLocation(companyId, uploadId), versionId)

    /** 조회하는 회사의 프로필 사진 영구 보관 key만 서명해, 다른 값이 `logo_url`에 들어 있어도 회사 문서나 다른 회사 사진 URL을 만들지 않는다. */
    override fun createViewUrl(
        companyId: Long,
        storageKey: String,
    ): String? {
        val match = MANAGED_PHOTO_KEY.matchEntire(storageKey) ?: return null
        if (match.groupValues[1] != companyId.toString()) return null
        return gateway.createViewUrl(
            CompanyDocumentStorageLocation(properties.bucket, storageKey),
            CompanyProfilePhotoPolicy.VIEW_URL_DURATION,
        )
    }

    private fun uploadLocation(
        companyId: Long,
        uploadId: UUID,
    ): CompanyDocumentStorageLocation =
        CompanyDocumentStorageLocation(properties.bucket, "$QUARANTINE_PREFIX$companyId$PHOTO_SEGMENT$uploadId")
}

private const val QUARANTINE_PREFIX = "quarantine/company-documents/"
private const val PHOTO_SEGMENT = "/profile-photo/"
private val MANAGED_PHOTO_KEY = Regex("^managed/company-documents/([0-9]+)/profile-photo/[0-9a-f-]{36}/[0-9a-f-]{36}$")
