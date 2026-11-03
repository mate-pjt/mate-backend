package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQuery
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeRelationType
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hamcrest.Matchers.aMapWithSize
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

@WebMvcTest(RelatedBidNoticeQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class RelatedBidNoticeQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: RelatedBidNoticeQueryUseCase

    @Test
    @DisplayName("인증 없이 relation과 승인된 카드 필드만 KST Slice로 반환한다")
    fun get_populated_returnsExactPublicContract() {
        doReturn(populatedResult()).`when`(useCase).get(anyQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices/42/related-notices")
                    .queryParam("bidClsfcNo", "2")
                    .queryParam("page", "1")
                    .queryParam("size", "2"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data", aMapWithSize<String, Any>(5)))
            .andExpect(jsonPath("$.data.relationType").value("DETAILED_ITEM"))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.size").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(true))
            .andExpect(jsonPath("$.data.items[0]", aMapWithSize<String, Any>(9)))
            .andExpect(jsonPath("$.data.items[0].bidNoticeId").value(100))
            .andExpect(jsonPath("$.data.items[0].bidClsfcNo").value("3"))
            .andExpect(jsonPath("$.data.items[0].knownClassificationCount").value(2))
            .andExpect(jsonPath("$.data.items[0].noticeName").value("관련 물품 공고"))
            .andExpect(jsonPath("$.data.items[0].bidType").value("GOODS"))
            .andExpect(jsonPath("$.data.items[0].participationRegionDisplayName").value("서울특별시"))
            .andExpect(jsonPath("$.data.items[0].noticePublishedAt").value("2026-08-24T09:30:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].projectAmount").value(89_000_000L))
            .andExpect(jsonPath("$.data.items[0].projectAmountAvailability").value("PROVIDED"))
            .andExpect(jsonPath("$.data.items[1]", aMapWithSize<String, Any>(9)))
            .andExpect(jsonPath("$.data.items[1].bidClsfcNo").value("10"))
            .andExpect(jsonPath("$.data.items[1].participationRegionDisplayName").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].noticePublishedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].projectAmount").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].projectAmountAvailability").value("INCOMPLETE_INPUT"))
            .andExpect(jsonPath("$.data.items[0].orderingRegionName").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].estimatedPrice").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].score").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].percentage").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].weight").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].evidence").doesNotExist())

        verify(useCase).get(RelatedBidNoticeQuery(42L, "2", 1, 2))
    }

    @Test
    @DisplayName("기준이 없거나 종료된 source의 빈 결과는 200과 nullable relation으로 반환한다")
    fun get_empty_returnsNullableRelationAndEmptyItems() {
        doReturn(RelatedBidNoticeResult(null, emptyList(), 0, 20, false))
            .`when`(useCase)
            .get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/42/related-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.relationType").value(nullValue()))
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.hasNext").value(false))
    }

    @Test
    @DisplayName("관련 공고 요청은 분류 0을 use case에 전달한다")
    fun get_zeroClassification_passesValidation() {
        doReturn(RelatedBidNoticeResult(null, emptyList(), 0, 20, false)).`when`(useCase).get(anyQuery())
        mockMvc
            .perform(get("/api/v1/bid-notices/42/related-notices").queryParam("bidClsfcNo", "0"))
            .andExpect(status().isOk)
        verify(useCase).get(RelatedBidNoticeQuery(42L, "0", 0, 20))
    }

    @Test
    @DisplayName("없는 source는 기존 공고 오류 계약대로 404를 반환한다")
    fun get_missingSource_returnsNotFound() {
        doThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다."))
            .`when`(useCase)
            .get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/404/related-notices"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("C003"))
    }

    @Test
    @DisplayName("canonical이지만 source에 없는 분류는 공통 분류 선택의 404 계약을 유지한다")
    fun get_unknownClassification_returnsNotFound() {
        doThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고의 분류를 찾을 수 없습니다."))
            .`when`(useCase)
            .get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/42/related-notices").queryParam("bidClsfcNo", "99"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("C003"))
    }

    @Test
    @DisplayName("malformed 분류번호는 Bean Validation 경계에서 use case 호출 없이 거절한다")
    fun get_malformedClassification_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices/42/related-notices").queryParam("bidClsfcNo", "01"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "/api/v1/bid-notices/0/related-notices",
            "/api/v1/bid-notices/42/related-notices?page=-1",
            "/api/v1/bid-notices/42/related-notices?size=101",
            "/api/v1/bid-notices/42/related-notices?page=bad",
        ],
    )
    @DisplayName("대표적인 path와 paging binding 오류는 use case 호출 전에 거절한다")
    fun get_invalidBinding_returnsBadRequest(path: String) {
        mockMvc
            .perform(get(path))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("page와 size의 offset overflow는 request mapper에서 거절한다")
    fun get_offsetOverflow_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices/42/related-notices")
                    .queryParam("page", Int.MAX_VALUE.toString())
                    .queryParam("size", "100"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun populatedResult() =
        RelatedBidNoticeResult(
            relationType = RelatedBidNoticeRelationType.DETAILED_ITEM,
            items =
                listOf(
                    RelatedBidNoticeResult.Item(
                        bidNoticeId = 100L,
                        bidClsfcNo = "3",
                        knownClassificationCount = 2,
                        noticeName = "관련 물품 공고",
                        bidType = BidType.GOODS,
                        participationRegionDisplayName = "서울특별시",
                        noticePublishedAt = LocalDateTime.of(2026, 8, 24, 9, 30),
                        projectAmount = Money.wons(89_000_000L),
                        projectAmountAvailability = BidNoticeValueAvailability.PROVIDED,
                    ),
                    RelatedBidNoticeResult.Item(
                        bidNoticeId = 99L,
                        bidClsfcNo = "10",
                        knownClassificationCount = 1,
                        noticeName = "nullable 카드",
                        bidType = BidType.GOODS,
                        participationRegionDisplayName = null,
                        noticePublishedAt = null,
                        projectAmount = null,
                        projectAmountAvailability = BidNoticeValueAvailability.INCOMPLETE_INPUT,
                    ),
                ),
            page = 1,
            size = 2,
            hasNext = true,
        )

    private fun anyQuery(): RelatedBidNoticeQuery = any(RelatedBidNoticeQuery::class.java) ?: RelatedBidNoticeQuery(1L)
}
