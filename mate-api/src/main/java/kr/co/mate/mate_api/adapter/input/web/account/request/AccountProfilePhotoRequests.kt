package kr.co.mate.mate_api.adapter.input.web.account.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import java.util.UUID

/** 본인 사진의 업로드 주소를 요청할 때 보낼 파일 정보다. 계정 번호는 받지 않는다. */
class CreateAccountProfilePhotoUploadSessionRequest(
    @field:Schema(description = "사진 형식. image/jpeg 또는 image/png")
    @field:NotBlank
    val contentType: String,
    @field:Schema(description = "사진 크기. 1~5,242,880바이트")
    val sizeBytes: Long,
    @field:Schema(description = "파일 전체의 SHA-256. 64자리 소문자 16진수")
    @field:NotBlank
    val sha256: String,
)

/** 파일 전송 후 본인 사진으로 확정할 업로드 번호다. */
class ReplaceAccountProfilePhotoRequest(
    val uploadId: UUID,
)
