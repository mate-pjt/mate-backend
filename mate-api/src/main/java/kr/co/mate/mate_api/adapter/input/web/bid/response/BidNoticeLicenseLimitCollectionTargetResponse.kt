package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionReason
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetItem
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetResult
import java.time.OffsetDateTime

/**
 * 공고 면허제한 수집 대상 조회 API의 최상위 data payload다.
 */
@Schema(description = "공고 면허제한 수집 대상 조회 결과")
data class BidNoticeLicenseLimitCollectionTargetResponse(
    @field:Schema(description = "면허제한 수집 대상 공고 목록")
    val items: List<BidNoticeLicenseLimitCollectionTargetItemResponse>,
    @field:Schema(description = "조건에 맞는 전체 후보 수. 1차 구현에서 계산하지 않으면 null이다.", example = "1280", nullable = true)
    val totalCandidateCount: Long?,
    @field:Schema(description = "이번 응답으로 반환한 공고 수", example = "100")
    val returnedCount: Int,
)

/**
 * Airflow가 나라장터 면허제한 API를 호출할 때 사용할 공고 한 건이다.
 */
@Schema(description = "면허제한 수집 대상 공고")
data class BidNoticeLicenseLimitCollectionTargetItemResponse(
    @field:Schema(description = "backend 공고 ID", example = "1")
    val bidNoticeId: Long,
    @field:Schema(description = "나라장터 공고번호", example = "R25BK00937461")
    val bidNtceNo: String,
    @field:Schema(description = "나라장터 공고차수", example = "000")
    val bidNtceOrd: String,
    @field:Schema(description = "업무구분", example = "공사")
    val businessType: String,
    @field:Schema(description = "공고명", example = "문성고등학교 비탈면공사 수의계약 안내공고")
    val bidNoticeName: String,
    @field:Schema(description = "공고일", example = "2026-07-01T10:00:00+09:00", type = "string", format = "date-time")
    val bidNoticeDate: OffsetDateTime?,
    @field:Schema(description = "투찰 마감일", example = "2026-07-10T10:00:00+09:00", type = "string", format = "date-time")
    val bidCloseDate: OffsetDateTime?,
    @field:Schema(description = "수집 대상으로 선정된 이유", example = "LICENSE_LIMIT_NOT_COLLECTED")
    val collectionReason: BidNoticeLicenseLimitCollectionReason,
)

fun BidNoticeLicenseLimitCollectionTargetResult.toResponse(): BidNoticeLicenseLimitCollectionTargetResponse =
    BidNoticeLicenseLimitCollectionTargetResponse(
        items = items.map { it.toResponse() },
        totalCandidateCount = totalCandidateCount,
        returnedCount = items.size,
    )

private fun BidNoticeLicenseLimitCollectionTargetItem.toResponse(): BidNoticeLicenseLimitCollectionTargetItemResponse =
    BidNoticeLicenseLimitCollectionTargetItemResponse(
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        businessType = businessType,
        bidNoticeName = bidNoticeName,
        bidNoticeDate = bidNoticeDate,
        bidCloseDate = bidCloseDate,
        collectionReason = collectionReason,
    )
