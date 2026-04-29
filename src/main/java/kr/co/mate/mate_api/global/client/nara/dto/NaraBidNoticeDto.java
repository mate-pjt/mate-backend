package kr.co.mate.mate_api.global.client.nara.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record NaraBidNoticeDto(
    @JsonProperty("bidNtceNo") String bidNtceNo,
    @JsonProperty("bidNtceOrd") String bidNtceOrd,
    @JsonProperty("bidNtceNm") String bidNtceNm,
    @JsonProperty("ntceKindNm") String ntceKindNm,
    @JsonProperty("bidMethdNm") String bidMethdNm,
    @JsonProperty("cntrctCnclsMthdNm") String cntrctCnclsMthdNm,
    @JsonProperty("bidBeginDt") String bidBeginDt,
    @JsonProperty("bidClseDt") String bidClseDt,
    @JsonProperty("opengDt") String opengDt,
    @JsonProperty("ntceInsttNm") String ntceInsttNm,
    @JsonProperty("dminsttNm") String dminsttNm,
    @JsonProperty("asignBdgtAmt") Long asignBdgtAmt,
    @JsonProperty("presmptPrce") Long presmptPrce,
    @JsonProperty("sucsfbidLwltRate") String sucsfbidLwltRate,
    @JsonProperty("bidPrtcptLmtYn") String bidPrtcptLmtYn,
    @JsonProperty("ntceDscrptYn") String ntceDscrptYn,
    @JsonProperty("rgnDutyJntcontrctYn") String rgnDutyJntcontrctYn,
    @JsonProperty("pqEvalYn") String pqEvalYn,
    @JsonProperty("arsltCmptYn") String arsltCmptYn,
    @JsonProperty("mtltyAdvcPsblYn") String mtltyAdvcPsblYn,
    @JsonProperty("dtlsBidYn") String dtlsBidYn,
    @JsonProperty("cmmnSpldmdMethdCd") String cmmnSpldmdMethdCd,
    @JsonProperty("ntceSpecDocUrl1") String ntceSpecDocUrl1,
    @JsonProperty("ntceSpecFileNm1") String ntceSpecFileNm1
) {}
