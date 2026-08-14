package kr.co.mate.mate_api.adapter.input.web.companydocument.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload

/** 최초 사업자등록증 upload session을 만들기 위해 브라우저가 보내는 metadata다. */
data class CreateCompanyDocumentRequest(
    @field:NotBlank
    val documentType: String,
    @field:NotBlank
    @field:Size(max = 255)
    val originalFilename: String,
    @field:NotBlank
    val contentType: String,
    val sizeBytes: Long,
    @field:NotBlank
    val sha256: String,
) {
    /** transport 값을 저장·멱등 비교에 사용할 검증된 도메인 값으로 바꾼다. */
    fun toUpload(): CompanyDocumentUpload = CompanyDocumentUpload.of(documentType, originalFilename, contentType, sizeBytes, sha256)

    /** 원본 파일명과 전체 checksum이 request 진단 문자열에 포함되지 않게 한다. */
    override fun toString(): String =
        "CreateCompanyDocumentRequest(documentType=$documentType, contentType=$contentType, " +
            "sizeBytes=$sizeBytes, metadata=[REDACTED])"
}
