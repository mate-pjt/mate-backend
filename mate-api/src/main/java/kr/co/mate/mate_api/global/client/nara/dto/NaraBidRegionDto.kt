package kr.co.mate.mate_api.global.client.nara.dto

import com.fasterxml.jackson.annotation.JsonProperty

data class NaraBidRegionDto(
    @param:JsonProperty("bidNtceNo") val bidNtceNo: String?,
    @param:JsonProperty("bidNtceOrd") val bidNtceOrd: String?,
    @param:JsonProperty("prtcptPsblRgnNm") val prtcptPsblRgnNm: String?,
    @param:JsonProperty("prtcptPsblRgnCd") val prtcptPsblRgnCd: String?,
)
