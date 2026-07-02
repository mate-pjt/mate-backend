package kr.co.mate.mate_api.adapter.input.web.industry.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalDateTime

/**
 * Airflow가 업종 마스터 bulk 저장을 위해 backend internal API에 전달하는 request DTO다.
 *
 * 나라장터 원천 필드명을 그대로 노출하지 않고, backend application command가 이해하는
 * 도메인 의미에 맞춘 이름으로 전달받는다.
 */
@Schema(description = "Airflow가 전달하는 업종 마스터 bulk 저장 요청")
data class IndustryMasterBulkUpsertRequest(
    @field:NotBlank(message = "requestKey는 필수입니다.")
    @field:Size(max = 200, message = "requestKey는 200자 이하여야 합니다.")
    @field:Schema(
        description = "Airflow가 같은 batch를 추적하기 위해 만든 요청 키. 이번 API에서는 응답과 로그 추적에 사용한다.",
        example = "nara-industry-master:2026-07-02:001",
        maxLength = 200,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestKey: String,
    @field:NotBlank(message = "source는 필수입니다.")
    @field:Size(max = 30, message = "source는 30자 이하여야 합니다.")
    @field:Pattern(regexp = "NARA", message = "source는 NARA만 허용합니다.")
    @field:Schema(
        description = "업종 마스터 원천 시스템. 1차 계약은 나라장터만 허용한다.",
        example = "NARA",
        maxLength = 30,
        allowableValues = ["NARA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val source: String,
    @field:NotBlank(message = "operation은 필수입니다.")
    @field:Size(max = 100, message = "operation은 100자 이하여야 합니다.")
    @field:Pattern(
        regexp = "getIndstrytyBaseLawrgltInfoList",
        message = "operation은 getIndstrytyBaseLawrgltInfoList만 허용합니다.",
    )
    @field:Schema(
        description = "나라장터 업종 및 근거법규서비스 operation 이름",
        example = "getIndstrytyBaseLawrgltInfoList",
        maxLength = 100,
        allowableValues = ["getIndstrytyBaseLawrgltInfoList"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val operation: String,
    @field:Schema(
        description = "Airflow가 업종 마스터 원천 데이터를 수집한 시각. 현재는 저장 command로 넘기지 않고 추적용 metadata로만 받는다.",
        example = "2026-07-02T21:20:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val collectedAt: LocalDateTime? = null,
    @field:Valid
    @field:NotEmpty(message = "items는 1개 이상이어야 합니다.")
    @field:Schema(description = "저장하거나 갱신할 업종 마스터 item 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    val items: List<IndustryMasterBulkUpsertItemRequest>,
)

/**
 * 업종 마스터 bulk request 안에 들어가는 업종 item DTO다.
 *
 * 하나의 item은 나라장터 업종 코드 하나를 의미하며,
 * `categoryCodes`는 Mate 화면용 대분류에 연결할 코드 목록이다.
 */
@Schema(description = "업종 마스터 bulk 저장 item")
data class IndustryMasterBulkUpsertItemRequest(
    @field:NotBlank(message = "업종 코드는 필수입니다.")
    @field:Size(max = 20, message = "업종 코드는 20자 이하여야 합니다.")
    @field:Schema(
        description = "나라장터 indstrytyCd이며 Mate 업종 매칭의 기준값이다.",
        example = "0031",
        maxLength = 20,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val code: String,
    @field:NotBlank(message = "업종명은 필수입니다.")
    @field:Size(max = 200, message = "업종명은 200자 이하여야 합니다.")
    @field:Schema(
        description = "사용자에게 보여주는 업종명이다.",
        example = "전기공사업",
        maxLength = 200,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val name: String,
    @field:Size(max = 20, message = "업종분류코드는 20자 이하여야 합니다.")
    @field:Schema(description = "나라장터 공식 업종분류 코드. Mate 화면용 대분류 코드가 아니다.", example = "04", maxLength = 20)
    val classificationCode: String? = null,
    @field:Size(max = 100, message = "업종분류명은 100자 이하여야 합니다.")
    @field:Schema(description = "나라장터 공식 업종분류명. Mate 화면용 대분류명이 아니다.", example = "전기/통신/소방", maxLength = 100)
    val classificationName: String? = null,
    @field:Size(max = 200, message = "근거 법령명은 200자 이하여야 합니다.")
    @field:Schema(description = "나라장터가 제공한 근거 법령명", example = "전기공사업법", maxLength = 200)
    val baseLawName: String? = null,
    @field:Size(max = 200, message = "근거 법령 조항명은 200자 이하여야 합니다.")
    @field:Schema(description = "나라장터가 제공한 근거 법령 조항명", example = "제4조", maxLength = 200)
    val baseLawArticle: String? = null,
    @field:Size(max = 1000, message = "근거 법령 URL은 1000자 이하여야 합니다.")
    @field:Schema(description = "나라장터가 제공한 근거 법령 URL", example = "https://example.com/law")
    val baseLawUrl: String? = null,
    @field:Schema(description = "나라장터가 제공한 관련 규정 원문", example = "관련 규정 원문")
    val relatedRegulation: String? = null,
    @field:Schema(description = "나라장터가 제공한 포함 면허 또는 관련 면허 원문", example = "포함 면허 원문")
    val includedLicenseText: String? = null,
    @field:Schema(description = "나라장터 기준 업종 사용 여부", example = "true")
    val active: Boolean = true,
    @field:Schema(
        description = "나라장터 기준 업종 등록 일시. Mate DB row 생성 시각과 의미가 다르다.",
        example = "2020-01-01T00:00:00",
        type = "string",
        format = "date-time",
    )
    val registeredAt: LocalDateTime? = null,
    @field:Schema(
        description = "나라장터 기준 업종 변경 일시. Mate DB row 수정 시각과 의미가 다르다.",
        example = "2025-01-01T00:00:00",
        type = "string",
        format = "date-time",
    )
    val changedAt: LocalDateTime? = null,
    @field:Schema(
        description = "Mate 화면용 대분류 코드 목록. 비어 있으면 ETC로 보정한다.",
        example = """["ELECTRIC_COMM_FIRE"]""",
    )
    val categoryCodes: List<String> = emptyList(),
)
