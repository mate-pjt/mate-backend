package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.validation.JsonObject
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * Airflow가 참가가능지역 원문 JSON 저장 API에 전달하는 request DTO다.
 *
 * 나라장터 요청 정보와 응답 원문을 보존하며, 조회 범위에 따른 필드 간 규칙은 application service가 검증한다.
 */
@Schema(description = "Airflow가 전달하는 공고 참가가능지역 원문 JSON 저장 요청")
data class BidNoticeParticipationRegionSourcePayloadIngestRequest(
    @field:NotBlank(message = "source는 필수입니다.")
    @field:Size(max = 30, message = "source는 30자 이하여야 합니다.")
    @field:Pattern(regexp = "NARA", message = "source는 NARA만 허용합니다.")
    @field:Schema(
        description = "참가가능지역 정보를 제공한 원천 시스템",
        example = "NARA",
        allowableValues = ["NARA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val source: String,
    @field:NotBlank(message = "operation은 필수입니다.")
    @field:Size(max = 100, message = "operation은 100자 이하여야 합니다.")
    @field:Pattern(
        regexp = "getBidPblancListInfoPrtcptPsblRgn",
        message = "operation은 getBidPblancListInfoPrtcptPsblRgn만 허용합니다.",
    )
    @field:Schema(
        description = "나라장터 입찰공고정보서비스 참가가능지역 operation 이름",
        example = "getBidPblancListInfoPrtcptPsblRgn",
        allowableValues = ["getBidPblancListInfoPrtcptPsblRgn"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val operation: String,
    @field:NotBlank(message = "requestKey는 필수입니다.")
    @field:Size(max = 250, message = "requestKey는 250자 이하여야 합니다.")
    @field:Schema(
        description = "같은 참가가능지역 원문 JSON을 멱등 처리하기 위한 고유 키",
        example = "nara-participation-region:getBidPblancListInfoPrtcptPsblRgn:run=101:page=1",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestKey: String,
    @field:Size(max = 20, message = "bidNtceNo는 20자 이하여야 합니다.")
    @field:Schema(
        description = "나라장터 공고번호. requestScope가 BID_NOTICE이면 필수다.",
        example = "R26BK01234567",
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val bidNtceNo: String? = null,
    @field:Size(max = 10, message = "bidNtceOrd는 10자 이하여야 합니다.")
    @field:Schema(
        description = "나라장터 공고차수. requestScope가 BID_NOTICE이면 필수다.",
        example = "000",
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val bidNtceOrd: String? = null,
    @field:NotNull(message = "requestParams는 필수입니다.")
    @field:JsonObject(message = "requestParams는 JSON 객체여야 합니다.")
    @field:Schema(
        description = "나라장터 API 호출에 사용한 원본 요청 파라미터",
        example = """{"pageNo":1,"numOfRows":100}""",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val requestParams: JsonNode,
    @field:NotNull(message = "payloadJson은 필수입니다.")
    @field:JsonObject(message = "payloadJson은 JSON 객체여야 합니다.")
    @field:Schema(description = "나라장터 참가가능지역 API가 반환한 원문 응답 JSON", requiredMode = Schema.RequiredMode.REQUIRED)
    val payloadJson: JsonNode,
    @field:NotNull(message = "fetchedAt은 필수입니다.")
    @field:Schema(
        description = "Airflow가 나라장터 응답을 받은 시각. offset을 포함해야 한다.",
        example = "2026-07-10T10:30:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val fetchedAt: OffsetDateTime,
    @field:Schema(
        description = "원문 JSON의 조회 범위. 단건 공고 조회는 BID_NOTICE, 수집 실행 단위 조회는 WINDOW를 사용한다.",
        example = "WINDOW",
        allowableValues = ["BID_NOTICE", "WINDOW"],
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val requestScope: BidNoticeParticipationRegionRequestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
    @field:Positive(message = "collectionRunId는 양수여야 합니다.")
    @field:Schema(
        description = "이 원문 JSON이 속한 나라장터 수집 실행 ID. requestScope가 WINDOW이면 필수다.",
        example = "101",
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val collectionRunId: Long? = null,
    @field:Schema(
        description = "수집 실행 안에서 수행한 작업 이름. 이 API에서는 PARTICIPATION_REGION만 허용한다.",
        example = "PARTICIPATION_REGION",
        allowableValues = ["PARTICIPATION_REGION"],
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val collectionOperation: NaraCollectionRunOperation? = null,
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
)

/**
 * Web 요청 값을 application service가 사용하는 command로 변환한다.
 * @receiver 기존 원문 접수 HTTP 본문이다.
 * @return 원문과 선택적 owner를 보존하며 실제 처리권은 저장 transaction에서 검산한다.
 * @throws kr.co.mate.mate_api.global.exception.MateException owner 형식 오류는 NRC001이다.
 */
fun BidNoticeParticipationRegionSourcePayloadIngestRequest.toCommand(): BidNoticeParticipationRegionSourcePayloadIngestCommand =
    BidNoticeParticipationRegionSourcePayloadIngestCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        bidNtceNo = bidNtceNo.blankToNull(),
        bidNtceOrd = bidNtceOrd.blankToNull(),
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt,
        requestScope = requestScope,
        collectionRunId = collectionRunId,
        collectionOperation = collectionOperation,
        rangeOwnership = rangeOwnership?.toOwnership(collectionRunId),
    )

private fun String?.blankToNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
