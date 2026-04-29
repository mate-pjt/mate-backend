package kr.co.mate.mate_api.global.client.nara.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record NaraBidBaseAmountDto(
    @JsonProperty("bidNtceNo") String bidNtceNo,
    @JsonProperty("bidNtceOrd") String bidNtceOrd,
    @JsonProperty("bsisAmt") Long bsisAmt,
    @JsonProperty("pureCnstwkCost") Long pureCnstwkCost
) {}
