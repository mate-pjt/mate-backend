package kr.co.mate.mate_api.application.service.bid.region

import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataResult
import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataQueryPort
import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataReadModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RegionMetadataQueryServiceTest {
    @Test
    fun `현재 지역 read model을 필터용 계층 결과로 그대로 변환한다`() {
        val regions =
            listOf(
                RegionMetadataReadModel("44", "충청남도", "충청남도", null, 1),
                RegionMetadataReadModel("44710", "금산군", "충청남도 금산군", "44", 2),
            )
        val service =
            RegionMetadataQueryService(
                object : RegionMetadataQueryPort {
                    override fun findActiveRegions(): List<RegionMetadataReadModel> = regions
                },
            )

        val result = service.getRegions()

        assertThat(result.items)
            .containsExactly(
                RegionMetadataResult("44", "충청남도", "충청남도", null, 1),
                RegionMetadataResult("44710", "금산군", "충청남도 금산군", "44", 2),
            )
    }
}
