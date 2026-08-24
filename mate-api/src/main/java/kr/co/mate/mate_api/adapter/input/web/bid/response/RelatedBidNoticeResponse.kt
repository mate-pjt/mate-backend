package kr.co.mate.mate_api.adapter.input.web.bid.response

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeRelationType
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 같은 업종·품목 최근공고의 count 없는 공개 Slice다. */
@Schema(description = "같은 업종·품목 최근공고 Slice")
@JsonInclude(JsonInclude.Include.ALWAYS)
data class RelatedBidNoticeResponse(
    @field:Schema(
        description =
            "실제로 적용한 exact-match 기준(INDUSTRY, DETAILED_ITEM, ITEM_CLASSIFICATION). " +
                "기준을 만들 수 없으면 null",
        implementation = String::class,
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val relationType: RelatedBidNoticeRelationType?,
    @field:Schema(description = "관련 활성 공고 카드", requiredMode = Schema.RequiredMode.REQUIRED)
    val items: List<RelatedBidNoticeItemResponse>,
    @field:Schema(
        description = "0부터 시작하는 page 번호",
        example = "0",
        minimum = "0",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val page: Int,
    @field:Schema(
        description = "요청한 page 크기",
        example = "20",
        minimum = "1",
        maximum = "100",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val size: Int,
    @field:Schema(description = "다음 page 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    val hasNext: Boolean,
)

/** 상세 이동 identity와 화면 표시 사실만 포함한 관련 공고 카드다. */
@Schema(description = "관련 최근공고 카드")
@JsonInclude(JsonInclude.Include.ALWAYS)
data class RelatedBidNoticeItemResponse(
    @field:Schema(description = "backend 공고 ID", example = "123", requiredMode = Schema.RequiredMode.REQUIRED)
    val bidNoticeId: Long,
    @field:Schema(
        description = "상세 이동에 사용할 canonical 분류번호. 업종 관계이면 null",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
    )
    val bidClsfcNo: String?,
    @field:Schema(
        description = "target 공고의 알려진 분류 수",
        example = "2",
        minimum = "0",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val knownClassificationCount: Int,
    @field:Schema(description = "공고명", example = "환경개선공사", requiredMode = Schema.RequiredMode.REQUIRED)
    val noticeName: String,
    @field:Schema(description = "공고 업무 구분", example = "CONSTRUCTION", requiredMode = Schema.RequiredMode.REQUIRED)
    val bidType: BidType,
    @field:Schema(
        description = "최종 정상 수집 기준 참가 가능 지역 표시명",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
    )
    val participationRegionDisplayName: String?,
    @field:Schema(
        description = "나라장터 공고 게시일시",
        example = "2026-07-01T09:00:00+09:00",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        type = "string",
        format = "date-time",
    )
    val noticePublishedAt: OffsetDateTime?,
    @field:Schema(
        description = "상세와 같은 표시용 사업금액(추정가격 + 부가가치세). 대체 금액을 사용하지 않음",
        example = "80900909",
        nullable = true,
        requiredMode = Schema.RequiredMode.REQUIRED,
        format = "int64",
        minimum = "0",
    )
    val projectAmount: Long?,
    @field:Schema(description = "사업금액 제공 상태", requiredMode = Schema.RequiredMode.REQUIRED)
    val projectAmountAvailability: BidNoticeValueAvailability,
)

/** application 결과를 점수나 persistence 근거가 없는 HTTP DTO로 변환한다. */
fun RelatedBidNoticeResult.toResponse(): RelatedBidNoticeResponse =
    RelatedBidNoticeResponse(
        relationType = relationType,
        items =
            items.map { item ->
                RelatedBidNoticeItemResponse(
                    bidNoticeId = item.bidNoticeId,
                    bidClsfcNo = item.bidClsfcNo,
                    knownClassificationCount = item.knownClassificationCount,
                    noticeName = item.noticeName,
                    bidType = item.bidType,
                    participationRegionDisplayName = item.participationRegionDisplayName,
                    noticePublishedAt = item.noticePublishedAt.toResponseOffsetDateTime(),
                    projectAmount = item.projectAmount?.longValue(),
                    projectAmountAvailability = item.projectAmountAvailability,
                )
            },
        page = page,
        size = size,
        hasNext = hasNext,
    )
