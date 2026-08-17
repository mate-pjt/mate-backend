package kr.co.mate.mate_api.adapter.input.web.companyprofile.request

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.annotation.JsonDeserialize
import java.math.BigDecimal

/** capability 수기 생성 요청이며 실제 값은 문자열 표현에서 숨긴다. */
data class CreateCompanyCapabilityAssessmentRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @field:Positive val industryId: Long,
        @field:NotBlank val assessmentSubjectName: String,
        @field:Schema(description = "시공능력평가액. 0 이상 정수 원 단위", example = "1500000000")
        @field:DecimalMin("0")
        @field:Digits(integer = 20, fraction = 0)
        val amountKrw: BigDecimal,
        @field:Schema(description = "평가연도. 알 수 없으면 null", example = "2025", nullable = true)
        val assessmentYear: Int?,
        @field:Schema(
            description = "대표면허 보유 여부. key는 필수이며 확인 불가·미확인이면 null",
            nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        @param:JsonProperty(value = "representativeLicense", required = true)
        @param:JsonDeserialize(using = StrictNullableBooleanDeserializer::class)
        val representativeLicense: Boolean?,
    ) {
        override fun toString(): String = "CreateCompanyCapabilityAssessmentRequest(values=[REDACTED])"
    }

/** capability 수기 수정 요청이며 실제 값은 문자열 표현에서 숨긴다. */
data class UpdateCompanyCapabilityAssessmentRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @field:Schema(description = "시공능력평가액. 0 이상 정수 원 단위", example = "1800000000")
        @field:DecimalMin("0")
        @field:Digits(integer = 20, fraction = 0)
        val amountKrw: BigDecimal,
        @field:Schema(description = "평가연도. 알 수 없으면 null", example = "2025", nullable = true)
        val assessmentYear: Int?,
        @field:Schema(
            description = "대표면허 보유 여부. key는 필수이며 확인 불가·미확인이면 null",
            nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        @param:JsonProperty(value = "representativeLicense", required = true)
        @param:JsonDeserialize(using = StrictNullableBooleanDeserializer::class)
        val representativeLicense: Boolean?,
        @field:Schema(description = "현재 assessment version. 0은 version conflict로 처리", example = "3")
        @field:PositiveOrZero val expectedVersion: Long,
    ) {
        override fun toString(): String = "UpdateCompanyCapabilityAssessmentRequest(values=[REDACTED])"
    }

/** value key 누락과 explicit null을 구분하는 certification 수기 수정 요청이다. */
data class UpdateCompanyPublicCertificationRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @field:Schema(
            description = "인증 상태. key는 필수이며 true=YES, false=NO, null=UNKNOWN",
            nullable = true,
            requiredMode = Schema.RequiredMode.REQUIRED,
        )
        @param:JsonProperty(value = "value", required = true) val value: Boolean?,
        @param:JsonProperty(value = "expectedVersion", required = true)
        @field:Schema(description = "현재 certification version. row 부재 생성은 0", example = "0")
        @field:PositiveOrZero
        val expectedVersion: Long,
    )

/** JSON boolean 토큰만 허용하고 문자열·숫자 coercion을 거부한다. */
internal class StrictNullableBooleanDeserializer : ValueDeserializer<Boolean>() {
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Boolean =
        when (parser.currentToken()) {
            JsonToken.VALUE_TRUE -> true
            JsonToken.VALUE_FALSE -> false
            else -> context.reportInputMismatch(Boolean::class.javaObjectType, "boolean 또는 null만 허용됩니다.")
        }
}
