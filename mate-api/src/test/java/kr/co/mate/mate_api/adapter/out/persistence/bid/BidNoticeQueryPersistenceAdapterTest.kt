package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeQueryPersistenceAdapter::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class BidNoticeQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var bidNoticeQueryPort: BidNoticeQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_regions RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_enrichment_statuses RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("목록 조회는 active 공고만 마감일 오름차순, id 내림차순으로 반환한다")
    fun findPage_defaultSort_excludesSoftDeletedAndOrdersByCloseDate() {
        insertNotice(id = 1L, bidNtceNo = "LATE", noticeName = "늦은 공고", bidEndDate = closeAt("2026-07-02T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "SAME-OLD", noticeName = "같은 마감 낮은 id", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "NULL", noticeName = "마감일 없음", bidEndDate = null)
        insertNotice(id = 4L, bidNtceNo = "SAME-NEW", noticeName = "같은 마감 높은 id", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(
            id = 5L,
            bidNtceNo = "DELETED",
            noticeName = "삭제 공고",
            bidEndDate = closeAt("2026-06-30T10:00:00+09:00"),
            deleted = true,
        )

        val result = bidNoticeQueryPort.findPage(pageQuery(size = 10))

        assertThat(result.totalElements).isEqualTo(4)
        assertThat(result.items)
            .extracting<Long> { it.id }
            .containsExactly(4L, 2L, 1L, 3L)
    }

    @Test
    @DisplayName("목록 조회는 기초금액 상태 행 누락을 C006으로 거부한다")
    fun findPage_missingBaseAmountState_throwsInternalError() {
        insertNotice(id = 1L, bidNtceNo = "MISSING-STATE")
        jdbcTemplate.update("DELETE FROM bid_notice_base_amounts WHERE bid_notice_id = ?", 1L)

        assertThatThrownBy { bidNoticeQueryPort.findPage(pageQuery(size = 10)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @ParameterizedTest(name = "{0} 검색은 {1} 공고를 찾는다")
    @CsvSource(
        "환경개선, NOTICE",
        "조달청, ORDER",
        "대전시청, DEMAND",
        "R25BK, R25BK",
    )
    @DisplayName("keyword는 공고명, 공고기관, 수요기관, 공고번호에 부분 검색으로 적용된다")
    fun findPage_keywordSearch_matchesConfiguredFields(
        keyword: String,
        expectedBidNtceNo: String,
    ) {
        insertNotice(id = 1L, bidNtceNo = "NOTICE", noticeName = "환경개선공사")
        insertNotice(id = 2L, bidNtceNo = "ORDER", orderAgencyName = "조달청")
        insertNotice(id = 3L, bidNtceNo = "DEMAND", demandAgencyName = "대전시청")
        insertNotice(id = 4L, bidNtceNo = "R25BK", noticeName = "번호 검색 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = keyword, size = 10))

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly(expectedBidNtceNo)
    }

    @Test
    @DisplayName("keyword 검색은 대소문자를 무시한다")
    fun findPage_keywordSearch_ignoresCase() {
        insertNotice(id = 1L, bidNtceNo = "CASE", noticeName = "Alpha 환경개선공사")
        insertNotice(id = 2L, bidNtceNo = "MISS", noticeName = "다른 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "alpha", size = 10))

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("CASE")
    }

    @Test
    @DisplayName("blank keyword는 검색 조건에서 제외된다")
    fun findPage_blankKeyword_ignoresKeywordCondition() {
        insertNotice(id = 1L, bidNtceNo = "FIRST", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "SECOND", bidEndDate = closeAt("2026-07-02T10:00:00+09:00"))

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "   ", size = 10))

        assertThat(result.totalElements).isEqualTo(2)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("FIRST", "SECOND")
    }

    @Test
    @DisplayName("투찰 마감일 범위는 KST 날짜의 시작부터 다음날 시작 전까지 적용된다")
    fun findPage_bidCloseRange_filtersByKstDateBoundary() {
        insertNotice(id = 1L, bidNtceNo = "BEFORE", bidEndDate = closeAt("2026-06-30T23:59:59+09:00"))
        insertNotice(id = 2L, bidNtceNo = "FROM", bidEndDate = closeAt("2026-07-01T00:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "TO", bidEndDate = closeAt("2026-07-31T23:59:59+09:00"))
        insertNotice(id = 4L, bidNtceNo = "AFTER", bidEndDate = closeAt("2026-08-01T00:00:00+09:00"))

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    bidCloseFrom = LocalDate.of(2026, 7, 1),
                    bidCloseTo = LocalDate.of(2026, 7, 31),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("FROM", "TO")
    }

    @Test
    @DisplayName("목록 조회는 limit offset과 total count를 함께 반환한다")
    fun findPage_pagination_returnsRequestedPageAndTotalCount() {
        (1L..5L).forEach { index ->
            insertNotice(
                id = index,
                bidNtceNo = "PAGE-$index",
                bidEndDate = closeAt("2026-07-0${index}T10:00:00+09:00"),
            )
        }

        val result = bidNoticeQueryPort.findPage(pageQuery(page = 1, size = 2))

        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(2)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("PAGE-3", "PAGE-4")
    }

    @Test
    @DisplayName("조건에 맞는 공고가 없으면 빈 page를 반환한다")
    fun findPage_noMatch_returnsEmptyPage() {
        insertNotice(id = 1L, bidNtceNo = "NO-MATCH", noticeName = "다른 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "없는검색어"))

        assertThat(result.items).isEmpty()
        assertThat(result.totalElements).isZero()
    }

    @Test
    @DisplayName("목록 조회는 참가가능지역 상태와 표시 문구를 함께 반환한다")
    fun findPage_withParticipationRegionStatus_returnsDisplayValues() {
        insertNotice(id = 1L, bidNtceNo = "HAS-REGION", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "NO-REGION", bidEndDate = closeAt("2026-07-02T10:00:00+09:00"))
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS)
        insertEnrichmentStatus(2L, BidNoticeEnrichmentStatus.NO_ROWS)
        insertParticipationRegion(1L, "광주광역시", "MATCHED_EXACT")
        insertParticipationRegion(1L, "전라남도 광양군", "MATCHED_BY_NORMALIZATION")

        val result = bidNoticeQueryPort.findPage(pageQuery(size = 10))

        assertThat(result.items[0].participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(result.items[0].participationRegionDisplayName).isEqualTo("광주광역시 외 1개")
        assertThat(result.items[0].participationRegions)
            .extracting<String> { it.name }
            .containsExactly("광주광역시", "전라남도 광양군")
        assertThat(result.items[1].participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS)
        assertThat(result.items[1].participationRegionDisplayName).isEqualTo("지역 제한 없음")
        assertThat(result.items[1].participationRegions).isEmpty()
    }

    @Test
    @DisplayName("목록 조회는 업무·상태·계약·게시일·금액 조건을 모두 적용한다")
    fun findPage_scalarFilters_returnsOnlyMatchingNotice() {
        insertNotice(
            id = 1L,
            bidNtceNo = "MATCH",
            bidType = BidType.GOODS,
            status = BidNoticeStatus.MODIFIED,
            noticePublishedAt = closeAt("2026-07-10T09:00:00+09:00"),
            contractMethod = ContractMethod.LIMITED,
            estimatedPrice = 50_000_000L,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "MISS",
            bidType = BidType.CONSTRUCTION,
            noticePublishedAt = closeAt("2026-08-10T09:00:00+09:00"),
            contractMethod = ContractMethod.GENERAL,
            estimatedPrice = 100_000_000L,
        )

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    bidTypes = setOf(BidType.GOODS),
                    statuses = setOf(BidNoticeStatus.MODIFIED),
                    contractMethods = setOf(ContractMethod.LIMITED),
                    noticePublishedFrom = LocalDate.of(2026, 7, 1),
                    noticePublishedTo = LocalDate.of(2026, 7, 31),
                    estimatedPriceMin = 40_000_000L,
                    estimatedPriceMax = 60_000_000L,
                ),
            )

        assertThat(result.totalElements).isEqualTo(1)
        val item = result.items.single()
        assertThat(item.bidNtceNo).isEqualTo("MATCH")
        assertThat(item.noticePublishedAt).isEqualTo(LocalDateTime.of(2026, 7, 10, 9, 0))
        assertThat(item.contractMethod).isEqualTo(ContractMethod.LIMITED)
    }

    @Test
    @DisplayName("진행상태는 취소·결과·시작·마감 우선순위로 계산하고 같은 조건으로 필터링한다")
    fun findPage_progressStates_matchReturnedState() {
        val requestedAt = closeAt("2026-06-22T09:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "CANCELLED", status = BidNoticeStatus.CANCELLED)
        insertNotice(id = 2L, bidNtceNo = "RESULT", bidBeginDate = null, bidEndDate = closeAt("2026-06-30T10:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "UPCOMING", bidBeginDate = closeAt("2026-06-23T10:00:00+09:00"))
        insertNotice(
            id = 4L,
            bidNtceNo = "OPEN",
            bidBeginDate = closeAt("2026-06-21T10:00:00+09:00"),
            bidEndDate = closeAt("2026-06-23T10:00:00+09:00"),
        )
        insertNotice(
            id = 5L,
            bidNtceNo = "CLOSED",
            bidBeginDate = null,
            bidEndDate = closeAt("2026-06-21T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 2L,
            id = 20L,
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-06-20T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 2L,
            id = 21L,
            bidClassificationNo = "2",
            status = BidNoticeResultStatus.NOT_PUBLISHED,
            actualOpenAt = null,
            plannedOpenAt = closeAt("2026-06-25T10:00:00+09:00"),
        )

        val result = bidNoticeQueryPort.findPage(pageQuery(size = 10, requestedAt = requestedAt))

        assertThat(result.items.associate { it.bidNtceNo to it.progressState })
            .containsEntry("CANCELLED", BidNoticeProgressState.CANCELLED)
            .containsEntry("RESULT", BidNoticeProgressState.RESULT_AVAILABLE)
            .containsEntry("UPCOMING", BidNoticeProgressState.UPCOMING)
            .containsEntry("OPEN", BidNoticeProgressState.OPEN)
            .containsEntry("CLOSED", BidNoticeProgressState.CLOSED)
        assertThat(
            result.items
                .single { it.bidNtceNo == "RESULT" }
                .resultSummary
                ?.status,
        ).isEqualTo(BidNoticeResultStatus.NOT_PUBLISHED)

        val filtered =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    progressStates = setOf(BidNoticeProgressState.OPEN, BidNoticeProgressState.RESULT_AVAILABLE),
                    size = 10,
                    requestedAt = requestedAt,
                ),
            )
        assertThat(filtered.items.map { it.bidNtceNo }).containsExactlyInAnyOrder("OPEN", "RESULT")
    }

    @Test
    @DisplayName("목록은 개찰일시와 ID 기준 최신 결과 한 건만 요약한다")
    fun findPage_multipleResults_returnsLatestSummaryWithoutDuplicateNotice() {
        insertNotice(id = 1L, bidNtceNo = "RESULT-SUMMARY")
        insertResult(
            bidNoticeId = 1L,
            id = 10L,
            bidClassificationNo = "1",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-06-20T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 1L,
            id = 11L,
            bidClassificationNo = "2",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-06-21T10:00:00+09:00"),
            winnerName = "메이트건설",
            successfulBidAmount = BigDecimal("12345678.00"),
            successfulBidRate = BigDecimal("88.1234"),
            participantCount = 17,
        )

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(progressStates = setOf(BidNoticeProgressState.RESULT_AVAILABLE), size = 10),
            )

        assertThat(result.totalElements).isEqualTo(1)
        val summary = requireNotNull(result.items.single().resultSummary)
        assertThat(summary.bidResultId).isEqualTo(11L)
        assertThat(summary.status).isEqualTo(BidNoticeResultStatus.AWARDED)
        assertThat(summary.winnerName).isEqualTo("메이트건설")
        assertThat(summary.successfulBidAmount).isEqualByComparingTo("12345678.00")
        assertThat(summary.successfulBidRate).isEqualByComparingTo("88.1234")
        assertThat(summary.participantCount).isEqualTo(17)
    }

    @Test
    @DisplayName("지역과 매핑된 업종 필터는 연결 행 수와 무관하게 공고를 한 번만 반환한다")
    fun findPage_regionAndIndustryFilters_useExistsWithoutDuplicateRows() {
        insertNotice(id = 1L, bidNtceNo = "FILTERED")
        insertNotice(id = 2L, bidNtceNo = "OTHER")
        insertParticipationRegion(1L, "서울특별시", "MATCHED_EXACT", regionCode = "11")
        insertParticipationRegion(1L, "서울특별시 종로구", "MATCHED_EXACT", regionCode = "11110")
        insertMappedIndustry(1L, "0037", "실내건축공사업")
        insertMappedIndustry(1L, "4999", "기타공사업")

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(regionCodes = setOf("11", "11110"), industryCodes = setOf("0037", "4999"), size = 10),
            )

        assertThat(result.totalElements).isEqualTo(1)
        assertThat(result.items.single().bidNtceNo).isEqualTo("FILTERED")
    }

    @Test
    @DisplayName("목록과 상세는 최신 면허제한 원문의 필수·허용 업종을 모두 distinct 표시한다")
    fun findPage_latestLicenseNormalization_returnsRequiredAndAllowedIndustries() {
        insertNotice(id = 1L, bidNtceNo = "LICENSE-INDUSTRIES")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.LICENSE_LIMIT)
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "0001" to "과거 필수 업종",
            allowedIndustries = listOf("0002" to "과거 허용 업종"),
        )
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "5246" to "식품판매업",
            allowedIndustries =
                listOf(
                    "1399" to "식품제조·가공업",
                    "5246" to "식품판매업 중복",
                ),
        )

        val page = bidNoticeQueryPort.findPage(pageQuery(industryCodes = setOf("1399"), size = 10))
        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))

        assertThat(page.items.single().industries)
            .extracting<String?> { it.code }
            .containsExactly("5246", "1399")
        assertThat(detail.industries)
            .extracting<String?> { it.code }
            .containsExactly("5246", "1399")
    }

    @Test
    @DisplayName("상세 조회는 active 공고를 상세 read model로 반환한다")
    fun findDetail_activeNotice_returnsDetailReadModel() {
        insertNotice(
            id = 101L,
            bidNtceNo = "R25BK01252718",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            status = BidNoticeStatus.MODIFIED,
            noticeChangedAt = closeAt("2026-08-11T14:30:00+09:00"),
            changeReason = "공동수급협정서 접수 여부 변경",
            orderAgencyName = "대전보건대학교",
            demandAgencyName = "대전보건대학교",
            orderingRegionName = "대전광역시",
            contractMethod = ContractMethod.LIMITED,
            successfulBidMethod = "적격심사",
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED,
            isApplicable = true,
            pureConstructionCost = 10_355_375L,
            isLocalRestricted = true,
            isIndustryRestricted = true,
            isSiteExplanationRequired = true,
            isJointVentureMandatory = true,
            isPqRequired = true,
            isPerformanceRecordRequired = true,
            isCrossMarketAllowed = true,
            isDetailedBid = true,
            bidMethod = "전자입찰",
            jointVentureMethod = "공동이행",
            noticeUrl = "https://example.com/notice",
        )

        val result = bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(id = 101L))

        assertThat(result).isNotNull
        val detail = requireNotNull(result)
        assertThat(detail.id).isEqualTo(101L)
        assertThat(detail.bidNtceNo).isEqualTo("R25BK01252718")
        assertThat(detail.bidNtceOrd).isEqualTo("00")
        assertThat(detail.noticeName).isEqualTo("대전보건대학교 혁신지원사업 학과 환경개선공사")
        assertThat(detail.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(detail.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(detail.noticeChangedAt).isEqualTo(LocalDateTime.of(2026, 8, 11, 14, 30))
        assertThat(detail.changeReason).isEqualTo("공동수급협정서 접수 여부 변경")
        assertThat(detail.bidBeginAt).isEqualTo(closeAt("2026-06-25T10:00:00+09:00").toLocalDateTime())
        assertThat(detail.bidCloseAt).isEqualTo(closeAt("2026-07-01T10:00:00+09:00").toLocalDateTime())
        assertThat(detail.openAt).isEqualTo(closeAt("2026-07-01T11:00:00+09:00").toLocalDateTime())
        assertThat(detail.noticeAgencyName).isEqualTo("대전보건대학교")
        assertThat(detail.demandAgencyName).isEqualTo("대전보건대학교")
        assertThat(detail.orderingRegionName).isEqualTo("대전광역시")
        assertThat(detail.budgetAmount?.longValue()).isEqualTo(83_100_000L)
        assertThat(detail.estimatedPrice?.longValue()).isEqualTo(80_900_909L)
        assertThat(detail.basePrice).isNull()
        assertThat(detail.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(detail.successfulBidMethod).isEqualTo("적격심사")
        assertThat(detail.lowerBoundRate).isEqualByComparingTo("87.745")
        assertThat(detail.baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(detail.aValueAcquisitionStatus).isEqualTo(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED)
        assertThat(detail.pureConstructionCost?.longValue()).isEqualTo(10_355_375L)
        assertThat(detail.isLocalRestricted).isTrue()
        assertThat(detail.isIndustryRestricted).isTrue()
        assertThat(detail.isSiteExplanationRequired).isTrue()
        assertThat(detail.isJointVentureMandatory).isTrue()
        assertThat(detail.isPqRequired).isTrue()
        assertThat(detail.isPerformanceRecordRequired).isTrue()
        assertThat(detail.isCrossMarketAllowed).isTrue()
        assertThat(detail.isDetailedBid).isTrue()
        assertThat(detail.bidMethod).isEqualTo("전자입찰")
        assertThat(detail.jointVentureMethod).isEqualTo("공동이행")
        assertThat(detail.noticeUrl).isEqualTo("https://example.com/notice")
    }

    @Test
    @DisplayName("상세 조회는 참가가능지역 상태와 원문 지역명을 반환한다")
    fun findDetail_withParticipationRegions_returnsParticipationRegionReadModels() {
        insertNotice(id = 303L, bidNtceNo = "DETAIL-REGION")
        insertEnrichmentStatus(303L, BidNoticeEnrichmentStatus.HAS_ROWS)
        insertParticipationRegion(
            bidNoticeId = 303L,
            rawRegionName = "전라북도 익산시",
            mappingStatus = "MATCHED_BY_NORMALIZATION",
            normalizedRegionName = "전북특별자치도 익산시",
        )

        val result = bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(id = 303L))

        val detail = requireNotNull(result)
        assertThat(detail.participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(detail.participationRegionDisplayName).isEqualTo("전북특별자치도 익산시")
        assertThat(detail.participationRegions).hasSize(1)
        assertThat(detail.participationRegions.single().name).isEqualTo("전북특별자치도 익산시")
        assertThat(detail.participationRegions.single().rawRegionName).isEqualTo("전라북도 익산시")
        assertThat(
            detail.participationRegions.single().mappingStatus,
        ).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_BY_NORMALIZATION)
    }

    @Test
    @DisplayName("상세 조회는 soft-deleted 공고를 반환하지 않는다")
    fun findDetail_softDeletedNotice_returnsNull() {
        insertNotice(id = 1L, bidNtceNo = "DELETED-DETAIL", deleted = true)

        val result = bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(id = 1L))

        assertThat(result).isNull()
    }

    @Test
    @DisplayName("상세 조회 대상이 없으면 null을 반환한다")
    fun findDetail_missingId_returnsNull() {
        insertNotice(id = 1L, bidNtceNo = "EXISTING")

        val result = bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(id = 404L))

        assertThat(result).isNull()
    }

    @Test
    @DisplayName("상세 조회는 nullable 선택 필드를 null과 기본값으로 매핑한다")
    fun findDetail_nullableOptionalFields_returnsNullsAndDefaults() {
        insertNotice(
            id = 202L,
            bidNtceNo = "NULL-DETAIL",
            bidBeginDate = null,
            bidEndDate = null,
            openDate = null,
            orderAgencyName = null,
            demandAgencyName = null,
            orderingRegionName = null,
            budgetAmount = null,
            estimatedPrice = null,
            contractMethod = null,
            successfulBidMethod = null,
            lowerBoundRate = null,
            pureConstructionCost = null,
            bidMethod = null,
            jointVentureMethod = null,
            noticeUrl = null,
        )

        val result = bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(id = 202L))

        assertThat(result).isNotNull
        val detail = requireNotNull(result)
        assertThat(detail.bidBeginAt).isNull()
        assertThat(detail.noticeChangedAt).isNull()
        assertThat(detail.changeReason).isNull()
        assertThat(detail.bidCloseAt).isNull()
        assertThat(detail.openAt).isNull()
        assertThat(detail.noticeAgencyName).isNull()
        assertThat(detail.demandAgencyName).isNull()
        assertThat(detail.orderingRegionName).isNull()
        assertThat(detail.budgetAmount).isNull()
        assertThat(detail.estimatedPrice).isNull()
        assertThat(detail.basePrice).isNull()
        assertThat(detail.contractMethod).isNull()
        assertThat(detail.successfulBidMethod).isNull()
        assertThat(detail.lowerBoundRate).isNull()
        assertThat(detail.baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(detail.aValueAcquisitionStatus).isEqualTo(BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT)
        assertThat(detail.pureConstructionCost).isNull()
        assertThat(detail.isLocalRestricted).isFalse()
        assertThat(detail.isIndustryRestricted).isFalse()
        assertThat(detail.isSiteExplanationRequired).isFalse()
        assertThat(detail.isJointVentureMandatory).isFalse()
        assertThat(detail.isPqRequired).isFalse()
        assertThat(detail.isPerformanceRecordRequired).isFalse()
        assertThat(detail.isCrossMarketAllowed).isFalse()
        assertThat(detail.isDetailedBid).isFalse()
        assertThat(detail.bidMethod).isNull()
        assertThat(detail.jointVentureMethod).isNull()
        assertThat(detail.noticeUrl).isNull()
    }

    private fun pageQuery(
        keyword: String? = null,
        bidTypes: Set<BidType> = emptySet(),
        statuses: Set<BidNoticeStatus> = emptySet(),
        progressStates: Set<BidNoticeProgressState> = emptySet(),
        regionCodes: Set<String> = emptySet(),
        industryCodes: Set<String> = emptySet(),
        contractMethods: Set<ContractMethod> = emptySet(),
        noticePublishedFrom: LocalDate? = null,
        noticePublishedTo: LocalDate? = null,
        bidCloseFrom: LocalDate? = null,
        bidCloseTo: LocalDate? = null,
        estimatedPriceMin: Long? = null,
        estimatedPriceMax: Long? = null,
        page: Int = 0,
        size: Int = 20,
        sort: BidNoticeListSort = BidNoticeListSort.BID_CLOSE_ASC,
        requestedAt: OffsetDateTime = OffsetDateTime.parse("2026-06-22T09:00:00+09:00"),
    ): BidNoticePageQuery =
        BidNoticePageQuery(
            keyword = keyword,
            bidTypes = bidTypes,
            statuses = statuses,
            progressStates = progressStates,
            regionCodes = regionCodes,
            industryCodes = industryCodes,
            contractMethods = contractMethods,
            noticePublishedFrom = noticePublishedFrom,
            noticePublishedTo = noticePublishedTo,
            bidCloseFrom = bidCloseFrom,
            bidCloseTo = bidCloseTo,
            estimatedPriceMin = estimatedPriceMin,
            estimatedPriceMax = estimatedPriceMax,
            page = page,
            size = size,
            sort = sort,
            requestedAt = requestedAt,
        )

    private fun insertNotice(
        id: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
        noticeName: String = "테스트 공고",
        bidType: BidType = BidType.CONSTRUCTION,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        noticePublishedAt: OffsetDateTime? = null,
        bidQualificationRegistrationDeadlineAt: OffsetDateTime? = null,
        noticeChangedAt: OffsetDateTime? = null,
        changeReason: String? = null,
        bidBeginDate: OffsetDateTime? = closeAt("2026-06-25T10:00:00+09:00"),
        bidEndDate: OffsetDateTime? = closeAt("2026-07-01T10:00:00+09:00"),
        openDate: OffsetDateTime? = closeAt("2026-07-01T11:00:00+09:00"),
        orderAgencyName: String? = "공고기관",
        demandAgencyName: String? = "수요기관",
        orderingRegionName: String? = null,
        budgetAmount: Long? = 83_100_000L,
        estimatedPrice: Long? = 80_900_909L,
        contractMethod: ContractMethod? = null,
        successfulBidMethod: String? = null,
        lowerBoundRate: BigDecimal? = BigDecimal("87.745"),
        baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
        aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
        isApplicable: Boolean? = null,
        pureConstructionCost: Long? = null,
        isLocalRestricted: Boolean = false,
        isIndustryRestricted: Boolean = false,
        isSiteExplanationRequired: Boolean = false,
        isJointVentureMandatory: Boolean = false,
        isPqRequired: Boolean = false,
        isPerformanceRecordRequired: Boolean = false,
        isCrossMarketAllowed: Boolean = false,
        isDetailedBid: Boolean = false,
        bidMethod: String? = null,
        jointVentureMethod: String? = null,
        noticeUrl: String? = null,
        deleted: Boolean = false,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                id,
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                notice_published_at,
                bid_qualification_registration_deadline_at,
                notice_changed_at,
                change_reason,
                bid_begin_date,
                bid_end_date,
                open_date,
                order_agency_name,
                demand_agency_name,
                ordering_region_name,
                budget_amount,
                estimated_price,
                contract_method,
                successful_bid_method,
                lower_bound_rate,
                is_local_restricted,
                is_industry_restricted,
                is_site_explanation_required,
                is_joint_venture_mandatory,
                is_pq_required,
                is_performance_record_required,
                is_cross_market_allowed,
                is_detailed_bid,
                bid_method,
                joint_venture_method,
                notice_url,
                deleted_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
            bidType.name,
            status.name,
            noticePublishedAt,
            bidQualificationRegistrationDeadlineAt,
            noticeChangedAt,
            changeReason,
            bidBeginDate,
            bidEndDate,
            openDate,
            orderAgencyName,
            demandAgencyName,
            orderingRegionName,
            budgetAmount,
            estimatedPrice,
            contractMethod?.name,
            successfulBidMethod,
            lowerBoundRate,
            isLocalRestricted,
            isIndustryRestricted,
            isSiteExplanationRequired,
            isJointVentureMandatory,
            isPqRequired,
            isPerformanceRecordRequired,
            isCrossMarketAllowed,
            isDetailedBid,
            bidMethod,
            jointVentureMethod,
            noticeUrl,
            if (deleted) closeAt("2026-07-01T12:00:00+09:00") else null,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amounts (
                bid_notice_id,
                publication_status,
                pure_construction_cost
            ) VALUES (?, ?, ?)
            """.trimIndent(),
            id,
            baseAmountPublicationStatus.name,
            pureConstructionCost,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_values (
                bid_notice_id,
                acquisition_status,
                is_applicable,
                calculation_status
            ) VALUES (?, ?, ?, 'NOT_REQUESTED')
            """.trimIndent(),
            id,
            aValueAcquisitionStatus.name,
            isApplicable,
        )
    }

    private fun insertEnrichmentStatus(
        bidNoticeId: Long,
        status: BidNoticeEnrichmentStatus,
        enrichmentType: BidNoticeEnrichmentType = BidNoticeEnrichmentType.PARTICIPATION_REGION,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id,
                enrichment_type,
                status,
                processed_at
            ) VALUES (?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            enrichmentType.name,
            status.name,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
    }

    private fun insertParticipationRegion(
        bidNoticeId: Long,
        rawRegionName: String,
        mappingStatus: String,
        normalizedRegionName: String = rawRegionName,
        regionCode: String? = null,
    ) {
        val regionId = regionCode?.let { ensureRegion(it, normalizedRegionName) }
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id,
                region_id,
                raw_region_name,
                normalized_region_name,
                mapping_status,
                limit_sequence_no
            ) VALUES (?, ?, ?, ?, ?, 1)
            """.trimIndent(),
            bidNoticeId,
            regionId,
            rawRegionName,
            normalizedRegionName,
            mappingStatus,
        )
    }

    private fun ensureRegion(
        code: String,
        name: String,
    ): Long {
        jdbcTemplate.update(
            """
            INSERT INTO regions (code, name, depth, full_name)
            VALUES (?, ?, 1, ?)
            ON CONFLICT (code) DO UPDATE
            SET name = EXCLUDED.name, full_name = EXCLUDED.full_name, deleted_at = NULL
            """.trimIndent(),
            code,
            name,
            name,
        )
        return requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM regions WHERE code = ?", Long::class.java, code))
    }

    private fun insertMappedIndustry(
        bidNoticeId: Long,
        code: String,
        name: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO industries (name, code)
            VALUES (?, ?)
            ON CONFLICT (code) DO UPDATE
            SET name = EXCLUDED.name, deleted_at = NULL
            """.trimIndent(),
            name,
            code,
        )
        val industryId = requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM industries WHERE code = ?", Long::class.java, code))
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_industries (bid_notice_id, industry_id, source_type)
            VALUES (?, ?, 'LICENSE_LIMIT')
            """.trimIndent(),
            bidNoticeId,
            industryId,
        )
    }

    private fun insertLicenseLimitNormalization(
        bidNoticeId: Long,
        requiredIndustry: Pair<String, String>,
        allowedIndustries: List<Pair<String, String>>,
    ) {
        val requestKey = "query-license-${UUID.randomUUID()}"
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type,
                        request_key,
                        status,
                        processing_attempt_count,
                        item_count,
                        succeeded_item_count,
                        failed_item_count,
                        excluded_item_count
                    ) VALUES ('LICENSE_LIMIT', ?, 'PROCESSED', 1, 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                ),
            )
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_source_payloads (
                        processing_job_id,
                        source,
                        operation,
                        request_key,
                        request_params,
                        payload_json,
                        fetched_at,
                        item_count,
                        raw_bid_ntce_no,
                        raw_bid_ntce_ord,
                        request_scope
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb, ?, 1, ?, '00', 'BID_NOTICE')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    processingJobId,
                    requestKey,
                    closeAt("2026-07-01T12:00:00+09:00"),
                    "LICENSE-INDUSTRIES",
                ),
            )
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_groups (
                        bid_notice_id,
                        source_payload_id,
                        group_no,
                        raw_bid_ntce_no,
                        raw_bid_ntce_ord
                    ) VALUES (?, ?, 1, 'LICENSE-INDUSTRIES', '00')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    sourcePayloadId,
                ),
            )
        val requirementId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_requirements (
                        group_id,
                        source_payload_id,
                        sequence_no,
                        parsed_license_name,
                        parsed_license_code,
                        mapping_status
                    ) VALUES (?, ?, 1, ?, ?, 'UNMAPPED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    groupId,
                    sourcePayloadId,
                    requiredIndustry.second,
                    requiredIndustry.first,
                ),
            )

        allowedIndustries.forEach { (code, name) ->
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_license_limit_allowed_industries (
                    requirement_id,
                    parsed_industry_name,
                    parsed_industry_code,
                    mapping_status
                ) VALUES (?, ?, ?, 'UNMAPPED')
                """.trimIndent(),
                requirementId,
                name,
                code,
            )
        }
    }

    private fun insertResult(
        bidNoticeId: Long,
        id: Long,
        bidClassificationNo: String = "1",
        rebidNo: String = "000",
        status: BidNoticeResultStatus,
        actualOpenAt: OffsetDateTime?,
        plannedOpenAt: OffsetDateTime? = null,
        winnerName: String? = null,
        successfulBidAmount: BigDecimal? = null,
        successfulBidRate: BigDecimal? = null,
        participantCount: Int? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_results (
                id,
                bid_notice_id,
                bid_clsfc_no,
                rbid_no,
                result_status,
                planned_open_at,
                actual_open_at,
                winner_name,
                successful_bid_amount,
                successful_bid_rate,
                participant_count
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            bidNoticeId,
            bidClassificationNo,
            rebidNo,
            status.name,
            plannedOpenAt,
            actualOpenAt,
            winnerName,
            successfulBidAmount,
            successfulBidRate,
            participantCount,
        )
    }

    private fun closeAt(value: String): OffsetDateTime = OffsetDateTime.parse(value)
}
