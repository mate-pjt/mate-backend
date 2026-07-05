package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

/**
 * `GET /internal/v1/nara/bid-notices/license-limit-collection-targets`의 query parameter 묶음이다.
 *
 * Airflow는 사람이 읽기 쉬운 businessType 값을 보내고, backend는 이를 내부 공고 유형 enum으로 바꿔 조회한다.
 */
@Schema(description = "공고 면허제한 수집 대상 조회 조건")
data class BidNoticeLicenseLimitCollectionTargetRequest(
    @field:Schema(
        description = "대상 선정 모드",
        example = "RECENT",
        defaultValue = "RECENT",
        allowableValues = ["RECENT", "BACKFILL", "RETRY_FAILED"],
    )
    val mode: CollectionTargetMode = CollectionTargetMode.RECENT,
    @field:Schema(description = "업무구분. 공사/용역/물품을 지원하며 blank면 전체 유형을 조회한다.", example = "공사", defaultValue = "공사")
    val businessType: String? = DEFAULT_BUSINESS_TYPE,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "공고일 시작일. BACKFILL 조회에서 주로 사용한다.", example = "2026-07-01", type = "string", format = "date")
    val fromBidNoticeDate: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "공고일 종료일. BACKFILL 조회에서 주로 사용한다.", example = "2026-07-31", type = "string", format = "date")
    val toBidNoticeDate: LocalDate? = null,
    @field:Schema(description = "마감 전 공고만 조회할지 여부. 생략하면 RECENT에서는 true, 나머지 모드에서는 false로 처리한다.")
    val onlyOpen: Boolean? = null,
    @field:Schema(description = "실패/부분 실패 이력을 재수집 대상으로 포함할지 여부", example = "false", defaultValue = "false")
    val includeFailed: Boolean = false,
    @field:Min(1)
    @field:Max(1000L)
    @field:Schema(description = "반환 개수. 최대 1000", example = "100", defaultValue = "100", minimum = "1", maximum = "1000")
    val limit: Int = BidNoticeLicenseLimitCollectionTargetQuery.DEFAULT_LIMIT,
)

/**
 * Web request DTO를 면허제한 수집 대상 조회 query로 바꾼다.
 */
fun BidNoticeLicenseLimitCollectionTargetRequest.toQuery(): BidNoticeLicenseLimitCollectionTargetQuery {
    validate()

    return BidNoticeLicenseLimitCollectionTargetQuery(
        mode = mode,
        bidType = businessType.toBidTypeOrNull(),
        fromBidNoticeDate = fromBidNoticeDate,
        toBidNoticeDate = toBidNoticeDate,
        onlyOpen = onlyOpen ?: (mode == CollectionTargetMode.RECENT),
        includeFailed = includeFailed,
        limit = limit,
    )
}

private fun BidNoticeLicenseLimitCollectionTargetRequest.validate() {
    if (limit !in 1..BidNoticeLicenseLimitCollectionTargetQuery.MAX_LIMIT) {
        invalidInput("limit은 1 이상 ${BidNoticeLicenseLimitCollectionTargetQuery.MAX_LIMIT} 이하여야 합니다.")
    }
    if (fromBidNoticeDate != null && toBidNoticeDate != null && fromBidNoticeDate.isAfter(toBidNoticeDate)) {
        invalidInput("fromBidNoticeDate는 toBidNoticeDate보다 늦을 수 없습니다.")
    }
    businessType.toBidTypeOrNull()
}

private fun String?.toBidTypeOrNull(): BidType? {
    val normalized = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null

    return BidType.entries.firstOrNull { it.description == normalized || it.name == normalized }
        ?: invalidInput("지원하지 않는 businessType입니다. businessType=$normalized")
}

private fun invalidInput(message: String): Nothing =
    throw MateException(
        GlobalErrorCode.INVALID_INPUT_VALUE,
        message,
    )

private const val DEFAULT_BUSINESS_TYPE = "공사"
