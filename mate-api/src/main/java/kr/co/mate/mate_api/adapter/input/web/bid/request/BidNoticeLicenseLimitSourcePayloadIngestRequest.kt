package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * Airflow가 공고 면허제한 원문 ingest API에 전달하는 request DTO다.
 *
 * 정규화된 면허제한 목록이 아니라 나라장터 요청 파라미터와 응답 원문 JSON을 그대로 받는다.
 */
@Schema(description = "Airflow가 전달하는 공고 면허제한 원문 ingest 요청")
data class BidNoticeLicenseLimitSourcePayloadIngestRequest(
    @field:NotBlank(message = "source는 필수입니다.")
    @field:Size(max = 30, message = "source는 30자 이하여야 합니다.")
    @field:Pattern(regexp = "NARA", message = "source는 NARA만 허용합니다.")
    @field:Schema(
        description = "면허제한 원천 시스템",
        example = "NARA",
        allowableValues = ["NARA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val source: String,
    @field:NotBlank(message = "operation은 필수입니다.")
    @field:Size(max = 100, message = "operation은 100자 이하여야 합니다.")
    @field:Pattern(
        regexp = "getBidPblancListInfoLicenseLimit",
        message = "operation은 getBidPblancListInfoLicenseLimit만 허용합니다.",
    )
    @field:Schema(
        description = "나라장터 입찰공고정보서비스 면허제한 operation 이름",
        example = "getBidPblancListInfoLicenseLimit",
        allowableValues = ["getBidPblancListInfoLicenseLimit"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val operation: String,
    @field:NotBlank(message = "requestKey는 필수입니다.")
    @field:Size(max = 250, message = "requestKey는 250자 이하여야 합니다.")
    @field:Schema(
        description = "같은 면허제한 원문 batch를 멱등 처리하기 위한 고유 키",
        example = "nara-bid-license-limit:getBidPblancListInfoLicenseLimit:2026-07-05:page=1:rows=100",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestKey: String,
    @field:NotBlank(message = "bidNtceNo는 필수입니다.")
    @field:Size(max = 20, message = "bidNtceNo는 20자 이하여야 합니다.")
    @field:Schema(
        description = "나라장터 공고번호. backend가 수집 완료 여부를 공고 단위로 판단할 때 사용한다.",
        example = "20260700001",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val bidNtceNo: String,
    @field:NotBlank(message = "bidNtceOrd는 필수입니다.")
    @field:Size(max = 10, message = "bidNtceOrd는 10자 이하여야 합니다.")
    @field:Schema(
        description = "나라장터 공고차수. 같은 공고번호의 여러 차수를 구분할 때 사용한다.",
        example = "00",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val bidNtceOrd: String,
    @field:NotNull(message = "requestParams는 필수입니다.")
    @field:JsonObject(message = "requestParams는 JSON 객체여야 합니다.")
    @field:Schema(
        description = "나라장터 API 호출에 사용한 원본 요청 파라미터",
        example = """{"pageNo":1,"numOfRows":100,"inqryDiv":"1"}""",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestParams: JsonNode,
    @field:NotNull(message = "payloadJson은 필수입니다.")
    @field:JsonObject(message = "payloadJson은 JSON 객체여야 합니다.")
    @field:Schema(description = "나라장터 면허제한 API가 반환한 원문 응답 JSON", requiredMode = Schema.RequiredMode.REQUIRED)
    val payloadJson: JsonNode,
    @field:NotNull(message = "fetchedAt은 필수입니다.")
    @field:Schema(
        description = "Airflow가 원천 API 응답을 수신한 시각. offset을 포함해야 한다.",
        example = "2026-07-05T10:30:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val fetchedAt: OffsetDateTime,
)

fun BidNoticeLicenseLimitSourcePayloadIngestRequest.toCommand(): BidNoticeLicenseLimitSourcePayloadIngestCommand =
    BidNoticeLicenseLimitSourcePayloadIngestCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt,
    )
