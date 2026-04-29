package kr.co.mate.mate_api.global.client.nara.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record NaraBidRegionDto(
    @JsonProperty("bidNtceNo") String bidNtceNo,
    @JsonProperty("bidNtceOrd") String bidNtceOrd,
    @JsonProperty("prtcptPsblRgnNm") String prtcptPsblRgnNm,
    @JsonProperty("prtcptPsblRgnCd") String prtcptPsblRgnCd
) {}
