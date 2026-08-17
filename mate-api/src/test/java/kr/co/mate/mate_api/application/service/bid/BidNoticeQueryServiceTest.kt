package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery as BidNoticeDetailPortQuery

class BidNoticeQueryServiceTest {
    @Test
    @DisplayName("목록 조회 query를 persistence page query로 전달하고 결과를 반환한다")
    fun getBidNotices_delegatesPageQueryAndReturnsResult() {
        val port =
            FakeBidNoticeQueryPort(
                pageResult =
                    BidNoticePageResult(
                        items = listOf(summaryReadModel(id = 10L)),
                        page = 1,
                        size = 10,
                        totalElements = 21,
                    ),
            )
        val service = BidNoticeQueryService(port, FakeAdminBidNoticeFactsPort(), FIXED_CLOCK)
        val query =
            BidNoticeListQuery(
                keyword = "대전",
                bidCloseFrom = LocalDate.of(2026, 7, 1),
                bidCloseTo = LocalDate.of(2026, 7, 31),
                page = 1,
                size = 10,
                sort = BidNoticeListSort.BID_CLOSE_ASC,
            )

        val result = service.getBidNotices(query)

        assertThat(port.pageQuery)
            .isEqualTo(
                BidNoticePageQuery(
                    keyword = "대전",
                    bidTypes = emptySet(),
                    statuses = emptySet(),
                    progressStates = emptySet(),
                    regionCodes = emptySet(),
                    industryCodes = emptySet(),
                    contractMethods = emptySet(),
                    noticePublishedFrom = null,
                    noticePublishedTo = null,
                    bidCloseFrom = LocalDate.of(2026, 7, 1),
                    bidCloseTo = LocalDate.of(2026, 7, 31),
                    estimatedPriceMin = null,
                    estimatedPriceMax = null,
                    page = 1,
                    size = 10,
                    sort = BidNoticeListSort.BID_CLOSE_ASC,
                    requestedAt = OffsetDateTime.now(FIXED_CLOCK),
                ),
            )
        assertThat(result.items).hasSize(1)
        assertThat(result.items.single().id).isEqualTo(10L)
        assertThat(
            result.items
                .single()
                .representativeIndustry
                ?.code,
        ).isEqualTo("5246")
        assertThat(result.items.single().industryCount).isEqualTo(2)
        assertThat(
            result.items
                .single()
                .resultSummary
                ?.bidResultId,
        ).isEqualTo(30L)
        assertThat(
            result.items
                .single()
                .resultSummary
                ?.status,
        ).isEqualTo(BidNoticeResultStatus.AWARDED)
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(10)
        assertThat(result.totalElements).isEqualTo(21)
        assertThat(result.totalPages).isEqualTo(3)
        assertThat(result.hasNext).isTrue()
    }

    @Test
    @DisplayName("목록 조회 결과가 비어도 빈 page 결과를 반환한다")
    fun getBidNotices_emptyPage_returnsEmptyResult() {
        val port =
            FakeBidNoticeQueryPort(
                pageResult = BidNoticePageResult(items = emptyList(), page = 0, size = 20, totalElements = 0),
            )
        val service = BidNoticeQueryService(port, FakeAdminBidNoticeFactsPort(), FIXED_CLOCK)

        val result = service.getBidNotices(BidNoticeListQuery())

        assertThat(result.items).isEmpty()
        assertThat(result.totalPages).isZero()
        assertThat(result.hasNext).isFalse()
    }

    @Test
    @DisplayName("상세 조회 id를 persistence port에 전달하고 섹션 결과로 변환한다")
    fun getBidNotice_existingDetail_returnsSectionResult() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L))
        val service = BidNoticeQueryService(port, FakeAdminBidNoticeFactsPort(factsReadModel(100L)), FIXED_CLOCK)

        val result = service.getBidNotice(BidNoticeDetailQuery(id = 100L))

        assertThat(port.detailQuery).isEqualTo(BidNoticeDetailPortQuery(id = 100L))
        assertThat(result.id).isEqualTo(100L)
        assertThat(result.sourceKey.bidNtceNo).isEqualTo("R25BK01252718")
        assertThat(result.header.noticeName).isEqualTo("대전보건대학교 혁신지원사업 학과 환경개선공사")
        assertThat(result.header.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(result.header.noticeChangedAt).isEqualTo(LocalDateTime.of(2026, 8, 11, 14, 30))
        assertThat(result.header.changeReason).isEqualTo("공동수급협정서 접수 여부 변경")
        assertThat(result.amount.budgetAmount?.longValue()).isEqualTo(83_100_000L)
        assertThat(result.amount.projectAmountAvailability).isEqualTo(BidNoticeValueAvailability.INCOMPLETE_INPUT)
        assertThat(result.amount.baseAmountCollectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(result.amount.aValueCollectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(result.amount.pureConstructionCostAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.agencies.noticeAgency.name).isEqualTo("대전보건대학교")
        assertThat(result.eligibility.isLocalRestricted).isTrue()
        assertThat(result.procedure.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(result.eligibility.industries).isEmpty()
        assertThat(result.eligibility.participationRegions).isEmpty()
        assertThat(result.eligibility.licenseLimitCollectionState.status)
            .isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(result.eligibility.participationRegionCollectionState.status)
            .isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(result.schedule.bidCloseAt).isEqualTo(LocalDateTime.of(2026, 7, 1, 10, 0))
        assertThat(result.originalNotice.available).isFalse()
        assertThat(result.originalNotice.noticeUrl).isEqualTo("https://example.com/notice")
    }

    @Test
    @DisplayName("상세 조회 대상이 없으면 404 MateException으로 변환한다")
    fun getBidNotice_missingDetail_throwsNotFound() {
        val port = FakeBidNoticeQueryPort(detailResult = null)
        val service = BidNoticeQueryService(port, FakeAdminBidNoticeFactsPort(), FIXED_CLOCK)

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 404L)) }
            .isInstanceOf(MateException::class.java)
            .hasMessage("입찰공고를 찾을 수 없습니다. id=404")
            .extracting("errorCode")
            .isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    @Test
    @DisplayName("상세 공고는 존재하지만 표시 facts가 누락되면 부분 응답 대신 C006으로 중단한다")
    fun getBidNotice_missingDisplayFacts_throwsConsistencyError() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 101L))
        val service = BidNoticeQueryService(port, FakeAdminBidNoticeFactsPort(), FIXED_CLOCK)

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 101L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @Test
    @DisplayName("상세 결과의 후속 섹션 값 객체는 이름을 보존한다")
    fun bidNoticeDetailResult_futureSectionValueObjects_preserveValues() {
        val industry = BidNoticeDetailResult.Industry(name = "실내건축공사업")
        val participationRegion = BidNoticeDetailResult.ParticipationRegion(name = "대전광역시")

        assertThat(industry.name).isEqualTo("실내건축공사업")
        assertThat(participationRegion.name).isEqualTo("대전광역시")
    }

    private class FakeBidNoticeQueryPort(
        private val pageResult: BidNoticePageResult = BidNoticePageResult(emptyList(), 0, 20, 0),
        private val detailResult: BidNoticeDetailReadModel? = null,
    ) : BidNoticeQueryPort {
        var pageQuery: BidNoticePageQuery? = null
        var detailQuery: BidNoticeDetailPortQuery? = null

        override fun findPage(query: BidNoticePageQuery): BidNoticePageResult {
            pageQuery = query
            return pageResult
        }

        override fun findDetail(query: BidNoticeDetailPortQuery): BidNoticeDetailReadModel? {
            detailQuery = query
            return detailResult
        }
    }

    private class FakeAdminBidNoticeFactsPort(
        private val facts: BidNoticeDisplayFactsReadModel? = null,
    ) : BidNoticeDisplayFactsPort {
        override fun findDisplayFactsByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, BidNoticeDisplayFactsReadModel> =
            facts?.takeIf { it.bidNoticeId in bidNoticeIds }?.let { mapOf(it.bidNoticeId to it) }.orEmpty()
    }

    private fun factsReadModel(id: Long) =
        BidNoticeDisplayFactsReadModel(
            bidNoticeId = id,
            bidType = BidType.CONSTRUCTION,
            estimatedPrice = 80_900_909L,
            vatAmount = null,
            pureConstructionCost = null,
            participationRegionCollectionFacts = BidNoticeSectionCollectionFacts(false),
            licenseLimitCollectionFacts = BidNoticeSectionCollectionFacts(false),
            baseAmountCollectionFacts = BidNoticeSectionCollectionFacts(false),
            aValueCollectionFacts = BidNoticeSectionCollectionFacts(false),
        )

    private fun summaryReadModel(id: Long): BidNoticeSummaryReadModel =
        BidNoticeSummaryReadModel(
            id = id,
            bidNtceNo = "R25BK01252718",
            bidNtceOrd = "00",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.NORMAL,
            noticeAgencyName = "대전보건대학교",
            demandAgencyName = "대전보건대학교",
            bidBeginAt = LocalDateTime.of(2026, 6, 25, 10, 0),
            bidCloseAt = LocalDateTime.of(2026, 7, 1, 10, 0),
            openAt = LocalDateTime.of(2026, 7, 1, 11, 0),
            budgetAmount = Money.wons(83_100_000L),
            estimatedPrice = Money.wons(80_900_909L),
            basePrice = null,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
            lowerBoundRate = BigDecimal("87.745"),
            industries =
                listOf(
                    BidNoticeIndustryReadModel(code = "5246", name = "식품판매업", mappedToMaster = true),
                    BidNoticeIndustryReadModel(code = "1399", name = "식품제조·가공업", mappedToMaster = true),
                ),
            resultSummary =
                BidNoticeResultSummaryReadModel(
                    bidResultId = 30L,
                    status = BidNoticeResultStatus.AWARDED,
                    winnerName = "주식회사 메이트",
                    successfulBidAmount = BigDecimal("78000000"),
                    successfulBidRate = BigDecimal("88.123"),
                    participantCount = 12,
                ),
        )

    private fun detailReadModel(id: Long): BidNoticeDetailReadModel =
        BidNoticeDetailReadModel(
            id = id,
            bidNtceNo = "R25BK01252718",
            bidNtceOrd = "00",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.MODIFIED,
            noticeChangedAt = LocalDateTime.of(2026, 8, 11, 14, 30),
            changeReason = "공동수급협정서 접수 여부 변경",
            bidBeginAt = LocalDateTime.of(2026, 6, 25, 10, 0),
            bidCloseAt = LocalDateTime.of(2026, 7, 1, 10, 0),
            openAt = LocalDateTime.of(2026, 7, 1, 11, 0),
            noticeAgencyName = "대전보건대학교",
            demandAgencyName = "대전보건대학교",
            orderingRegionName = null,
            amountMetadata =
                BidNoticeAmountMetadata(
                    budgetAmount = Money.wons(83_100_000L),
                    estimatedPrice = Money.wons(80_900_909L),
                ),
            procedureMetadata = BidNoticeProcedureMetadata(),
            eligibilityMetadata = BidNoticeEligibilityMetadata(),
            jointSupplyMetadata = BidNoticeJointSupplyMetadata(),
            basePrice = null,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
            contractMethod = ContractMethod.LIMITED,
            successfulBidMethod = "적격심사",
            lowerBoundRate = BigDecimal("87.745"),
            pureConstructionCost = Money.wons(10_355_375L),
            isLocalRestricted = true,
            isIndustryRestricted = false,
            isSiteExplanationRequired = false,
            isPqRequired = false,
            isDetailedBid = false,
            bidMethod = "전자입찰",
            noticeUrl = "https://example.com/notice",
        )
}

private val FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-22T00:00:00Z"), ZoneId.of("Asia/Seoul"))
