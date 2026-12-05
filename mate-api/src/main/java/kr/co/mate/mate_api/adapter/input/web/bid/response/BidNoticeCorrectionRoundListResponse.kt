package kr.co.mate.mate_api.adapter.input.web.bid.response

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundResult
import java.time.OffsetDateTime

/** 공고 상세의 정정 타임라인에 보여 줄 공개 차수 목록이다. */
@Schema(description = "같은 원본 공고번호의 공개 정정 차수 목록")
@JsonInclude(JsonInclude.Include.ALWAYS)
data class BidNoticeCorrectionRoundListResponse(
    @field:Schema(description = "최신 차수부터 정렬한 공개 차수. 현재 차수를 포함한다", requiredMode = Schema.RequiredMode.REQUIRED)
    val items: List<BidNoticeCorrectionRoundItemResponse>,
)

/** 차수 하나의 상세 이동 ID와 표시 값이다. */
@Schema(description = "공개 정정 차수")
@JsonInclude(JsonInclude.Include.ALWAYS)
data class BidNoticeCorrectionRoundItemResponse(
    @field:Schema(description = "이 차수 상세로 이동할 backend 공고 ID", example = "123", requiredMode = Schema.RequiredMode.REQUIRED)
    val bidNoticeId: Long,
    @field:Schema(description = "나라장터 원본 공고번호", example = "R26BK01234567", requiredMode = Schema.RequiredMode.REQUIRED)
    val bidNtceNo: String,
    @field:Schema(description = "나라장터 공고 차수. 앞자리 0을 보존한 문자열", example = "001", requiredMode = Schema.RequiredMode.REQUIRED)
    val bidNtceOrd: String,
    @field:Schema(
        description = "나라장터가 제공한 이 차수의 공고 변경·취소 시각",
        example = "2026-08-11T14:30:00+09:00",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
        format = "date-time",
    )
    val noticeChangedAt: OffsetDateTime?,
    @field:Schema(
        description = "나라장터가 제공한 이 차수의 공고 변경·취소 사유",
        example = "공동수급협정서 접수 여부 변경",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
    )
    val changeReason: String?,
    @field:Schema(
        description = "나라장터 공고 게시일시",
        example = "2026-08-11T14:30:00+09:00",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
        format = "date-time",
    )
    val noticePublishedAt: OffsetDateTime?,
    @field:Schema(description = "사용자가 지금 열어 본 차수인지 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    val current: Boolean,
)

/** application 결과의 서비스 시간대 시각을 응답 시간대의 offset 시각으로 바꿔 HTTP DTO로 변환한다. */
fun BidNoticeCorrectionRoundResult.toResponse(): BidNoticeCorrectionRoundListResponse =
    BidNoticeCorrectionRoundListResponse(
        items =
            items.map { item ->
                BidNoticeCorrectionRoundItemResponse(
                    bidNoticeId = item.bidNoticeId,
                    bidNtceNo = item.bidNtceNo,
                    bidNtceOrd = item.bidNtceOrd,
                    noticeChangedAt = item.noticeChangedAt.toResponseOffsetDateTime(),
                    changeReason = item.changeReason,
                    noticePublishedAt = item.noticePublishedAt.toResponseOffsetDateTime(),
                    current = item.current,
                )
            },
    )
