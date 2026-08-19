package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantPageResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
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

@WebMvcTest(BidNoticeResultQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeResultQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var resultUseCase: BidNoticeResultPublicQueryUseCase

    @MockitoBean
    private lateinit var participantUseCase: BidNoticeResultParticipantQueryUseCase

    @Test
    fun `공개 결과 endpoint는 경로 ID와 응답 필드명을 보존한다`() {
        var query: BidNoticeResultPublicQuery? = null
        doAnswer { invocation ->
            query = invocation.getArgument(0)
            BidNoticeResultSectionResult(
                7,
                BidNoticeResultSectionResult.NoticeLevelState(BidNoticeResultStatus.NOT_PUBLISHED, null, null),
                emptyList(),
                BidNoticeSectionCollectionState(
                    BidNoticeSectionCollectionStatus.SUCCEEDED,
                    BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED,
                    BidNoticeSectionFreshness.CURRENT,
                    null,
                    null,
                    null,
                ),
                BidNoticeResultSectionCompleteness.NOT_PUBLISHED,
            )
        }.`when`(resultUseCase).get(BidNoticeResultPublicQuery(7))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidNoticeId").value(7))
            .andExpect(jsonPath("$.data.noticeLevelState.resultStatus").value("NOT_PUBLISHED"))
            .andExpect(jsonPath("$.data.results").isEmpty)

        assertThat(query).isEqualTo(BidNoticeResultPublicQuery(7))
    }

    @Test
    fun `공개 결과 endpoint는 optional 분류 query를 use case에 보존한다`() {
        var query: BidNoticeResultPublicQuery? = null
        val controller =
            BidNoticeResultQueryController(
                { captured ->
                    query = captured
                    BidNoticeResultSectionResult(
                        7,
                        null,
                        emptyList(),
                        BidNoticeSectionCollectionState(
                            BidNoticeSectionCollectionStatus.SUCCEEDED,
                            BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED,
                            BidNoticeSectionFreshness.CURRENT,
                            null,
                            null,
                            null,
                        ),
                        BidNoticeResultSectionCompleteness.NOT_PUBLISHED,
                    )
                },
                { error("참여업체 use case가 호출되면 안 됩니다") },
            )

        controller.getBidResults(7L, "2")

        assertThat(query).isEqualTo(BidNoticeResultPublicQuery(7L, "2"))
    }

    @Test
    fun `참여업체 endpoint는 생략 시 page 0 size 50을 사용한다`() {
        var query: BidNoticeResultParticipantQuery? = null
        doAnswer { invocation ->
            query = invocation.getArgument(0)
            BidNoticeResultParticipantPageResult(7, 9, "1", "001", emptyList(), 0, 50, 0, 0, false)
        }.`when`(participantUseCase).get(BidNoticeResultParticipantQuery(7, 9, 0, 50))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/9/participants"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidClsfcNo").value("1"))
            .andExpect(jsonPath("$.data.rbidNo").value("001"))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(50))

        assertThat(query).isEqualTo(BidNoticeResultParticipantQuery(7, 9, 0, 50))
    }

    @Test
    fun `숫자가 아닌 page와 path ID는 400이다`() {
        listOf(
            "/api/v1/bid-notices/7/bid-results/9/participants?page=bad",
            "/api/v1/bid-notices/bad/bid-results",
        ).forEach { path ->
            mockMvc.perform(get(path)).andExpect(status().isBadRequest)
        }
    }
}
