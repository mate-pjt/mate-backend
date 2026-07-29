package kr.co.mate.mate_api.adapter.out.nara.dto

import com.fasterxml.jackson.annotation.JsonProperty

data class NaraBidNoticeDto(
    @param:JsonProperty("bidNtceNo") val bidNtceNo: String?,
    @param:JsonProperty("bidNtceOrd") val bidNtceOrd: String?,
    @param:JsonProperty("bidNtceNm") val bidNtceNm: String?,
    @param:JsonProperty("chgDt") val chgDt: String?,
    @param:JsonProperty("rgstDt") val rgstDt: String?,
    @param:JsonProperty("ntceKindNm") val ntceKindNm: String?,
    @param:JsonProperty("bidMethdNm") val bidMethdNm: String?,
    @param:JsonProperty("cntrctCnclsMthdNm") val cntrctCnclsMthdNm: String?,
    @param:JsonProperty("bidBeginDt") val bidBeginDt: String?,
    @param:JsonProperty("bidClseDt") val bidClseDt: String?,
    @param:JsonProperty("opengDt") val opengDt: String?,
    @param:JsonProperty("ntceInsttNm") val ntceInsttNm: String?,
    @param:JsonProperty("dminsttNm") val dminsttNm: String?,
    @param:JsonProperty("asignBdgtAmt") val asignBdgtAmt: Long?,
    @param:JsonProperty("presmptPrce") val presmptPrce: Long?,
    @param:JsonProperty("sucsfbidLwltRate") val sucsfbidLwltRate: String?,
    @param:JsonProperty("bidPrtcptLmtYn") val bidPrtcptLmtYn: String?,
    @param:JsonProperty("ntceDscrptYn") val ntceDscrptYn: String?,
    @param:JsonProperty("rgnDutyJntcontrctYn") val rgnDutyJntcontrctYn: String?,
    @param:JsonProperty("pqEvalYn") val pqEvalYn: String?,
    @param:JsonProperty("arsltCmptYn") val arsltCmptYn: String?,
    @param:JsonProperty("mtltyAdvcPsblYn") val mtltyAdvcPsblYn: String?,
    @param:JsonProperty("dtlsBidYn") val dtlsBidYn: String?,
    @param:JsonProperty("cmmnSpldmdMethdCd") val cmmnSpldmdMethdCd: String?,
    @param:JsonProperty("ntceSpecDocUrl1") val ntceSpecDocUrl1: String?,
    @param:JsonProperty("ntceSpecFileNm1") val ntceSpecFileNm1: String?,
)
