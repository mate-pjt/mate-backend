package kr.co.mate.mate_api.global.client.nara.dto

import com.fasterxml.jackson.annotation.JsonProperty

data class NaraBidBaseAmountDto(
    @param:JsonProperty("bidNtceNo") val bidNtceNo: String?,
    @param:JsonProperty("bidNtceOrd") val bidNtceOrd: String?,
    @param:JsonProperty("bsisAmt") val bsisAmt: Long?,
    @param:JsonProperty("pureCnstwkCost") val pureCnstwkCost: Long?,
)
