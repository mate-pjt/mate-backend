package kr.co.mate.mate_api.application.port.out.bid.region

/** 현재 행정구역 master를 읽는 persistence 경계다. */
interface RegionMetadataQueryPort {
    /** 상위 지역까지 현재 사용 가능한 행정구역만 조회한다. */
    fun findActiveRegions(): List<RegionMetadataReadModel>
}

/** DB에서 읽은 지역 코드·표시 이름·상위 지역 관계를 application에 전달한다. */
data class RegionMetadataReadModel(
    val code: String,
    val name: String,
    val fullName: String,
    val parentCode: String?,
    val depth: Int,
)
