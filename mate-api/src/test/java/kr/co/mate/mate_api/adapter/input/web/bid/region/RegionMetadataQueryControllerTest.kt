package kr.co.mate.mate_api.adapter.input.web.bid.region

import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataListResult
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataResult
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(RegionMetadataQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, RegionAuthorizationConfigurer::class)
class RegionMetadataQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: RegionMetadataQueryUseCase

    @Test
    @DisplayName("로그인하지 않아도 지역 code와 상위 지역을 조회한다")
    fun getRegions_returnsPublicHierarchy() {
        doReturn(
            RegionMetadataListResult(
                listOf(
                    RegionMetadataResult("44", "충청남도", "충청남도", null, 1),
                    RegionMetadataResult("44710", "금산군", "충청남도 금산군", "44", 2),
                ),
            ),
        ).`when`(useCase).getRegions()

        mockMvc
            .perform(get("/api/v1/regions"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].code").value("44"))
            .andExpect(jsonPath("$.data.items[0].parentCode").doesNotExist())
            .andExpect(jsonPath("$.data.items[1].code").value("44710"))
            .andExpect(jsonPath("$.data.items[1].fullName").value("충청남도 금산군"))
            .andExpect(jsonPath("$.data.items[1].parentCode").value("44"))
            .andExpect(jsonPath("$.data.items[1].depth").value(2))
    }
}
