package kr.co.mate.mate_api.application.port.out.account

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.util.UUID

/** 저장소 요청은 로그인한 계정과 개별 업로드 번호를 함께 사용한다. */
data class AccountPhotoUpload(
    val accountId: Long,
    val uploadId: UUID,
)

/** PUT 서명에 묶을 파일 정보와 만료 시각이다. */
class AccountPhotoTicketCommand(
    val upload: AccountPhotoUpload,
    val contentType: String,
    val sizeBytes: Long,
    val checksumSha256Base64: String,
    val expiresAt: OffsetDateTime,
)

/** 실제 업로드가 확인된 파일의 불변 버전과 복사 후 재검증할 값이다. */
class VerifiedAccountPhoto(
    val upload: AccountPhotoUpload,
    val versionId: CompanyDocumentStorageVersionId,
    val contentType: String,
    val sizeBytes: Long,
    val checksumSha256Base64: String,
)

/** 개인 사진을 회사 서류·회사 사진과 구분하여 임시 보관하고 확정한다. */
interface AccountProfilePhotoStoragePort {
    /**
     * @param command 로그인한 계정의 업로드 번호와 서명할 파일 정보
     * @return 임시 보관용 업로드 주소와 헤더
     * @throws MateException 저장소가 주소를 발급하지 못한 경우
     */
    fun createTicket(command: AccountPhotoTicketCommand): CompanyDocumentUploadTicket

    /**
     * @param upload 확인할 계정과 업로드 번호
     * @return 실제 파일 정보 또는 이 계정의 파일이 없다는 결과
     * @throws MateException 저장소 조회 실패
     */
    fun inspect(upload: AccountPhotoUpload): CompanyDocumentObjectInspection

    /**
     * @param photo 본인 소유로 확인된 사진의 버전과 무결성 정보
     * @return 복사 후 재검증한 영구 보관 사진
     * @throws MateException 저장소 복사나 재검증 실패
     */
    fun promote(photo: VerifiedAccountPhoto): ManagedCompanyDocumentObject

    /**
     * @param upload 거절되었거나 확정이 끝난 사진의 임시 보관 번호
     * @param versionId 검사한 파일 버전
     * @return 해당 버전 삭제에 실패하면 false
     */
    fun discardUpload(
        upload: AccountPhotoUpload,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean

    /**
     * @param photo DB 반영에 실패한 복사본
     * @return 해당 버전 삭제에 실패하면 false
     */
    fun discardCopy(photo: ManagedCompanyDocumentObject): Boolean
}

/** 팀원 조회 권한이 확인된 계정의 사진을 화면에 표시할 주소로 바꾼다. */
fun interface AccountProfilePhotoUrlPort {
    /**
     * @param accountId 사진 소유자의 계정 번호
     * @param storedValue 계정에 보관한 사진 위치 또는 기존 소셜 사진 주소
     * @return 계정 사진의 서명 주소나 소셜 사진 주소. 해당 계정의 사진이 아니면 null
     * @throws MateException 저장소 서명 실패
     */
    fun resolve(
        accountId: Long,
        storedValue: String,
    ): String?
}
