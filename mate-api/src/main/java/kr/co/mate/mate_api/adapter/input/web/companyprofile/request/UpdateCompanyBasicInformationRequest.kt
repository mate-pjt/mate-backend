package kr.co.mate.mate_api.adapter.input.web.companyprofile.request

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate

/**
 * 마이페이지 "정보 직접 편집" 저장 버튼이 보내는 회사 기본 정보 전체 교체 요청이다.
 * 모든 키가 필수다. 미인증 회사의 `openingDate`는 null을 보내고 기존 개업일을 보존한다.
 */
data class UpdateCompanyBasicInformationRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @field:Schema(description = "회사가 보유한 업종 코드 목록. 1개 이상 100개 이하, 중복 불가", requiredMode = Schema.RequiredMode.REQUIRED)
        @param:JsonProperty(value = "industryCodes", required = true)
        val industryCodes: List<String?>,
        @field:Schema(description = "대표(주력) 업종 코드. industryCodes 안의 값", requiredMode = Schema.RequiredMode.REQUIRED)
        @param:JsonProperty(value = "primaryIndustryCode", required = true)
        val primaryIndustryCode: String,
        @field:Schema(description = "회사 전체 주소. null이면 비움", nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        @param:JsonProperty(value = "address", required = true)
        val address: UpdateCompanyBasicInformationAddressRequest?,
        @field:Schema(
            description =
                "사업자 개업일(yyyy-MM-dd). 1900-01-01부터 오늘까지. VERIFIED는 날짜 필수, " +
                    "UNVERIFIED는 null만 허용하며 기존 날짜는 유지합니다. LEGACY는 null로 비울 수 있습니다.",
            nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        @param:JsonProperty(value = "openingDate", required = true)
        val openingDate: LocalDate?,
    ) {
        override fun toString(): String = "UpdateCompanyBasicInformationRequest(values=[REDACTED])"
    }

/** 회사 주소 입력이다. 기본 주소는 필수이고 우편번호·상세 주소는 비울 수 있다. */
data class UpdateCompanyBasicInformationAddressRequest(
    @field:Schema(nullable = true, description = "우편번호. 10자 이하")
    val zipCode: String?,
    @field:Schema(description = "기본 주소. 500자 이하")
    val baseAddress: String?,
    @field:Schema(nullable = true, description = "상세 주소. 500자 이하")
    val detailAddress: String?,
) {
    override fun toString(): String = "UpdateCompanyBasicInformationAddressRequest(values=[REDACTED])"
}
