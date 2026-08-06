package kr.co.mate.mate_api.application.port.out.nara

interface NaraMarketPort {
    fun getBaseAmounts(bidNtceNo: String): List<NaraBidBaseAmount>

    fun getParticipationRegions(bidNtceNo: String): List<NaraBidRegion>
}
