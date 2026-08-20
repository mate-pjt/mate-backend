package kr.co.mate.mate_api.adapter.input.web.companypreference.request

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import kr.co.mate.mate_api.adapter.input.web.company.request.StrictPreferredBidNoticeAmountRangeDeserializer
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import tools.jackson.databind.annotation.JsonDeserialize

/** 필수 enum 하나만 받아 회사 희망 입찰공고 금액대를 수정하는 요청이다. */
data class UpdateCompanyBidNoticePreferenceRequest
    @JsonCreator(mode = JsonCreator.Mode.PROPERTIES)
    constructor(
        @param:JsonProperty(value = "preferredBidNoticeAmountRange", required = true)
        @param:JsonDeserialize(using = StrictPreferredBidNoticeAmountRangeDeserializer::class)
        val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange,
    )
