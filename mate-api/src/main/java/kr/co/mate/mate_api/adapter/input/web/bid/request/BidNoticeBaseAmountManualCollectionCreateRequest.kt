package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.global.security.AdminRequestActor

@Schema(description = "운영자 기초금액/A 일회성 수집 요청")
data class BidNoticeBaseAmountManualCollectionCreateRequest(
    @field:Schema(
        description = "클라이언트가 생성하는 필수 멱등 키. 같은 요청의 재전송에는 같은 키를, 새로운 수집 요청에는 새로운 키를 사용합니다.",
        example = "base-amount-manual-20260729-001",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    @field:NotBlank
    @field:Size(max = 250)
    val idempotencyKey: String,
    @field:Positive
    val bidNoticeId: Long,
    @field:NotNull
    val targetType: BidNoticeBaseAmountCollectionTargetType,
)

fun BidNoticeBaseAmountManualCollectionCreateRequest.toCommand(
    actor: AdminRequestActor,
): BidNoticeBaseAmountManualCollectionCreateCommand =
    BidNoticeBaseAmountManualCollectionCreateCommand(
        idempotencyKey = idempotencyKey,
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        requestedByPrincipal = actor.principal,
        requestedByOperatorId = actor.operatorId,
    )
