package kr.co.mate.mate_api.adapter.input.web.companyprofile.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import java.util.UUID

/** 마이페이지에서 프로필 사진 파일을 고르면 브라우저가 업로드 URL을 받으려고 보내는 파일 정보다. */
data class CreateCompanyProfilePhotoUploadSessionRequest(
    @field:Schema(description = "파일 형식. image/jpeg 또는 image/png", example = "image/png")
    @field:NotBlank
    val contentType: String,
    @field:Schema(description = "파일 크기(byte). 1 이상 5MB(5,242,880) 이하", example = "184320")
    val sizeBytes: Long,
    @field:Schema(description = "파일 전체의 SHA-256. 64자리 소문자 16진수")
    @field:NotBlank
    val sha256: String,
) {
    override fun toString(): String =
        "CreateCompanyProfilePhotoUploadSessionRequest(contentType=$contentType, sizeBytes=$sizeBytes, sha256=[REDACTED])"
}

/** 저장소에 사진을 다 올린 뒤 회사 프로필 사진으로 확정하려고 보내는 요청이다. */
data class ReplaceCompanyProfilePhotoRequest(
    @field:Schema(description = "업로드 세션을 만들 때 받은 uploadId")
    val uploadId: UUID,
)
