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
import java.math.BigDecimal
import java.time.OffsetDateTime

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
            .andExpect(jsonPath("$.data.classificationStates").isEmpty)

        assertThat(query).isEqualTo(BidNoticeResultPublicQuery(7))
    }

    @Test
    fun `낙찰 여부는 결과 회차에 표시하고 1순위 참여업체의 사업자번호는 노출하지 않는다`() {
        val awarded =
            BidNoticeResultSectionResult.ResultSummary(
                bidResultId = 8,
                bidClassificationNo = "2",
                rebidNo = "001",
                resultStatus = BidNoticeResultStatus.AWARDED,
                plannedOpenAt = null,
                actualOpenAt = null,
                participantCount = 1,
                openingResultMessage = null,
                openingFirstPlace = BidNoticeResultSectionResult.Participant("1", "업체", null, null, null, null, null, true),
                winner =
                    BidNoticeResultSectionResult.Winner(
                        "업체",
                        "1234567890",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        listOf(BidNoticeResultSectionResult.Winner("함께 낙찰된 업체", "2345678901", null, null, null, null, null, null)),
                    ),
                failing = null,
                rebid = null,
                recheck = null,
            )
        doAnswer {
            BidNoticeResultSectionResult(
                7,
                null,
                listOf(
                    awarded,
                    awarded.copy(
                        bidResultId = 9,
                        rebidNo = "000",
                        openingFirstPlace = null,
                        winner = awarded.winner?.copy(otherWinners = emptyList()),
                    ),
                ),
                BidNoticeSectionCollectionState(
                    BidNoticeSectionCollectionStatus.SUCCEEDED,
                    BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED,
                    BidNoticeSectionFreshness.CURRENT,
                    null,
                    null,
                    null,
                ),
                BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE,
            )
        }.`when`(resultUseCase).get(BidNoticeResultPublicQuery(7))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.results[0].openingFirstPlaceIsWinner").value(true))
            .andExpect(jsonPath("$.data.results[0].openingFirstPlace.businessNo").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.results[0].openingFirstPlace.isWinner").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.results[1].openingFirstPlaceIsWinner").hasJsonPath())
            .andExpect(jsonPath("$.data.results[1].openingFirstPlaceIsWinner").isEmpty)
            .andExpect(jsonPath("$.data.results[0].otherWinners.length()").value(1))
            .andExpect(jsonPath("$.data.results[0].otherWinners[0].companyName").value("함께 낙찰된 업체"))
            .andExpect(jsonPath("$.data.results[0].otherWinners[0].businessNo").value("2345678901"))
            .andExpect(jsonPath("$.data.results[0].winner.otherWinners").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.results[1].winner.companyName").value("업체"))
            .andExpect(jsonPath("$.data.results[1].otherWinners.length()").value(0))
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
    fun `선택 분류 응답은 classificationStates wire field를 additive로 제공한다`() {
        val state =
            BidNoticeSectionCollectionState(
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                BidNoticeSectionCollectionReasonCode.CURRENT_RESULT_NOT_CONFIRMED,
                BidNoticeSectionFreshness.CURRENT,
                null,
                null,
                null,
            )
        doAnswer {
            BidNoticeResultSectionResult(
                bidNoticeId = 7,
                noticeLevelState = null,
                results = emptyList(),
                sectionCollectionState = state,
                completeness = BidNoticeResultSectionCompleteness.NOT_PUBLISHED,
                classificationStates =
                    listOf(
                        BidNoticeResultSectionResult.ClassificationResultState(
                            "2",
                            BidNoticeResultSectionCompleteness.NOT_PUBLISHED,
                            state,
                        ),
                    ),
            )
        }.`when`(resultUseCase).get(BidNoticeResultPublicQuery(7, "2"))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results?bidClsfcNo=2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.classificationStates[0].bidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.classificationStates[0].completeness").value("NOT_PUBLISHED"))
            .andExpect(
                jsonPath("$.data.classificationStates[0].sectionCollectionState.reasonCode")
                    .value("CURRENT_RESULT_NOT_CONFIRMED"),
            )
    }

    @Test
    fun `과거 회차 참여업체 endpoint는 exact identity와 nullable row 및 page 계약을 보존한다`() {
        var query: BidNoticeResultParticipantQuery? = null
        val bidAt = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        doAnswer { invocation ->
            query = invocation.getArgument(0)
            BidNoticeResultParticipantPageResult(
                7,
                8,
                "2",
                "001",
                listOf(
                    BidNoticeResultParticipantPageResult.Participant(
                        "1",
                        "과거 참여업체",
                        "대표",
                        bidAt,
                        BigDecimal("99.100"),
                        BigDecimal("1200"),
                        "정상",
                    ),
                    BidNoticeResultParticipantPageResult.Participant(null, null, null, null, null, null, null),
                ),
                1,
                2,
                4,
                2,
                false,
            )
        }.`when`(participantUseCase).get(BidNoticeResultParticipantQuery(7, 8, 1, 2))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-results/8/participants?page=1&size=2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidNoticeId").value(7))
            .andExpect(jsonPath("$.data.bidResultId").value(8))
            .andExpect(jsonPath("$.data.bidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.rbidNo").value("001"))
            .andExpect(jsonPath("$.data.participants[0].rank").value("1"))
            .andExpect(jsonPath("$.data.participants[0].companyName").value("과거 참여업체"))
            .andExpect(jsonPath("$.data.participants[0].ceoName").value("대표"))
            .andExpect(jsonPath("$.data.participants[0].bidAt").value("2026-08-12T00:00:00Z"))
            .andExpect(jsonPath("$.data.participants[0].bidRate").value(99.1))
            .andExpect(jsonPath("$.data.participants[0].bidAmount").value(1200))
            .andExpect(jsonPath("$.data.participants[0].resultRemark").value("정상"))
            .andExpect(jsonPath("$.data.participants[1].rank").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].companyName").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].ceoName").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].bidAt").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].bidRate").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].bidAmount").doesNotExist())
            .andExpect(jsonPath("$.data.participants[1].resultRemark").doesNotExist())
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.size").value(2))
            .andExpect(jsonPath("$.data.totalElements").value(4))
            .andExpect(jsonPath("$.data.totalPages").value(2))
            .andExpect(jsonPath("$.data.hasNext").value(false))

        assertThat(query).isEqualTo(BidNoticeResultParticipantQuery(7, 8, 1, 2))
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
