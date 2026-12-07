package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 프로필 사진 업로드·교체 API가 외부에 알리는 오류다. */
enum class CompanyProfilePhotoErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    TYPE_NOT_ALLOWED(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "COMPANY_PROFILE_PHOTO_TYPE_NOT_ALLOWED",
        "프로필 사진은 JPG 또는 PNG 파일만 올릴 수 있습니다.",
    ),
    TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "COMPANY_PROFILE_PHOTO_TOO_LARGE", "프로필 사진은 5MB 이하여야 합니다."),
    UPLOAD_INVALID(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "COMPANY_PROFILE_PHOTO_UPLOAD_INVALID",
        "올린 사진을 확인할 수 없습니다. 사진을 다시 올려 주세요.",
    ),
}
