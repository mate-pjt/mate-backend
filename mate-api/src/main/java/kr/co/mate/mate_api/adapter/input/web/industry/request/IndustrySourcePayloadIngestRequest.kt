package kr.co.mate.mate_api.adapter.input.web.industry.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * Airflow가 업종 마스터 원문 ingest API에 전달하는 request DTO다.
 *
 * 정규화된 업종 item 목록이 아니라 나라장터 요청 파라미터와 응답 원문 JSON을 그대로 받는다.
 */
@Schema(description = "Airflow가 전달하는 업종 마스터 원문 ingest 요청")
data class IndustrySourcePayloadIngestRequest(
    @field:NotBlank(message = "source는 필수입니다.")
    @field:Size(max = 30, message = "source는 30자 이하여야 합니다.")
    @field:Pattern(regexp = "NARA", message = "source는 NARA만 허용합니다.")
    @field:Schema(
        description = "업종 마스터 원천 시스템",
        example = "NARA",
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
        allowableValues = ["getIndstrytyBaseLawrgltInfoList"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val operation: String,
    @field:NotBlank(message = "requestKey는 필수입니다.")
    @field:Size(max = 200, message = "requestKey는 200자 이하여야 합니다.")
    @field:Schema(
        description = "같은 업종 원문 batch를 멱등 처리하기 위한 고유 키",
        example = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestKey: String,
    @field:NotNull(message = "requestParams는 필수입니다.")
    @field:JsonObject(message = "requestParams는 JSON 객체여야 합니다.")
    @field:Schema(
        description = "나라장터 API 호출에 사용한 원본 요청 파라미터",
        example = """{"pageNo":1,"numOfRows":3000}""",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestParams: JsonNode,
    @field:NotNull(message = "payloadJson은 필수입니다.")
    @field:JsonObject(message = "payloadJson은 JSON 객체여야 합니다.")
    @field:Schema(description = "나라장터 업종 API가 반환한 원문 응답 JSON", requiredMode = Schema.RequiredMode.REQUIRED)
    val payloadJson: JsonNode,
    @field:NotNull(message = "fetchedAt은 필수입니다.")
    @field:Schema(
        description = "Airflow가 원천 API 응답을 수신한 시각. offset을 포함해야 한다.",
        example = "2026-07-02T21:20:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val fetchedAt: OffsetDateTime,
)

fun IndustrySourcePayloadIngestRequest.toCommand(): IndustrySourcePayloadIngestCommand =
    IndustrySourcePayloadIngestCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt,
    )
