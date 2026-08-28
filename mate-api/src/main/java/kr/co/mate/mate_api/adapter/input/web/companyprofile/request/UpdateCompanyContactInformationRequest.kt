package kr.co.mate.mate_api.adapter.input.web.companyprofile.request

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema

/** 전화번호 key를 필수로 받고 explicit null로 비우기를 허용하는 요청이다. */
data class UpdateCompanyContactInformationRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @field:Schema(
            description = "회사 운영 전화번호. null 또는 공백이면 비움",
            nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        @param:JsonProperty(value = "telephoneNumber", required = true)
        val telephoneNumber: String?,
    ) {
        override fun toString(): String = "UpdateCompanyContactInformationRequest(value=[REDACTED])"
    }
