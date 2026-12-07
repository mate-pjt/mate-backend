package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentUploadResponse
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfilePhotoUploadSessionResult
import java.util.UUID

/** 브라우저가 사진을 저장소에 직접 올릴 PUT 정보와, 올린 뒤 확정 요청에 다시 보낼 업로드 ID다. */
data class CompanyProfilePhotoUploadSessionResponse(
    @field:Schema(description = "확정 요청(PUT /profile-photo)에 그대로 보낼 업로드 ID")
    val uploadId: UUID,
    @field:Schema(description = "브라우저가 파일 본문을 보낼 method·URL과 그대로 붙여야 하는 header")
    val upload: CompanyDocumentUploadResponse,
)

/** application 결과를 저장 위치가 드러나지 않는 업로드 세션 응답으로 바꾼다. */
fun CompanyProfilePhotoUploadSessionResult.toResponse(): CompanyProfilePhotoUploadSessionResponse =
    CompanyProfilePhotoUploadSessionResponse(
        uploadId = uploadId,
        upload = CompanyDocumentUploadResponse(upload.method, upload.url, upload.headers, upload.expiresAt),
    )
