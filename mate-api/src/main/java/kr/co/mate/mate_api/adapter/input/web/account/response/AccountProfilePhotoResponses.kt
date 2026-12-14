package kr.co.mate.mate_api.adapter.input.web.account.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentUploadResponse
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoResult
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUploadSessionResult
import java.util.UUID

/** 본인 사진을 올리는 임시 주소와 확정할 때 다시 보낼 번호다. */
data class AccountProfilePhotoUploadSessionResponse(
    val uploadId: UUID,
    val upload: CompanyDocumentUploadResponse,
)

/** 새 계정 사진을 즉시 표시할 서명 주소다. */
class AccountProfilePhotoResponse(
    @get:Schema(description = "10분간 사용할 수 있는 사진 주소. 만료 시 팀원 상세를 다시 조회")
    val profileImageUrl: String,
)

internal fun AccountProfilePhotoUploadSessionResult.toResponse() =
    AccountProfilePhotoUploadSessionResponse(
        uploadId,
        CompanyDocumentUploadResponse(upload.method, upload.url, upload.headers, upload.expiresAt),
    )

internal fun AccountProfilePhotoResult.toResponse() = AccountProfilePhotoResponse(profileImageUrl)
