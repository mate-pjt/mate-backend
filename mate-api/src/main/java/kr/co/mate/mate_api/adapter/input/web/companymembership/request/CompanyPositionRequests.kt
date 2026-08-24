package kr.co.mate.mate_api.adapter.input.web.companymembership.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Positive

data class CreateCompanyPositionRequest(
    @field:Schema(
        requiredMode = Schema.RequiredMode.REQUIRED,
        example = "사원",
        minLength = 1,
        maxLength = 30,
        description = "trim 후 1~30자, 제어문자 금지, 대표자 예약",
    )
    val name: String,
)

data class RenameCompanyPositionRequest(
    @field:Schema(
        requiredMode = Schema.RequiredMode.REQUIRED,
        example = "매니저",
        minLength = 1,
        maxLength = 30,
        description = "trim 후 1~30자, 제어문자 금지, 대표자 예약",
    )
    val name: String,
    @field:Positive
    @field:Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
    val expectedVersion: Long,
)
