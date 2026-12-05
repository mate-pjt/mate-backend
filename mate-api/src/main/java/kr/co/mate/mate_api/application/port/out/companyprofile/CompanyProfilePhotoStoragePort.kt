package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 회사 프로필 사진 파일을 비공개 문서 저장소에 올리고 확인·보관하는 저장소 경계다.
 *
 * 사진은 회사·업로드 ID로 정한 임시 보관 위치에 먼저 올라가고, 형식·크기를 확인한 뒤에만 영구 보관 위치로 복사된다.
 */
interface CompanyProfilePhotoStoragePort {
    /**
     * 브라우저가 임시 보관 위치에 사진을 직접 올릴 PUT 티켓을 만든다.
     *
     * @param command 회사·업로드 ID, 서명할 형식·checksum과 수명
     * @return 브라우저가 그대로 보내야 하는 URL·header와 만료 시각
     */
    fun createUploadTicket(command: CompanyProfilePhotoUploadTicketCommand): CompanyDocumentUploadTicket

    /**
     * 임시 보관 위치에 올라온 사진의 형식·크기·version을 읽는다.
     *
     * @param companyId 사진을 올린 회사
     * @param uploadId 업로드 세션을 만들 때 받은 ID
     * @return 파일이 없으면 [CompanyDocumentObjectInspection.Missing]
     */
    fun inspectUpload(
        companyId: Long,
        uploadId: UUID,
    ): CompanyDocumentObjectInspection

    /**
     * 확인한 사진 version을 영구 보관 위치로 복사하고, 복사본이 원본과 같은지 다시 확인한다.
     * 임시 보관 version은 지우지 않는다. 호출자가 DB 저장 결과를 본 뒤 [discardUpload] 또는 [discardPromoted]로 정리한다.
     *
     * @param command 확인을 마친 사진 version과 그 형식·크기·checksum
     * @return `companies.logo_url`에 저장할 영구 보관 key와 복사본 version
     */
    fun promoteUpload(command: PromoteCompanyProfilePhotoCommand): PromotedCompanyProfilePhoto

    /**
     * DB에 저장하지 못한 영구 보관 복사본 version 하나를 지운다.
     *
     * @return 지웠으면 true, 저장소 오류로 못 지웠으면 false
     */
    fun discardPromoted(photo: PromotedCompanyProfilePhoto): Boolean

    /**
     * 확인에 실패했거나 영구 보관으로 옮긴 임시 보관 사진 version 하나를 지운다.
     *
     * @return 지웠으면 true, 저장소 오류로 못 지웠으면 false
     */
    fun discardUpload(
        companyId: Long,
        uploadId: UUID,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean
}

/** 저장된 프로필 사진 key를 화면에 보여 줄 짧은 수명 URL로 바꾸는 저장소 경계다. */
fun interface CompanyProfilePhotoViewUrlPort {
    /**
     * @param companyId 지금 조회하는 회사
     * @param storageKey 그 회사의 `companies.logo_url`에 저장된 값
     * @return 서명한 GET URL. 이 회사의 프로필 사진 영구 보관 key가 아니면 보여 줄 수 없어 null이다.
     */
    fun createViewUrl(
        companyId: Long,
        storageKey: String,
    ): String?
}

/** 프로필 사진 PUT 티켓에 서명할 회사·업로드 ID, 형식, checksum과 수명이다. */
class CompanyProfilePhotoUploadTicketCommand(
    val companyId: Long,
    val uploadId: UUID,
    val contentType: String,
    val checksumSha256Base64: String,
    val signatureDuration: Duration,
    val expiresAt: OffsetDateTime,
    val contentLength: Long,
) {
    override fun toString(): String =
        "CompanyProfilePhotoUploadTicketCommand(companyId=$companyId, uploadId=$uploadId, contentType=$contentType, signing=[REDACTED])"
}

/** 형식·크기 확인을 마친 임시 보관 사진 version이다. 확인하지 못한 값(null)은 담을 수 없다. */
class PromoteCompanyProfilePhotoCommand(
    val companyId: Long,
    val uploadId: UUID,
    val versionId: CompanyDocumentStorageVersionId,
    val contentType: String,
    val sizeBytes: Long,
    val checksumSha256Base64: String,
) {
    override fun toString(): String =
        "PromoteCompanyProfilePhotoCommand(companyId=$companyId, uploadId=$uploadId, contentType=$contentType, " +
            "sizeBytes=$sizeBytes, storageIdentity=[REDACTED])"
}

/** 영구 보관 위치로 복사한 프로필 사진의 key와 version이다. key는 `companies.logo_url`에 저장한다. */
class PromotedCompanyProfilePhoto(
    val storageKey: String,
    val versionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String = "PromotedCompanyProfilePhoto([REDACTED])"
}
