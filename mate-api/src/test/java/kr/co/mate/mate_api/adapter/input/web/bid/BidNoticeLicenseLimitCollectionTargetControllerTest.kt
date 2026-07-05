package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionReason
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetItem
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetUseCase
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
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
import java.time.LocalDate
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeLicenseLimitCollectionTargetController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeLicenseLimitCollectionTargetControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeLicenseLimitCollectionTargetUseCase

    @Test
    @DisplayName("기본 조회 요청은 RECENT 공사 수집 대상 목록을 반환한다")
    fun getTargets_defaultRequest_returnsTargetsAndMapsDefaultQuery() {
        var capturedQuery: BidNoticeLicenseLimitCollectionTargetQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            result()
        }.`when`(useCase).getTargets(anyQuery())

        mockMvc
            .perform(get("/internal/v1/nara/bid-notices/license-limit-collection-targets"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.totalCandidateCount").value(2))
            .andExpect(jsonPath("$.data.returnedCount").value(1))
            .andExpect(jsonPath("$.data.items[0].bidNoticeId").value(10))
            .andExpect(jsonPath("$.data.items[0].bidNtceNo").value("R25BK00937461"))
            .andExpect(jsonPath("$.data.items[0].bidNtceOrd").value("000"))
            .andExpect(jsonPath("$.data.items[0].businessType").value("공사"))
            .andExpect(jsonPath("$.data.items[0].collectionReason").value("LICENSE_LIMIT_NOT_COLLECTED"))

        val query = requireNotNull(capturedQuery)
        assertThat(query.mode).isEqualTo(CollectionTargetMode.RECENT)
        assertThat(query.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(query.onlyOpen).isTrue()
        assertThat(query.includeFailed).isFalse()
        assertThat(query.limit).isEqualTo(BidNoticeLicenseLimitCollectionTargetQuery.DEFAULT_LIMIT)
    }

    @Test
    @DisplayName("query parameter는 조회 조건으로 변환해 use case에 전달한다")
    fun getTargets_queryParameters_mapsToQuery() {
        var capturedQuery: BidNoticeLicenseLimitCollectionTargetQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeLicenseLimitCollectionTargetResult(items = emptyList(), totalCandidateCount = 0)
        }.`when`(useCase).getTargets(anyQuery())

        mockMvc
            .perform(
                get("/internal/v1/nara/bid-notices/license-limit-collection-targets")
                    .param("mode", "BACKFILL")
                    .param("businessType", "용역")
                    .param("fromBidNoticeDate", "2026-07-01")
                    .param("toBidNoticeDate", "2026-07-31")
                    .param("onlyOpen", "true")
                    .param("includeFailed", "true")
                    .param("limit", "500"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.returnedCount").value(0))

        val query = requireNotNull(capturedQuery)
        assertThat(query.mode).isEqualTo(CollectionTargetMode.BACKFILL)
        assertThat(query.bidType).isEqualTo(BidType.SERVICE)
        assertThat(query.fromBidNoticeDate).isEqualTo(LocalDate.of(2026, 7, 1))
        assertThat(query.toBidNoticeDate).isEqualTo(LocalDate.of(2026, 7, 31))
        assertThat(query.onlyOpen).isTrue()
        assertThat(query.includeFailed).isTrue()
        assertThat(query.limit).isEqualTo(500)
    }

    @Test
    @DisplayName("지원하지 않는 businessType은 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    fun getTargets_invalidBusinessType_returnsBadRequest() {
        mockMvc
            .perform(
                get("/internal/v1/nara/bid-notices/license-limit-collection-targets")
                    .param("businessType", "기타"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun result(): BidNoticeLicenseLimitCollectionTargetResult =
        BidNoticeLicenseLimitCollectionTargetResult(
            items =
                listOf(
                    BidNoticeLicenseLimitCollectionTargetItem(
                        bidNoticeId = 10,
                        bidNtceNo = "R25BK00937461",
                        bidNtceOrd = "000",
                        businessType = "공사",
                        bidNoticeName = "문성고등학교 비탈면공사 수의계약 안내공고",
                        bidNoticeDate = OffsetDateTime.parse("2026-07-01T10:00:00+09:00"),
                        bidCloseDate = OffsetDateTime.parse("2026-07-10T10:00:00+09:00"),
                        collectionReason = BidNoticeLicenseLimitCollectionReason.LICENSE_LIMIT_NOT_COLLECTED,
                    ),
                ),
            totalCandidateCount = 2,
        )

    @Suppress("UNCHECKED_CAST")
    private fun anyQuery(): BidNoticeLicenseLimitCollectionTargetQuery =
        any(BidNoticeLicenseLimitCollectionTargetQuery::class.java) ?: queryPlaceholder()

    private fun queryPlaceholder(): BidNoticeLicenseLimitCollectionTargetQuery =
        BidNoticeLicenseLimitCollectionTargetQuery(
            mode = CollectionTargetMode.RECENT,
            bidType = BidType.CONSTRUCTION,
            fromBidNoticeDate = null,
            toBidNoticeDate = null,
            onlyOpen = true,
            includeFailed = false,
            limit = BidNoticeLicenseLimitCollectionTargetQuery.DEFAULT_LIMIT,
        )
}
