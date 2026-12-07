package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import java.util.UUID

/** 회사 프로필 사진을 브라우저가 저장소에 직접 올릴 수 있도록 업로드 세션을 여는 입력 경계다. */
fun interface CreateCompanyProfilePhotoUploadSessionUseCase {
    /**
     * 편집 권한과 사진 형식·크기를 확인한 뒤 PUT 티켓을 발급한다. 이 단계에서는 회사의 사진이 바뀌지 않는다.
     *
     * @param command 요청 계정, 회사, 올릴 파일의 형식·크기·SHA-256
     * @return 확정 때 다시 보낼 업로드 ID와 PUT 티켓
     * 실패: 권한이 없으면 403, JPG·PNG가 아니면 415, 5MB를 넘으면 413, 크기나 checksum 형식이 틀리면 400·422 업무 오류다.
     */
    fun create(command: CreateCompanyProfilePhotoUploadSessionCommand): CompanyProfilePhotoUploadSessionResult
}

/** 브라우저가 저장소에 올린 사진을 확인해 회사 프로필 사진으로 바꾸는 입력 경계다. */
fun interface ReplaceCompanyProfilePhotoUseCase {
    /**
     * 올라온 사진의 형식·크기를 다시 확인한 뒤에만 회사 사진을 바꾼다. 확인에 실패하면 기존 사진을 그대로 둔다.
     * 같은 업로드 ID로 다시 확정하면 임시 보관 파일이 이미 지워져 422가 된다.
     *
     * @param command 요청 계정, 회사, 업로드 세션 ID
     * @return 사진을 바꾼 뒤 다시 읽은 회사 기본 정보
     * 실패: 권한이 없으면 403, 올린 파일이 없거나 확인에 실패하면 422, 형식·크기가 규칙을 벗어나면 415·413,
     * 회사가 없으면 404, 저장소를 쓸 수 없으면 503 업무 오류다.
     */
    fun replace(command: ReplaceCompanyProfilePhotoCommand): CompanyBasicProfileResult
}

/** 프로필 사진 업로드 세션 요청이다. [sha256]은 파일 전체의 소문자 16진수 SHA-256이다. */
data class CreateCompanyProfilePhotoUploadSessionCommand(
    val accountId: Long,
    val companyId: Long,
    val contentType: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    override fun toString(): String =
        "CreateCompanyProfilePhotoUploadSessionCommand(accountId=$accountId, companyId=$companyId, " +
            "contentType=$contentType, sizeBytes=$sizeBytes, sha256=[REDACTED])"
}

/** 확정 요청에 다시 보낼 업로드 ID와 브라우저 PUT 티켓이다. */
data class CompanyProfilePhotoUploadSessionResult(
    val uploadId: UUID,
    val upload: CompanyDocumentUploadTicket,
)

/** 올린 사진을 회사 프로필 사진으로 확정하는 요청이다. */
data class ReplaceCompanyProfilePhotoCommand(
    val accountId: Long,
    val companyId: Long,
    val uploadId: UUID,
)
