package kr.co.mate.mate_api.application.port.input.bid.region

/** 공고 필터에서 선택할 현재 행정구역 목록을 조회한다. */
interface RegionMetadataQueryUseCase {
    /** 현재 선택 가능한 상위·하위 지역을 화면 표시 순서로 반환한다. */
    fun getRegions(): RegionMetadataListResult
}

/** 공고 필터에 제공할 전체 지역 선택지다. */
data class RegionMetadataListResult(
    val items: List<RegionMetadataResult>,
)

/** 지역 코드와 표시 이름, 상위 지역 관계를 나타낸다. */
data class RegionMetadataResult(
    val code: String,
    val name: String,
    val fullName: String,
    val parentCode: String?,
    val depth: Int,
)
