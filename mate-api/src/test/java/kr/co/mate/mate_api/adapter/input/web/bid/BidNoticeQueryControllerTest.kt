package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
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
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

@WebMvcTest(BidNoticeQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeQueryUseCase

    @Test
    @DisplayName("공고 목록을 CommonResponse로 반환하고 query parameter를 use case query로 변환한다")
    fun getBidNotices_validRequest_returnsListResponse() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            listResult()
        }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("keyword", " 환경개선 ")
                    .param("bidCloseFrom", "2026-07-01")
                    .param("bidCloseTo", "2026-07-31")
                    .param("page", "1")
                    .param("size", "10")
                    .param("sort", "bidCloseAt,asc"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.items[0].id").value(101))
            .andExpect(jsonPath("$.data.items[0].bidNtceNo").value("R25BK01252718"))
            .andExpect(jsonPath("$.data.items[0].noticeName").value("대전보건대학교 혁신지원사업 학과 환경개선공사"))
            .andExpect(jsonPath("$.data.items[0].bidType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.items[0].status").value("NORMAL"))
            .andExpect(jsonPath("$.data.items[0].bidBeginAt").value("2026-06-25T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].bidCloseAt").value("2026-07-01T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].budgetAmount").value(83_100_000))
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.totalElements").value(21))
            .andExpect(jsonPath("$.data.totalPages").value(3))
            .andExpect(jsonPath("$.data.hasNext").value(true))

        val query = requireNotNull(capturedQuery)
        assertThat(query.keyword).isEqualTo("환경개선")
        assertThat(query.bidCloseFrom).isEqualTo(LocalDate.of(2026, 7, 1))
        assertThat(query.bidCloseTo).isEqualTo(LocalDate.of(2026, 7, 31))
        assertThat(query.page).isEqualTo(1)
        assertThat(query.size).isEqualTo(10)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.BID_CLOSE_ASC)
    }

    @Test
    @DisplayName("blank keyword는 검색어 없이 목록 조회한다")
    fun getBidNotices_blankKeyword_passesNullKeyword() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices").param("keyword", "   "))
            .andExpect(status().isOk)

        assertThat(requireNotNull(capturedQuery).keyword).isNull()
    }

    @Test
    @DisplayName("query parameter를 생략하면 목록 조회 기본값을 사용한다")
    fun getBidNotices_noParams_usesDefaults() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 20, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.totalPages").value(0))
            .andExpect(jsonPath("$.data.hasNext").value(false))

        val query = requireNotNull(capturedQuery)
        assertThat(query.keyword).isNull()
        assertThat(query.bidCloseFrom).isNull()
        assertThat(query.bidCloseTo).isNull()
        assertThat(query.page).isZero()
        assertThat(query.size).isEqualTo(20)
        assertThat(query.sort).isEqualTo(BidNoticeListSort.BID_CLOSE_ASC)
    }

    @Test
    @DisplayName("size가 0이면 400 Bad Request를 반환한다")
    fun getBidNotices_zeroSize_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "0"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("size가 최대값이면 목록 조회에 사용한다")
    fun getBidNotices_maxSize_passesMaxSize() {
        var capturedQuery: BidNoticeListQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeListResult(items = emptyList(), page = 0, size = 100, totalElements = 0)
        }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "100"))
            .andExpect(status().isOk)

        assertThat(requireNotNull(capturedQuery).size).isEqualTo(100)
    }

    @Test
    @DisplayName("nullable 목록 필드는 JSON null로 반환한다")
    fun getBidNotices_nullableSummaryFields_returnsJsonNulls() {
        doAnswer {
            BidNoticeListResult(
                items =
                    listOf(
                        summaryResult(
                            bidBeginAt = null,
                            bidCloseAt = null,
                            openAt = null,
                            budgetAmount = null,
                            estimatedPrice = null,
                            basePrice = null,
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].bidBeginAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].bidCloseAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].openAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].budgetAmount").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].estimatedPrice").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].basePrice").value(nullValue()))
    }

    @Test
    @DisplayName("목록 조회 API는 인증 없이 호출할 수 있다")
    fun getBidNotices_withoutAuthentication_isPermitted() {
        doAnswer { listResult() }.`when`(useCase).getBidNotices(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices"))
            .andExpect(status().isOk)

        verify(useCase).getBidNotices(anyQuery())
    }

    @Test
    @DisplayName("page가 음수이면 400 Bad Request를 반환한다")
    fun getBidNotices_negativePage_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("page", "-1"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("page가 숫자가 아니면 400 Bad Request를 반환한다")
    fun getBidNotices_nonNumericPage_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("page", "abc"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("투찰 마감일 형식이 올바르지 않으면 400 Bad Request를 반환한다")
    fun getBidNotices_invalidBidCloseDateFormat_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("bidCloseFrom", "not-a-date"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("size가 최대값을 넘으면 400 Bad Request를 반환한다")
    fun getBidNotices_tooLargeSize_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("size", "101"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("page와 size 조합이 offset 범위를 넘으면 400 Bad Request를 반환한다")
    fun getBidNotices_offsetOverflow_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("page", Int.MAX_VALUE.toString())
                    .param("size", "100"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("투찰 마감 시작일이 종료일보다 늦으면 400 Bad Request를 반환한다")
    fun getBidNotices_invalidDateRange_returnsBadRequest() {
        mockMvc
            .perform(
                get("/api/v1/bid-notices")
                    .param("bidCloseFrom", "2026-08-01")
                    .param("bidCloseTo", "2026-07-31"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 sort는 400 Bad Request를 반환한다")
    fun getBidNotices_unsupportedSort_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices").param("sort", "createdAt,desc"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))

        verifyNoInteractions(useCase)
    }

    private fun anyQuery(): BidNoticeListQuery = any(BidNoticeListQuery::class.java) ?: BidNoticeListQuery()

    private fun listResult(): BidNoticeListResult =
        BidNoticeListResult(
            items = listOf(summaryResult()),
            page = 1,
            size = 10,
            totalElements = 21,
        )

    private fun summaryResult(
        bidBeginAt: LocalDateTime? = LocalDateTime.of(2026, 6, 25, 10, 0),
        bidCloseAt: LocalDateTime? = LocalDateTime.of(2026, 7, 1, 10, 0),
        openAt: LocalDateTime? = LocalDateTime.of(2026, 7, 1, 11, 0),
        budgetAmount: Money? = Money.wons(83_100_000L),
        estimatedPrice: Money? = Money.wons(80_900_909L),
        basePrice: Money? = null,
    ): BidNoticeSummaryResult =
        BidNoticeSummaryResult(
            id = 101L,
            bidNtceNo = "R25BK01252718",
            bidNtceOrd = "00",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.NORMAL,
            noticeAgencyName = "대전보건대학교",
            demandAgencyName = "대전보건대학교",
            bidBeginAt = bidBeginAt,
            bidCloseAt = bidCloseAt,
            openAt = openAt,
            budgetAmount = budgetAmount,
            estimatedPrice = estimatedPrice,
            basePrice = basePrice,
            lowerBoundRate = BigDecimal("87.745"),
        )
}
