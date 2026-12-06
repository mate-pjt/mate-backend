package kr.co.mate.mate_api.adapter.input.web.companyregistration.request

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.adapter.input.web.company.request.StrictPreferredBidNoticeAmountRangeDeserializer
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 회사 공개값을 재전송하지 않고 현재 connection과 최초 소속 선택만 받는다. */
data class CreateUnverifiedCompanyRegistrationRequest(
    val connectionId: UUID,
    @param:JsonDeserialize(using = StrictPreferredBidNoticeAmountRangeDeserializer::class)
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
    val representative: Boolean,
    @field:Size(max = 30)
    val positionName: String?,
    @field:Valid
    val manualProfile: CompanyRegistrationManualProfileRequest? = null,
)
