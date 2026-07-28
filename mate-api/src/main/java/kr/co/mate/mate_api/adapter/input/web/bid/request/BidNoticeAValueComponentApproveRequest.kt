package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import java.time.OffsetDateTime

data class BidNoticeAValueComponentApproveRequest(
    @field:NotBlank
    @field:Pattern(regexp = "^[A-Z][A-Z0-9_]{0,99}$")
    val componentCode: String,
    @field:NotBlank
    @field:Size(max = 200)
    val componentName: String,
    val inclusionMode: BidNoticeAValueComponentInclusionMode,
    @field:Size(max = 100)
    val sourceFlagField: String?,
    val effectiveFrom: OffsetDateTime,
    val effectiveTo: OffsetDateTime? = null,
    @field:NotBlank
    @field:Size(max = 500)
    val officialSource: String,
    @field:Size(max = 100)
    val officialVersion: String?,
    @field:NotBlank
    @field:Size(max = 100)
    val approvedBy: String,
)

fun BidNoticeAValueComponentApproveRequest.toCommand(definitionId: Long): BidNoticeAValueComponentApproveCommand =
    BidNoticeAValueComponentApproveCommand(
        definitionId = definitionId,
        componentCode = componentCode,
        componentName = componentName,
        inclusionMode = inclusionMode,
        sourceFlagField = sourceFlagField,
        effectiveFrom = effectiveFrom,
        effectiveTo = effectiveTo,
        officialSource = officialSource,
        officialVersion = officialVersion,
        approvedBy = approvedBy,
    )
