package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/** 사업자등록증 없이 회사 기반 공고 추천을 시작하는 최소 입력이다. */
data class CreateAccountBusinessConnectionRequest(
    @field:NotBlank
    @field:Size(max = 12)
    val businessNumber: String,
) {
    override fun toString(): String = "CreateAccountBusinessConnectionRequest(businessNumber=[REDACTED])"
}
