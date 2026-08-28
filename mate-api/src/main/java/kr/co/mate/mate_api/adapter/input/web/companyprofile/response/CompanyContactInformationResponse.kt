package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyContactInformationUpdateResult
import java.time.OffsetDateTime

/** 회사 운영 전화번호 수정 후 실제 저장값을 반환하는 응답이다. */
data class CompanyContactInformationResponse(
    @field:Schema(nullable = true)
    val telephoneNumber: String?,
    val updatedAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyContactInformationResponse(value=[REDACTED], updatedAt=$updatedAt)"
}

/** application 갱신 결과를 연락처 HTTP 응답으로 변환한다. */
fun CompanyContactInformationUpdateResult.toResponse(): CompanyContactInformationResponse =
    CompanyContactInformationResponse(telephoneNumber, updatedAt)
