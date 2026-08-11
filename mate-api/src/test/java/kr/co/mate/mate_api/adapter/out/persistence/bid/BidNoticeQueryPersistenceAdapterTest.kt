package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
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
        bidCloseFrom: LocalDate? = null,
        bidCloseTo: LocalDate? = null,
        page: Int = 0,
        size: Int = 20,
    ): BidNoticePageQuery =
        BidNoticePageQuery(
            keyword = keyword,
            bidCloseFrom = bidCloseFrom,
            bidCloseTo = bidCloseTo,
            page = page,
            size = size,
            sort = BidNoticeListSort.BID_CLOSE_ASC,
        )

    private fun insertNotice(
        id: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
        noticeName: String = "테스트 공고",
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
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
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
            BidType.CONSTRUCTION.name,
            status.name,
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
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id,
                enrichment_type,
                status,
                processed_at
            ) VALUES (?, 'PARTICIPATION_REGION', ?, ?)
            """.trimIndent(),
            bidNoticeId,
            status.name,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
    }

    private fun insertParticipationRegion(
        bidNoticeId: Long,
        rawRegionName: String,
        mappingStatus: String,
        normalizedRegionName: String = rawRegionName,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id,
                raw_region_name,
                normalized_region_name,
                mapping_status,
                limit_sequence_no
            ) VALUES (?, ?, ?, ?, 1)
            """.trimIndent(),
            bidNoticeId,
            rawRegionName,
            normalizedRegionName,
            mappingStatus,
        )
    }

    private fun closeAt(value: String): OffsetDateTime = OffsetDateTime.parse(value)
}
