package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

@Schema(description = "Airflow가 전달하는 나라장터 원본 payload 저장 요청")
data class BidNoticeListSourcePayloadIngestRequest(
    @field:NotBlank(message = "source는 필수입니다.")
    @field:Size(max = 30, message = "source는 30자 이하여야 합니다.")
    @field:Pattern(regexp = "NARA", message = "source는 NARA만 허용합니다.")
    @field:Schema(
        description = "원본 데이터 출처. 1차 수집은 나라장터만 허용한다.",
        example = "NARA",
        maxLength = 30,
        allowableValues = ["NARA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val source: String,
    @field:NotNull(message = "operation은 필수입니다.")
    @field:Schema(
        description = "나라장터 OpenAPI operation 식별자",
        example = "GET_BID_PBLANC_LIST_INFO_CNSTWK",
        maxLength = 100,
        allowableValues = [
            "GET_BID_PBLANC_LIST_INFO_CNSTWK",
            "GET_BID_PBLANC_LIST_INFO_THNG",
            "GET_BID_PBLANC_LIST_INFO_SERVC",
        ],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val operation: NaraSourceOperation,
    @field:NotNull(message = "collectionMode는 필수입니다.")
    @field:Schema(
        description = "수집 모드. 증분 수집 또는 백필 수집을 구분한다.",
        example = "INCREMENTAL",
        maxLength = 30,
        allowableValues = ["BACKFILL", "INCREMENTAL"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val collectionMode: SourceCollectionMode,
    @field:NotBlank(message = "requestKey는 필수입니다.")
    @field:Size(max = 200, message = "requestKey는 200자 이하여야 합니다.")
    @field:Schema(
        description = "동일 요청을 멱등 처리하기 위한 고유 키",
        example = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
        maxLength = 200,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestKey: String,
    @field:NotNull(message = "requestParams는 필수입니다.")
    @field:JsonObject(message = "requestParams는 JSON 객체여야 합니다.")
    @field:Schema(
        description = "나라장터 API 호출에 사용한 원본 요청 파라미터",
        example = """{"inqryDiv":"1","inqryBgnDt":"202606131000","inqryEndDt":"202606131029","pageNo":1,"numOfRows":100}""",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestParams: JsonNode,
    @field:NotNull(message = "payloadJson은 필수입니다.")
    @field:JsonObject(message = "payloadJson은 JSON 객체여야 합니다.")
    @field:Schema(
        description = "나라장터 API가 반환한 원본 응답 JSON",
        example = """{"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}}""",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val payloadJson: JsonNode,
    @field:NotNull(message = "fetchedAt은 필수입니다.")
    @field:Schema(
        description = "Airflow가 원본 API 응답을 수신한 시각. offset을 포함해야 한다.",
        example = "2026-06-18T03:00:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val fetchedAt: OffsetDateTime,
    @field:Positive(message = "collectionRunId는 양수여야 합니다.")
    @field:Schema(
        description = "이 원문 JSON이 속한 나라장터 수집 실행 ID. 수집 실행 흐름이 아닐 때는 비운다.",
        example = "101",
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val collectionRunId: Long? = null,
    @field:Schema(
        description = "수집 실행 안에서 이 원문 JSON을 만든 작업 이름. 공고 목록 저장 API에서는 BID_NOTICE_LIST만 사용한다.",
        example = "BID_NOTICE_LIST",
        allowableValues = ["BID_NOTICE_LIST"],
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val collectionOperation: NaraCollectionRunOperation? = null,
    @field:Schema(description = "범위 수집의 최초 claim identity. 인증 비밀이 아니며 현재 저장 권한은 서버가 검산한다.")
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
)

/**
 * HTTP 원문과 선택적 owner를 강제 숫자 변환 없이 application 입력으로 옮긴다.
 * @receiver 내부 원문 접수 API가 받은 JSON 본문이다.
 * @return 원문·실제 run과 선택적 owner이며 legacy의 생략은 그대로 보존한다.
 * @throws MateException owner의 run/문자열 identity 형식이 잘못되면 NRC001이다.
 */
fun BidNoticeListSourcePayloadIngestRequest.toCommand(): BidNoticeListSourcePayloadIngestCommand =
    BidNoticeListSourcePayloadIngestCommand(
        source = source,
        operation = operation,
        collectionMode = collectionMode,
        requestKey = requestKey,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        rangeOwnership = rangeOwnership?.toOwnership(collectionRunId),
    )
