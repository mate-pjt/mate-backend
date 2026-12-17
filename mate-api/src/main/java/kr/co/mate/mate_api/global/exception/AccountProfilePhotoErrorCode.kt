package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 계정 사진 업로드와 확정 시 사용자가 고쳐서 다시 시도할 수 있는 오류다. */
enum class AccountProfilePhotoErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    TYPE_NOT_ALLOWED(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "ACCOUNT_PROFILE_PHOTO_TYPE_NOT_ALLOWED",
        "프로필 사진은 JPG 또는 PNG 파일만 올릴 수 있습니다.",
    ),
    TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "ACCOUNT_PROFILE_PHOTO_TOO_LARGE", "프로필 사진은 5MB 이하여야 합니다."),
    UPLOAD_INVALID(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "ACCOUNT_PROFILE_PHOTO_UPLOAD_INVALID",
        "올린 사진을 확인할 수 없습니다. 사진을 다시 올려 주세요.",
    ),
}
