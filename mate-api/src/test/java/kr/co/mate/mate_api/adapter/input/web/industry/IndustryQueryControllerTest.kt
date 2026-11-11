package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryListResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchItemResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(IndustryQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, IndustryAuthorizationConfigurer::class)
class IndustryQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: IndustryMasterUseCase

    @Test
    @DisplayName("업종 필터 대분류 목록을 CommonResponse로 반환한다")
    fun getIndustryCategories_returnsCategoryListResponse() {
        doAnswer {
            IndustryFilterCategoryListResult(
                categories =
                    listOf(
                        IndustryFilterCategoryResult(
                            code = "GENERAL_CONSTRUCTION",
                            name = "종합건설",
                            displayMode = "VISIBLE",
                            sortOrder = 1,
                            industryCount = 12,
                        ),
                    ),
            )
        }.`when`(useCase).getFilterCategories()

        mockMvc
            .perform(get("/api/v1/industries/categories"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.categories[0].code").value("GENERAL_CONSTRUCTION"))
            .andExpect(jsonPath("$.data.categories[0].name").value("종합건설"))
            .andExpect(jsonPath("$.data.categories[0].displayMode").value("VISIBLE"))
            .andExpect(jsonPath("$.data.categories[0].sortOrder").value(1))
            .andExpect(jsonPath("$.data.categories[0].industryCount").value(12))
    }

    @Test
    @DisplayName("업종 목록을 CommonResponse로 반환하고 query parameter를 use case query로 변환한다")
    fun getIndustries_validRequest_returnsSearchResponse() {
        var capturedQuery: IndustrySearchQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            IndustrySearchResult(
                items =
                    listOf(
                        IndustrySearchItemResult(
                            industryId = 42L,
                            code = "0037",
                            name = "전기공사업",
                            classificationCode = "61",
                            classificationName = "정보통신",
                            categoryCodes = listOf("ELECTRIC_COMM_FIRE"),
                        ),
                    ),
                totalCount = 1,
            )
        }.`when`(useCase).searchIndustries(anyIndustrySearchQuery())

        mockMvc
            .perform(
                get("/api/v1/industries")
                    .param("categoryCode", " ELECTRIC_COMM_FIRE ")
                    .param("keyword", " 전기 "),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.items[0].industryId").value(42))
            .andExpect(jsonPath("$.data.items[0].code").value("0037"))
            .andExpect(jsonPath("$.data.items[0].name").value("전기공사업"))
            .andExpect(jsonPath("$.data.items[0].classificationCode").value("61"))
            .andExpect(jsonPath("$.data.items[0].classificationName").value("정보통신"))
            .andExpect(jsonPath("$.data.items[0].categoryCodes[0]").value("ELECTRIC_COMM_FIRE"))
            .andExpect(jsonPath("$.data.totalCount").value(1))

        assertThat(capturedQuery)
            .isEqualTo(
                IndustrySearchQuery(
                    categoryCode = "ELECTRIC_COMM_FIRE",
                    keyword = "전기",
                ),
            )
    }

    @Test
    @DisplayName("blank 업종 검색 query parameter는 null로 변환한다")
    fun getIndustries_blankParams_passesNullQuery() {
        var capturedQuery: IndustrySearchQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            IndustrySearchResult(items = emptyList(), totalCount = 0)
        }.`when`(useCase).searchIndustries(anyIndustrySearchQuery())

        mockMvc
            .perform(
                get("/api/v1/industries")
                    .param("categoryCode", "   ")
                    .param("keyword", "   "),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.totalCount").value(0))

        assertThat(capturedQuery).isEqualTo(IndustrySearchQuery(categoryCode = null, keyword = null))
    }

    @Suppress("UNCHECKED_CAST")
    private fun anyIndustrySearchQuery(): IndustrySearchQuery = any(IndustrySearchQuery::class.java) ?: IndustrySearchQuery(null, null)
}
