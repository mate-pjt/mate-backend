package kr.co.mate.mate_api.application.port.out.nara

interface NaraMarketPort {
    fun getBidNotices(
        inqryDiv: String,
        inqryBgnDt: String,
        inqryEndDt: String,
        pageNo: Int,
    ): List<NaraBidNotice>

    fun getBaseAmounts(bidNtceNo: String): List<NaraBidBaseAmount>

    fun getParticipationRegions(bidNtceNo: String): List<NaraBidRegion>
}
