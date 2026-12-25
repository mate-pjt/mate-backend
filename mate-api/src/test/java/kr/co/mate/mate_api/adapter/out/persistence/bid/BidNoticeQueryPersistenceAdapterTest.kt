package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeLicenseLimitSourceFinalIndustryReader
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeEligibilityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeScheduleStatus
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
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
    private lateinit var industryIndexPort: BidNoticeLicenseLimitIndustryIndexPort

    @Autowired
    private lateinit var licenseSourceFinalIndustryReader: BidNoticeLicenseLimitSourceFinalIndustryReader

    @Autowired
    private lateinit var bidNoticeQueryUseCase: BidNoticeQueryUseCase

    @Autowired
    private lateinit var baseAmountSectionQuery: BidNoticeBaseAmountSectionQueryUseCase

    @Autowired
    private lateinit var baseAmountSummaryPort: AdminBidNoticeBaseAmountSummaryPort

    @Autowired
    private lateinit var adminBidNoticeListRowQueryPort: AdminBidNoticeListRowQueryPort

    @Autowired
    private lateinit var publicBidNoticeListRowQueryPort: PublicBidNoticeListRowQueryPort

    @Autowired
    private lateinit var adminBidNoticeFactsPort: AdminBidNoticeFactsPort

    @Autowired
    private lateinit var publicationReadPort: BidNoticeUserPublicationReadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_publications RESTART IDENTITY CASCADE")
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
    @DisplayName("관리자 표시 행은 0분류 singleton과 canonical 분류를 펼친 뒤 안정적으로 page를 나눈다")
    fun findAdminRowPage_expandsClassificationsBeforePagination() {
        insertNotice(
            id = 1L,
            bidNtceNo = "CONSTRUCTION",
            bidType = BidType.CONSTRUCTION,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 321L,
        )
        insertNotice(id = 2L, bidNtceNo = "GOODS-ZERO", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "SERVICE-ONE", bidType = BidType.SERVICE)
        insertNotice(id = 4L, bidNtceNo = "GOODS-MULTI", bidType = BidType.GOODS)
        insertResult(
            bidNoticeId = 3L,
            id = 301L,
            bidClassificationNo = "7",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
        )
        insertClassificationBaseAmounts(4L, "GOODS-MULTI", "00", 100L, 200L)
        insertPurchaseItemObservation(
            bidNoticeId = 4L,
            bidClassificationNo = "2",
            createdAt = closeAt("2026-06-18T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 4L,
            id = 401L,
            bidClassificationNo = "2",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
            createdAt = closeAt("2026-06-19T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 4L,
            id = 402L,
            bidClassificationNo = "10",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
        )

        val firstPage = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 0, size = 4))
        val secondPage = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 1, size = 4))
        val emptyPage = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 2, size = 4))

        assertThat(firstPage.totalElements).isEqualTo(6)
        assertThat(secondPage.totalElements).isEqualTo(6)
        assertThat(emptyPage.totalElements).isEqualTo(6)
        assertThat(emptyPage.items).isEmpty()
        assertThat(firstPage.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(1L to null, 2L to null, 3L to "7", 4L to "1")
        assertThat(secondPage.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(4L to "2", 4L to "10")
        assertThat(firstPage.items.map { it.knownClassificationCount })
            .containsExactly(0, 0, 1, 3)
        assertThat(secondPage.items)
            .extracting<Int> { it.knownClassificationCount }
            .containsOnly(3)
        assertThat(firstPage.items.map { it.baseAmount })
            .containsExactly(321L.toBigDecimal(), null, null, 100L.toBigDecimal())
        assertThat(secondPage.items.map { it.baseAmount })
            .containsExactly(200L.toBigDecimal(), null)
        assertThat(secondPage.items.first().observedAt)
            .isEqualTo(closeAt("2026-06-18T10:00:00+09:00"))
        assertThat(firstPage.items).allSatisfy { row ->
            if (row.bidClsfcNo == null) {
                assertThat(row.observedAt).isNull()
            } else {
                assertThat(row.observedAt).isNotNull()
            }
        }
    }

    @Test
    @DisplayName("최신순에서 같은 분류를 한 번만 세고 한 공고가 여러 페이지에 걸려도 순서를 유지한다")
    fun findPublicRowPage_latestKeepsDistinctRowsAcrossPages() {
        val publishedAt = closeAt("2026-06-21T10:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "NO-DATE", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "NO-DATE", "00", "5" to 500L)
        insertPurchaseItemObservation(1L, "7", publishedAt)
        insertNotice(id = 2L, bidNtceNo = "SAME-DATE", noticePublishedAt = publishedAt)
        insertNotice(id = 3L, bidNtceNo = "MULTI", bidType = BidType.GOODS, noticePublishedAt = publishedAt)
        insertClassificationBaseAmountsByIdentity(3L, "MULTI", "00", "10" to 300L, "1" to 100L, "2" to 200L)
        insertPurchaseItemObservation(3L, "2", publishedAt)
        val query = publicRowPageQuery(size = 2)
        val pages =
            (0..3).map { page ->
                publicBidNoticeListRowQueryPort.findPage(
                    query.copy(noticeQuery = query.noticeQuery.copy(page = page, sort = BidNoticeListSort.NOTICE_PUBLISHED_DESC)),
                )
            }

        assertThat(pages.map { it.totalElements }).containsOnly(6L)
        assertThat(pages.map { it.items.size }).containsExactly(2, 2, 2, 0)
        assertThat(pages.flatMap { it.items }.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(3L to "1", 3L to "2", 3L to "10", 2L to null, 1L to "5", 1L to "7")
        assertThat(pages[2].items.last().knownClassificationCount).isEqualTo(2)
        assertThat(pages[2].items.last().baseAmount).isNull()
    }

    @Test
    @DisplayName("기초금액 필터는 앞선 공고가 탈락해도 페이지를 채우고 분류 수는 필터 전 값을 유지한다")
    fun findPublicRowPage_filtersClassificationAmountBeforePageLimit() {
        insertNotice(id = 1L, bidNtceNo = "MULTI", bidType = BidType.SERVICE)
        insertClassificationBaseAmountsByIdentity(1L, "MULTI", "00", "1" to 10L, "2" to 200L, "3" to 300L)
        insertNotice(id = 2L, bidNtceNo = "MISSING", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "LOW", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(3L, "LOW", "00", "1" to 50L)
        val query = publicRowPageQuery(size = 1, amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 200L)
        val second =
            publicBidNoticeListRowQueryPort.findPage(
                query.copy(noticeQuery = query.noticeQuery.copy(page = 1, sort = BidNoticeListSort.NOTICE_PUBLISHED_DESC)),
            )

        assertThat(second.totalElements).isEqualTo(2)
        val row = second.items.single()
        assertThat(row.bidClsfcNo).isEqualTo("3")
        assertThat(row.knownClassificationCount).isEqualTo(3)
        assertThat(row.baseAmount).isEqualTo(300L.toBigDecimal())
    }

    @Test
    @DisplayName("전체 목록은 공사는 한 행, 물품·용역은 0·1·여러 분류를 표시 행으로 펼쳐 page를 나눈다")
    fun findPublicRowPage_expandsClassificationsBeforePaginationAndKeepsLegacyPage() {
        insertNotice(
            id = 1L,
            bidNtceNo = "PUBLIC-CONSTRUCTION",
            bidType = BidType.CONSTRUCTION,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 321L,
        )
        insertNotice(id = 2L, bidNtceNo = "PUBLIC-GOODS-ZERO", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "PUBLIC-SERVICE-ONE", bidType = BidType.SERVICE)
        insertNotice(id = 4L, bidNtceNo = "PUBLIC-GOODS-MULTI", bidType = BidType.GOODS)
        insertNotice(id = 5L, bidNtceNo = "ADMIN-ONLY", bidType = BidType.CONSTRUCTION, userPublished = false)
        insertResult(
            bidNoticeId = 1L,
            id = 101L,
            bidClassificationNo = "99",
            status = BidNoticeResultStatus.NOT_PUBLISHED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
        )
        insertClassificationBaseAmountsByIdentity(2L, "PUBLIC-GOODS-ZERO", "00", "0" to 500L)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_base_amount_collection_states state
               SET last_complete_snapshot_at = payload.fetched_at
              FROM bid_notice_base_amount_source_payloads payload
             WHERE state.bid_notice_id = 2 AND payload.id = state.last_complete_source_payload_id
            """.trimIndent(),
        )
        insertClassificationBaseAmountsByIdentity(3L, "PUBLIC-SERVICE-ONE", "00", "7" to 700L)
        insertClassificationBaseAmountsByIdentity(
            4L,
            "PUBLIC-GOODS-MULTI",
            "00",
            "10" to 1_000L,
            "2" to 200L,
            "1" to 100L,
        )

        val legacy = bidNoticeQueryPort.findPage(pageQuery(size = 20))
        val first = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(page = 0, size = 4))
        val second = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(page = 1, size = 4))
        val empty = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(page = 2, size = 4))
        val admin = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(size = 20))
        val adminLegacy =
            bidNoticeQueryPort.findPage(
                pageQuery(adminQuery = AdminBidNoticeListQuery(publicQuery = BidNoticeListQuery()), size = 20),
            )

        assertThat(legacy.totalElements).isEqualTo(4)
        assertThat(legacy.items.map { it.id }).containsExactly(4L, 3L, 2L, 1L)
        assertThat(first.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(1L to null, 2L to "0", 3L to "7", 4L to "1")
        assertThat(second.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(4L to "2", 4L to "10")
        assertThat(first.items.map { it.knownClassificationCount }).containsExactly(0, 1, 1, 3)
        assertThat(first.items[1].baseAmount).isEqualTo(500L.toBigDecimal())
        val selected = baseAmountSectionQuery.get(BidNoticeBaseAmountSectionQuery(2L, "0"))
        assertThat(selected.items.single().bidClsfcNo).isEqualTo("0")
        assertThat(selected.items.single().baseAmount).isEqualTo(500L.toBigDecimal())
        assertThat(second.items.map { it.baseAmount }).containsExactly(200L.toBigDecimal(), 1_000L.toBigDecimal())
        assertThat(listOf(first.totalElements, second.totalElements, empty.totalElements)).containsOnly(6L)
        assertThat(empty.items).isEmpty()
        assertThat(admin.totalElements).isEqualTo(7)
        assertThat(admin.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(1L to null, 2L to "0", 3L to "7", 4L to "1", 4L to "2", 4L to "10", 5L to null)
        assertThat(adminLegacy.totalElements).isEqualTo(5)
        assertThat(adminLegacy.items.map { it.id }).contains(5L)
        assertThat(adminBidNoticeFactsPort.findByBidNoticeId(5L)).isNotNull
    }

    @Test
    @DisplayName("publication read는 활성 공개만 true이고 미공개·삭제·미존재를 모두 false로 반환한다")
    fun publicationRead_returnsOnlyActivePublishedNotice() {
        insertNotice(id = 1L, bidNtceNo = "PUBLISHED")
        insertNotice(id = 2L, bidNtceNo = "UNPUBLISHED", userPublished = false)
        insertNotice(id = 3L, bidNtceNo = "DELETED-PUBLISHED", deleted = true, userPublished = true)

        assertThat(publicationReadPort.isPublished(1L)).isTrue()
        assertThat(publicationReadPort.isPublished(2L)).isFalse()
        assertThat(publicationReadPort.isPublished(3L)).isFalse()
        assertThat(publicationReadPort.isPublished(404L)).isFalse()
    }

    @Test
    @DisplayName("전체 목록은 기간·행 금액·공고 금액·계약 방법을 선택한 DB 값에 적용한다")
    fun findPublicRowPage_appliesDateAmountAndContractFilters() {
        insertNotice(
            id = 1L,
            bidNtceNo = "PUBLIC-FILTER-MATCH",
            bidType = BidType.GOODS,
            bidBeginDate = closeAt("2026-06-23T00:00:00+09:00"),
            bidQualificationRegistrationDeadlineAt = closeAt("2026-06-23T12:00:00+09:00"),
            bidEndDate = closeAt("2026-06-23T23:59:59+09:00"),
            estimatedPrice = 900L,
            contractMethod = ContractMethod.GENERAL,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "PUBLIC-FILTER-OTHER",
            bidType = BidType.GOODS,
            bidBeginDate = closeAt("2026-06-24T00:00:00+09:00"),
            bidQualificationRegistrationDeadlineAt = closeAt("2026-06-24T12:00:00+09:00"),
            bidEndDate = closeAt("2026-06-24T23:59:59+09:00"),
            estimatedPrice = 1_500L,
            contractMethod = ContractMethod.LIMITED,
        )
        insertClassificationBaseAmountsByIdentity(1L, "PUBLIC-FILTER-MATCH", "00", "1" to 100L, "2" to 200L)
        insertClassificationBaseAmountsByIdentity(2L, "PUBLIC-FILTER-OTHER", "00", "1" to 300L)

        PersonalBidNoticeDateType.entries.forEach { dateType ->
            val result =
                publicBidNoticeListRowQueryPort.findPage(
                    publicRowPageQuery(
                        dateType = dateType,
                        dateFrom = LocalDate.parse("2026-06-23"),
                        dateTo = LocalDate.parse("2026-06-23"),
                    ),
                )
            assertThat(result.items.map { it.notice.id }).containsOnly(1L)
        }
        val baseAmount =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(
                    amountType = PersonalBidNoticeAmountType.BASE_PRICE,
                    amountMin = 150L,
                    amountMax = 250L,
                ),
            )
        val estimated =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(
                    amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE,
                    amountMin = 800L,
                    amountMax = 1_000L,
                    contractMethods = setOf(ContractMethod.GENERAL),
                ),
            )

        assertThat(baseAmount.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(1L to "2")
        assertThat(estimated.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(1L to "1", 1L to "2")
    }

    @Test
    @DisplayName("곧 마감은 현재 시각 초과부터 3일 이하만 포함하고 공동도급 가능과 의무를 겹치지 않게 나눈다")
    fun findPublicRowPage_closingSoonAndJointContractUseExactBoundaries() {
        val requestedAt = closeAt("2026-06-22T09:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "CLOSE-NOW", bidEndDate = requestedAt, jointSupplyMethodCode = "01")
        insertNotice(id = 2L, bidNtceNo = "CLOSE-THREE-DAYS", bidEndDate = requestedAt.plusDays(3), jointSupplyMethodCode = "01")
        insertNotice(
            id = 3L,
            bidNtceNo = "CLOSE-AFTER-THREE",
            bidEndDate = requestedAt.plusDays(3).plusSeconds(1),
            jointSupplyMethodCode = "01",
        )
        insertNotice(id = 4L, bidNtceNo = "NAME-ONLY", bidEndDate = requestedAt.plusDays(1), jointSupplyMethodName = "공동이행")
        insertNotice(
            id = 5L,
            bidNtceNo = "REQUIRED",
            bidEndDate = requestedAt.plusDays(2),
            regionalMandatoryRule = "APPLICABLE",
            jointSupplyMethodCode = "01",
        )

        val all =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(
                    view = BidNoticeListView.CLOSING_SOON,
                    dateType = PersonalBidNoticeDateType.BID_CLOSE,
                    dateFrom = LocalDate.parse("2030-01-01"),
                    dateTo = LocalDate.parse("2030-01-01"),
                ),
            )
        val available =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.CLOSING_SOON, jointContract = PersonalBidNoticeJointContract.AVAILABLE),
            )
        val required =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.CLOSING_SOON, jointContract = PersonalBidNoticeJointContract.REQUIRED),
            )

        val construction =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.CLOSING_SOON, bidTypes = setOf(BidType.CONSTRUCTION)),
            )
        assertThat(construction.totalElements).isEqualTo(3)
        assertThat(construction.items.map { it.notice.id }).containsExactly(4L, 5L, 2L)
        assertThat(all.items.map { it.notice.id }).containsExactly(4L, 5L, 2L)
        assertThat(available.items.map { it.notice.id }).containsExactly(2L)
        assertThat(required.items.map { it.notice.id }).containsExactly(5L)
    }

    @Test
    @DisplayName("전체와 곧 마감 목록은 공개된 새 차수나 취소된 새 차수가 있는 옛 차수를 숨긴다")
    fun findPublicRowPage_hidesSupersededRounds() {
        val closing = closeAt("2026-06-23T09:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "CORRECTED", bidNtceOrd = "000", bidEndDate = closing)
        insertNotice(id = 2L, bidNtceNo = "CORRECTED", bidNtceOrd = "001", bidEndDate = closing, status = BidNoticeStatus.MODIFIED)
        insertNotice(id = 3L, bidNtceNo = "CANCELLED", bidNtceOrd = "000", bidEndDate = closing)
        insertNotice(
            id = 4L,
            bidNtceNo = "CANCELLED",
            bidNtceOrd = "001",
            bidEndDate = closing,
            status = BidNoticeStatus.CANCELLED,
            userPublished = false,
        )
        insertNotice(id = 5L, bidNtceNo = "WAITING", bidNtceOrd = "000", bidEndDate = closing)
        insertNotice(
            id = 6L,
            bidNtceNo = "WAITING",
            bidNtceOrd = "001",
            bidEndDate = closing,
            status = BidNoticeStatus.MODIFIED,
            userPublished = false,
        )
        insertNotice(id = 7L, bidNtceNo = "DELETED-NEXT", bidNtceOrd = "000", bidEndDate = closing)
        insertNotice(id = 8L, bidNtceNo = "DELETED-NEXT", bidNtceOrd = "001", bidEndDate = closing, deleted = true)
        // 차수의 자릿수가 다르면 숫자로 비교하고, 숫자가 아닌 차수는 앞뒤를 정하지 않고 모두 남긴다.
        insertNotice(id = 9L, bidNtceNo = "WIDTH", bidNtceOrd = "99", bidEndDate = closing)
        insertNotice(id = 10L, bidNtceNo = "WIDTH", bidNtceOrd = "100", bidEndDate = closing)
        insertNotice(id = 11L, bidNtceNo = "TEXT", bidNtceOrd = "000", bidEndDate = closing)
        insertNotice(id = 12L, bidNtceNo = "TEXT", bidNtceOrd = "A1", bidEndDate = closing)

        BidNoticeListView.entries.filter { it != BidNoticeListView.RESULT }.forEach { view ->
            val page = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(view = view))
            // 새 차수가 아직 공개 전이면 옛 차수를 남겨 공고가 목록에서 통째로 사라지지 않게 한다.
            assertThat(page.items.map { it.notice.id }).describedAs(view.name).containsExactlyInAnyOrder(2L, 5L, 7L, 10L, 11L, 12L)
            assertThat(page.totalElements).isEqualTo(6)
        }
    }

    @Test
    @DisplayName("전체 목록은 검색할 때만 아직 마감되지 않은 취소 공고를 취소 상태로 함께 보여 준다")
    fun findPublicRowPage_searchIncludesCancelledBeforeClosing() {
        fun insert(
            id: Long,
            number: String,
            round: String = "001",
            closesAt: String = "2026-06-23T09:00:00+09:00",
            status: BidNoticeStatus = BidNoticeStatus.CANCELLED,
            published: Boolean = true,
        ) = insertNotice(
            id = id,
            bidNtceNo = number,
            bidNtceOrd = round,
            status = status,
            bidBeginDate = closeAt("2026-06-20T09:00:00+09:00"),
            bidEndDate = closeAt(closesAt),
            userPublished = published,
        )
        insert(1L, "ROAD-1", round = "000", status = BidNoticeStatus.NORMAL)
        insert(2L, "ROAD-2", round = "000", status = BidNoticeStatus.NORMAL)
        insert(3L, "ROAD-2")
        insert(4L, "ROAD-3", closesAt = "2026-06-21T09:00:00+09:00")
        insert(5L, "ROAD-4", published = false)
        insert(6L, "BRIDGE")
        // 마감 전이라도 결과가 발표된 공고는 검색해도 나오지 않는다.
        insert(7L, "ROAD-5", round = "000", status = BidNoticeStatus.NORMAL)
        insertResult(7L, 701L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-06-21T11:00:00+09:00"))

        fun find(
            view: BidNoticeListView,
            keyword: String?,
        ) = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(view = view, keyword = keyword))

        val searched = find(BidNoticeListView.ALL, "road")
        assertThat(searched.items.associate { it.notice.id to it.notice.progressState })
            .isEqualTo(mapOf(1L to BidNoticeProgressState.OPEN, 3L to BidNoticeProgressState.CANCELLED))
        assertThat(searched.totalElements).isEqualTo(2)
        assertThat(find(BidNoticeListView.ALL, null).items.map { it.notice.id }).containsExactly(1L)
        assertThat(find(BidNoticeListView.CLOSING_SOON, "road").items.map { it.notice.id }).containsExactly(1L)
    }

    @Test
    @DisplayName("곧 마감은 한 공고의 분류가 여러 페이지에 걸려도 마감 순서·건수·분류 수를 유지하고 금액은 분류별로 거른다")
    fun findPublicRowPage_closingSoonKeepsClassificationRowsAcrossPages() {
        val requestedAt = closeAt("2026-06-22T09:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "LATER", bidType = BidType.SERVICE, bidEndDate = requestedAt.plusDays(2))
        insertClassificationBaseAmountsByIdentity(1L, "LATER", "00", "1" to 50L)
        insertNotice(id = 2L, bidNtceNo = "MULTI", bidType = BidType.GOODS, bidEndDate = requestedAt.plusDays(1))
        insertClassificationBaseAmountsByIdentity(2L, "MULTI", "00", "10" to 300L, "1" to 100L, "2" to 200L)
        insertPurchaseItemObservation(2L, "2", requestedAt)
        insertNotice(id = 3L, bidNtceNo = "NO-CLASS", bidType = BidType.GOODS, bidEndDate = requestedAt.plusDays(3))
        insertNotice(id = 4L, bidNtceNo = "OUTSIDE", bidType = BidType.GOODS, bidEndDate = requestedAt.plusDays(4))
        insertClassificationBaseAmountsByIdentity(4L, "OUTSIDE", "00", "1" to 200L)
        val query = publicRowPageQuery(view = BidNoticeListView.CLOSING_SOON, size = 2, requestedAt = requestedAt)

        val pages = (0..3).map { publicBidNoticeListRowQueryPort.findPage(query.copy(noticeQuery = query.noticeQuery.copy(page = it))) }
        val priced =
            publicBidNoticeListRowQueryPort.findPage(query.copy(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 200L))

        assertThat(pages.map { it.totalElements }).containsOnly(5L)
        assertThat(pages.map { it.items.size }).containsExactly(2, 2, 1, 0)
        assertThat(pages.flatMap { it.items }.map { Triple(it.notice.id, it.bidClsfcNo, it.knownClassificationCount) })
            .containsExactly(Triple(2L, "1", 3), Triple(2L, "2", 3), Triple(2L, "10", 3), Triple(1L, "1", 1), Triple(3L, null, 0))
        assertThat(priced.totalElements).isEqualTo(2)
        assertThat(priced.items.map { it.bidClsfcNo to it.knownClassificationCount }).containsExactly("2" to 3, "10" to 3)
    }

    @Test
    @DisplayName("전체 목록은 기존 시작 전과 진행 중 판정만 합치고 취소·마감·결과 공고를 제외한다")
    fun findPublicRowPage_allUsesLegacyUpcomingOrOpenProgress() {
        val requestedAt = closeAt("2026-06-22T09:00:00+09:00")
        insertNotice(id = 1L, bidNtceNo = "UPCOMING", bidBeginDate = requestedAt.plusSeconds(1))
        insertNotice(id = 2L, bidNtceNo = "OPEN", bidBeginDate = requestedAt.minusSeconds(1), bidEndDate = requestedAt.plusSeconds(1))
        insertNotice(id = 3L, bidNtceNo = "CLOSED", bidBeginDate = null, bidEndDate = requestedAt)
        insertNotice(id = 4L, bidNtceNo = "CANCELLED", status = BidNoticeStatus.CANCELLED)
        insertNotice(id = 5L, bidNtceNo = "RESULT", bidBeginDate = null, bidEndDate = requestedAt.plusDays(1))
        insertResult(
            bidNoticeId = 5L,
            id = 501L,
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = requestedAt.minusDays(1),
        )

        val rowPage = publicBidNoticeListRowQueryPort.findPage(publicRowPageQuery(requestedAt = requestedAt))
        val legacyActive =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    progressStates = setOf(BidNoticeProgressState.UPCOMING, BidNoticeProgressState.OPEN),
                    requestedAt = requestedAt,
                ),
            )

        assertThat(rowPage.items.map { it.notice.id }).containsExactly(2L, 1L)
        assertThat(legacyActive.items.map { it.id }).containsExactly(2L, 1L)
    }

    @Test
    @DisplayName("결과 목록은 분류별 최신 회차를 먼저 고르고 최신 상태가 미발표이면 과거 낙찰 결과도 숨긴다")
    fun findPublicResultRowPage_usesLatestSequenceBeforePublishedStatus() {
        insertNotice(id = 1L, bidNtceNo = "RESULT-HIDDEN", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "RESULT-MULTI", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "RESULT-CONSTRUCTION", bidType = BidType.CONSTRUCTION)
        insertResult(
            bidNoticeId = 1L,
            id = 101L,
            bidClassificationNo = "1",
            rebidNo = "000",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
            winnerName = "과거 낙찰자",
            successfulBidAmount = BigDecimal("1000"),
            successfulBidRate = BigDecimal("88.1"),
        )
        insertResult(
            bidNoticeId = 1L,
            id = 102L,
            bidClassificationNo = "1",
            rebidNo = "001",
            status = BidNoticeResultStatus.NOT_PUBLISHED,
            actualOpenAt = null,
        )
        insertResult(
            bidNoticeId = 2L,
            id = 201L,
            bidClassificationNo = "1",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-03T11:00:00+09:00"),
            winnerName = "분류 1 낙찰자",
            successfulBidAmount = BigDecimal("1234.56"),
            successfulBidRate = BigDecimal("87.654321"),
            participantCount = 9,
        )
        insertResult(
            bidNoticeId = 2L,
            id = 202L,
            bidClassificationNo = "2",
            rebidNo = "000",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-02T11:00:00+09:00"),
            winnerName = "이전 분류 2 낙찰자",
        )
        insertResult(
            bidNoticeId = 2L,
            id = 203L,
            bidClassificationNo = "2",
            rebidNo = "001",
            status = BidNoticeResultStatus.AWARD_PENDING,
            actualOpenAt = closeAt("2026-07-04T11:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 2L,
            id = 204L,
            bidClassificationNo = "10",
            status = BidNoticeResultStatus.UNSUCCESSFUL,
            actualOpenAt = null,
            plannedOpenAt = closeAt("2026-07-03T11:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 3L,
            id = 301L,
            bidClassificationNo = "A",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-02T10:00:00+09:00"),
        )
        insertResult(
            bidNoticeId = 3L,
            id = 302L,
            bidClassificationNo = "B",
            status = BidNoticeResultStatus.AWARD_PENDING,
            actualOpenAt = closeAt("2026-07-02T10:00:00+09:00"),
        )

        val evidence = insertParticipantEvidence(2L, 201L)
        insertParticipant(201L, evidence, "1", 2, "나중 동점 업체")
        insertParticipant(201L, evidence, "1", 1, "화면 1순위 업체")
        insertParticipant(201L, evidence, "2", 3, "다른 업체")
        jdbcTemplate.update("UPDATE bid_notice_result_participants SET bid_rate = 86.25 WHERE bid_result_id = 201 AND source_row_order = 1")
        val previousEvidence = insertParticipantEvidence(2L, 202L)
        insertParticipant(202L, previousEvidence, "1", 1, "이전 회차 업체")
        val search = publicRowPageQuery(view = BidNoticeListView.RESULT, size = 1)
        val matched = publicBidNoticeListRowQueryPort.findPage(search.copy(noticeQuery = search.noticeQuery.copy(keyword = "화면 1순위")))
        val notSelected = publicBidNoticeListRowQueryPort.findPage(search.copy(noticeQuery = search.noticeQuery.copy(keyword = "나중 동점")))
        assertThat(matched.totalElements).isEqualTo(1)
        assertThat(
            matched.items
                .single()
                .resultSummary
                ?.openingFirstPlace
                ?.companyName,
        ).isEqualTo("화면 1순위 업체")
        assertThat(notSelected.totalElements).isEqualTo(0)
        assertThat(
            matched.items
                .single()
                .resultSummary
                ?.openingFirstPlace
                ?.bidRate,
        ).isEqualByComparingTo("86.25")
        assertThat(
            matched.items
                .single()
                .resultSummary
                ?.successfulBidRate,
        ).isEqualByComparingTo("87.654321")
        val previous = publicBidNoticeListRowQueryPort.findPage(search.copy(noticeQuery = search.noticeQuery.copy(keyword = "이전 회차 업체")))
        assertThat(previous.totalElements).isEqualTo(0)

        val first =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.RESULT, page = 0, size = 3),
            )
        val second =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.RESULT, page = 1, size = 3),
            )

        val bounded =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.RESULT).copy(successfulBidAmountMin = 1234, successfulBidAmountMax = 1235),
            )
        val excluded =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.RESULT).copy(successfulBidAmountMin = 1235),
            )
        assertThat(bounded.totalElements).isEqualTo(1)
        assertThat(
            bounded.items
                .single()
                .resultSummary
                ?.bidResultId,
        ).isEqualTo(201L)
        assertThat(excluded.totalElements).isEqualTo(0)

        assertThat(first.totalElements).isEqualTo(4)
        assertThat(first.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(2L to "2", 2L to "1", 2L to "10")
        assertThat(second.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(3L to null)
        assertThat((first.items + second.items).map { it.notice.id }).doesNotContain(1L)
        assertThat(first.items.first().resultSummary)
            .satisfies({ assertThat(it?.rebidNo).isEqualTo("001") })
            .satisfies({ assertThat(it?.status).isEqualTo(BidNoticeResultStatus.AWARD_PENDING) })
            .satisfies({ assertThat(it?.winnerName).isNull() })
            .satisfies({ assertThat(it?.successfulBidAmount).isNull() })
            .satisfies({ assertThat(it?.successfulBidRate).isNull() })
        assertThat(first.items[1].resultSummary)
            .satisfies({ assertThat(it?.winnerName).isEqualTo("분류 1 낙찰자") })
            .satisfies({ assertThat(it?.successfulBidAmount).isEqualByComparingTo("1234.56") })
            .satisfies({ assertThat(it?.successfulBidRate).isEqualByComparingTo("87.654321") })
        assertThat(
            second.items
                .single()
                .resultSummary
                ?.bidResultId,
        ).isEqualTo(302L)
    }

    @Test
    fun findPublicResultRowPage_companyAndExactAwardAmountPaginateMatchingRows() {
        insertNotice(id = 1L, bidNtceNo = "MATCH-1", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "MATCH-2", bidType = BidType.GOODS)
        insertResult(
            1L,
            1101L,
            "1",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-02T11:00:00+09:00"),
            winnerName = "최종 낙찰자 A",
            successfulBidAmount = BigDecimal("500"),
        )
        insertResult(
            2L,
            1201L,
            "2",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
            winnerName = "최종 낙찰자 B",
            successfulBidAmount = BigDecimal("500"),
        )
        insertParticipant(1101L, insertParticipantEvidence(1L, 1101L), "1", 1, "공통검색 업체 A")
        insertParticipant(1201L, insertParticipantEvidence(2L, 1201L), "1", 1, "공통검색 업체 B")

        val base = publicRowPageQuery(view = BidNoticeListView.RESULT, size = 1)
        val query =
            base.copy(
                noticeQuery = base.noticeQuery.copy(keyword = "공통검색"),
                successfulBidAmountMin = 500,
                successfulBidAmountMax = 500,
            )
        val first = publicBidNoticeListRowQueryPort.findPage(query)
        val second = publicBidNoticeListRowQueryPort.findPage(query.copy(noticeQuery = query.noticeQuery.copy(page = 1)))

        assertThat(first.totalElements).isEqualTo(2)
        assertThat(second.totalElements).isEqualTo(2)
        assertThat(first.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(1L to "1")
        assertThat(second.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(2L to "2")
        assertThat(
            first.items
                .single()
                .resultSummary
                ?.openingFirstPlace
                ?.companyName,
        ).isEqualTo("공통검색 업체 A")
        assertThat(
            first.items
                .single()
                .resultSummary
                ?.winnerName,
        ).isEqualTo("최종 낙찰자 A")
        assertThat(
            second.items
                .single()
                .resultSummary
                ?.openingFirstPlace
                ?.companyName,
        ).isEqualTo("공통검색 업체 B")
        assertThat(
            second.items
                .single()
                .resultSummary
                ?.winnerName,
        ).isEqualTo("최종 낙찰자 B")
    }

    @Test
    fun findPublicResultRowPage_zeroAmountIsDistinctFromMissingAmount() {
        insertNotice(id = 1L, bidNtceNo = "ZERO", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "NULL", bidType = BidType.GOODS)
        insertResult(
            1L,
            101L,
            "1",
            status = BidNoticeResultStatus.AWARDED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
            successfulBidAmount = BigDecimal.ZERO,
        )
        insertResult(2L, 201L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))
        val query = publicRowPageQuery(view = BidNoticeListView.RESULT).copy(successfulBidAmountMin = 0, successfulBidAmountMax = 0)
        val result = publicBidNoticeListRowQueryPort.findPage(query)
        assertThat(result.totalElements).isEqualTo(1)
        assertThat(
            result.items
                .single()
                .notice.id,
        ).isEqualTo(1L)
    }

    @Test
    @DisplayName("결과 목록은 개찰일 양끝을 포함하고 같은 행 집합으로 count와 page를 계산한다")
    fun findPublicResultRowPage_appliesOpenDateBoundariesBeforePagination() {
        insertNotice(id = 1L, bidNtceNo = "RESULT-FROM", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "RESULT-TO", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "RESULT-OUT", bidType = BidType.GOODS)
        insertResult(1L, 101L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T00:00:00+09:00"))
        insertResult(2L, 201L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T23:59:59+09:00"))
        insertResult(3L, 301L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-02T00:00:00+09:00"))

        val page =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(
                    view = BidNoticeListView.RESULT,
                    dateFrom = LocalDate.parse("2026-07-01"),
                    dateTo = LocalDate.parse("2026-07-01"),
                    page = 0,
                    size = 1,
                ),
            )
        val next =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(
                    view = BidNoticeListView.RESULT,
                    dateFrom = LocalDate.parse("2026-07-01"),
                    dateTo = LocalDate.parse("2026-07-01"),
                    page = 1,
                    size = 1,
                ),
            )

        assertThat(page.totalElements).isEqualTo(2)
        assertThat(next.totalElements).isEqualTo(2)
        assertThat(page.items.map { it.notice.id }).containsExactly(2L)
        assertThat(next.items.map { it.notice.id }).containsExactly(1L)
    }

    @Test
    @DisplayName("관리자 행 BASE_PRICE 범위는 현재 분류 값만 포함한다")
    fun findAdminRowPage_basePriceRange_excludesNonMatchingSiblings() {
        insertNotice(id = 1L, bidNtceNo = "RANGE", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "RANGE", "00", "1" to 100L, "2" to 200L, "10" to 300L)
        insertResult(1L, 101L, "20", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))

        val minOnly = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(amountMin = 200L))
        val maxOnly = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(amountMax = 200L))
        val both = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(amountMin = 150L, amountMax = 250L))

        assertThat(minOnly.items.map { it.bidClsfcNo }).containsExactly("2", "10")
        assertThat(maxOnly.items.map { it.bidClsfcNo }).containsExactly("1", "2")
        assertThat(both.items.map { it.bidClsfcNo }).containsExactly("2")
        assertThat(minOnly.totalElements).isEqualTo(2)
        assertThat(maxOnly.totalElements).isEqualTo(2)
        assertThat(both.totalElements).isEqualTo(1)
    }

    @Test
    @DisplayName("관리자 행 BASE_PRICE 범위는 소수 기초금액을 정수 경계와 그대로 비교한다")
    fun findAdminRowPage_basePriceRange_comparesDecimalAmounts() {
        insertNotice(id = 1L, bidNtceNo = "DECIMAL", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(
            1L,
            "DECIMAL",
            "00",
            "1" to BigDecimal("99.9999"),
            "2" to BigDecimal("100.0001"),
            "3" to BigDecimal("199.9999"),
            "4" to BigDecimal("200.0001"),
        )

        val result = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(amountMin = 100L, amountMax = 200L))

        assertThat(result.items.map { it.bidClsfcNo to it.baseAmount })
            .containsExactly("2" to BigDecimal("100.0001"), "3" to BigDecimal("199.9999"))
        assertThat(result.totalElements).isEqualTo(2)
    }

    @Test
    @DisplayName("관리자 행 BASE_PRICE 0원 경계는 null sibling과 구분해 값으로 필터한다")
    fun findAdminRowPage_zeroBasePrice_isProvidedRangeValue() {
        insertNotice(id = 1L, bidNtceNo = "ZERO-AMOUNT", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "ZERO-AMOUNT", "00", "1" to 0L)
        insertResult(
            bidNoticeId = 1L,
            id = 101L,
            bidClassificationNo = "2",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
        )

        val result =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(amountMin = 0L, amountMax = 0L),
            )

        assertThat(result.items.map { it.bidClsfcNo to it.baseAmount }).containsExactly("1" to 0L.toBigDecimal())
        assertThat(result.totalElements).isEqualTo(1)
    }

    @Test
    @DisplayName("관리자 공고 금액 조건은 일치하는 공고의 모든 분류 행에 적용한다")
    fun findAdminRowPage_noticeAmountRange_appliesToAllSiblings() {
        insertNotice(
            id = 1L,
            bidNtceNo = "NOTICE-AMOUNT-1",
            bidType = BidType.GOODS,
            budgetAmount = 1_000L,
            estimatedPrice = 9_000L,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "NOTICE-AMOUNT-2",
            bidType = BidType.GOODS,
            budgetAmount = 3_000L,
            estimatedPrice = 5_000L,
        )
        insertClassificationBaseAmountsByIdentity(1L, "NOTICE-AMOUNT-1", "00", "1" to 100L, "2" to 200L, "10" to 300L)
        insertClassificationBaseAmountsByIdentity(2L, "NOTICE-AMOUNT-2", "00", "1" to 400L, "2" to 500L, "10" to 600L)

        val budget =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(
                    amountType = AdminBidNoticeAmountType.BUDGET,
                    amountMin = 2_500L,
                    amountMax = 3_500L,
                ),
            )
        val estimatedPrice =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(
                    amountType = AdminBidNoticeAmountType.ESTIMATED_PRICE,
                    amountMin = 8_500L,
                    amountMax = 9_500L,
                ),
            )

        assertThat(budget.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(2L to "1", 2L to "2", 2L to "10")
        assertThat(budget.totalElements).isEqualTo(3)
        assertThat(estimatedPrice.items.map { it.notice.id to it.bidClsfcNo })
            .containsExactly(1L to "1", 1L to "2", 1L to "10")
        assertThat(estimatedPrice.totalElements).isEqualTo(3)
    }

    @Test
    @DisplayName("관리자 행 BASE_PRICE presence는 singleton과 현재 분류 null을 구분한다")
    fun findAdminRowPage_basePricePresence_usesCurrentRowValue() {
        insertNotice(
            id = 1L,
            bidNtceNo = "CONSTRUCTION-HAS",
            bidType = BidType.CONSTRUCTION,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 321L,
        )
        insertNotice(id = 2L, bidNtceNo = "GOODS-ZERO", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "GOODS-MIXED", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(3L, "GOODS-MIXED", "00", "1" to 100L)
        insertResult(3L, 301L, "2", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))

        val hasValue =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(amountPresence = AdminBidNoticeAmountPresence.HAS_VALUE),
            )
        val missing =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(amountPresence = AdminBidNoticeAmountPresence.MISSING),
            )

        assertThat(hasValue.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(1L to null, 3L to "1")
        assertThat(missing.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(2L to null, 3L to "2")
    }

    @Test
    @DisplayName("관리자 금액 품질 조건은 값 없는 현재 분류 행만 반환한다")
    fun findAdminRowPage_baseAmountQualityFilters_excludeValuedSibling() {
        insertNotice(
            id = 1L,
            bidNtceNo = "MISSING-AMOUNT",
            noticeName = "missing amount",
            bidType = BidType.GOODS,
            budgetAmount = null,
            estimatedPrice = null,
        )
        insertClassificationBaseAmountsByIdentity(1L, "MISSING-AMOUNT", "00", "1" to 100L)
        insertResult(1L, 101L, "2", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "PUBLISHED-MISSING", noticeName = "published missing", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(2L, "PUBLISHED-MISSING", "00", "1" to 100L)
        insertResult(2L, 201L, "2", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "QUICK-MISSING", noticeName = "quick missing", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(3L, "QUICK-MISSING", "00", "1" to 100L)
        insertResult(3L, 301L, "2", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))
        jdbcTemplate.update("UPDATE bid_notice_base_amount_collection_states SET publication_status='UNCHECKED' WHERE bid_notice_id=3")

        val missingAmount =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(
                    keyword = "missing amount",
                    amountType = AdminBidNoticeAmountType.ESTIMATED_PRICE,
                    dataQualityFlags = setOf(AdminBidNoticeDataQualityFlag.MISSING_AMOUNT),
                ),
            )
        val publishedMissing =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(
                    keyword = "published missing",
                    dataQualityFlags = setOf(AdminBidNoticeDataQualityFlag.PUBLISHED_BASE_PRICE_MISSING),
                ),
            )
        val quickMissing =
            adminBidNoticeListRowQueryPort.findPage(
                adminRowPageQuery(keyword = "quick missing", quickFilters = setOf(AdminBidNoticeQuickFilter.BASE_AMOUNT_MISSING)),
            )

        assertThat(missingAmount.items.map { it.bidClsfcNo }).containsExactly("2")
        assertThat(publishedMissing.items.map { it.bidClsfcNo }).containsExactly("2")
        assertThat(quickMissing.items.map { it.bidClsfcNo }).containsExactly("2")
        assertThat(listOf(missingAmount.totalElements, publishedMissing.totalElements, quickMissing.totalElements)).containsOnly(1L)
    }

    @Test
    @DisplayName("모든 관리자 행 sort는 동일 주값에서 ID와 canonical 분류 순서를 유지한다")
    fun findAdminRowPage_allSorts_preserveIdAndCanonicalTieBreaks() {
        insertNotice(id = 1L, bidNtceNo = "SORT-1", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "SORT-2", bidType = BidType.GOODS)
        insertNotice(id = 3L, bidNtceNo = "SORT-NULL", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "SORT-1", "00", "1" to 100L, "2" to 100L, "10" to 100L)
        insertClassificationBaseAmountsByIdentity(2L, "SORT-2", "00", "1" to 100L, "2" to 100L, "10" to 100L)
        insertResult(3L, 301L, "1", status = BidNoticeResultStatus.OPENED, actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"))
        jdbcTemplate.update("UPDATE bid_notices SET updated_at=?", closeAt("2026-06-20T10:00:00+09:00"))
        val expectedValued = listOf(1L to "1", 1L to "2", 1L to "10", 2L to "1", 2L to "2", 2L to "10")

        AdminBidNoticeListSort.entries.forEach { sort ->
            val result = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(sort = sort, size = 20))
            val identities = result.items.map { it.notice.id to it.bidClsfcNo }

            if (sort == AdminBidNoticeListSort.AMOUNT_DESC) {
                assertThat(identities.take(6)).containsExactlyElementsOf(expectedValued)
                assertThat(identities.last()).isEqualTo(3L to "1")
            } else {
                assertThat(identities).containsExactlyElementsOf(expectedValued + (3L to "1"))
            }
        }
    }

    @Test
    @DisplayName("canonical 분류 정렬은 Long 범위를 넘는 번호도 숫자 의미와 최대 길이로 정렬한다")
    fun findAdminRowPage_canonicalSort_doesNotDependOnIntegerConversion() {
        insertNotice(id = 1L, bidNtceNo = "SORT-OVERFLOW", bidType = BidType.GOODS)
        val identities =
            listOf(
                "9",
                "10",
                "9223372036854775808",
                "18446744073709551616",
                "99999999999999999999999999999999999999999999999999",
            )
        identities.reversed().forEachIndexed { index, identity ->
            insertResult(
                bidNoticeId = 1L,
                id = 500L + index,
                bidClassificationNo = identity,
                status = BidNoticeResultStatus.OPENED,
                actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
            )
        }

        val result = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(size = 20))

        assertThat(result.items.map { it.bidClsfcNo }).containsExactlyElementsOf(identities)
        assertThat(result.totalElements).isEqualTo(identities.size.toLong())
    }

    @Test
    @DisplayName("soft delete된 분류 관찰은 canonical 행과 known count에서 모두 제외한다")
    fun findAdminRowPage_softDeletedObservations_doNotCreateRows() {
        insertNotice(id = 1L, bidNtceNo = "SOFT-DELETED", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "SOFT-DELETED", "00", "1" to 100L, "2" to 200L)
        insertPurchaseItemObservation(1L, "3", closeAt("2026-06-18T10:00:00+09:00"))
        insertResult(
            bidNoticeId = 1L,
            id = 401L,
            bidClassificationNo = "4",
            status = BidNoticeResultStatus.OPENED,
            actualOpenAt = closeAt("2026-07-01T11:00:00+09:00"),
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_base_amounts SET deleted_at=? WHERE bid_notice_id=1 AND bid_classification_no='2'",
            closeAt("2026-07-02T10:00:00+09:00"),
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_purchase_items SET deleted_at=? WHERE bid_notice_id=1 AND bid_clsfc_no='3'",
            closeAt("2026-07-02T10:00:00+09:00"),
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_results SET deleted_at=? WHERE bid_notice_id=1 AND bid_clsfc_no='4'",
            closeAt("2026-07-02T10:00:00+09:00"),
        )

        val result = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery())

        assertThat(result.items.map { it.bidClsfcNo }).containsExactly("1")
        assertThat(result.items.single().knownClassificationCount).isEqualTo(1)
        assertThat(result.totalElements).isEqualTo(1)
    }

    @Test
    @DisplayName("관리자 행 filter 뒤 count와 page는 같은 행 집합을 사용한다")
    fun findAdminRowPage_filteredPagination_usesSameRowSet() {
        insertNotice(id = 1L, bidNtceNo = "PAGE-1", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "PAGE-2", bidType = BidType.GOODS)
        insertClassificationBaseAmountsByIdentity(1L, "PAGE-1", "00", "1" to 100L, "2" to 200L)
        insertClassificationBaseAmountsByIdentity(2L, "PAGE-2", "00", "1" to 175L, "2" to 300L)

        val first = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 0, size = 1, amountMin = 150L, amountMax = 200L))
        val second = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 1, size = 1, amountMin = 150L, amountMax = 200L))
        val empty = adminBidNoticeListRowQueryPort.findPage(adminRowPageQuery(page = 2, size = 1, amountMin = 150L, amountMax = 200L))

        assertThat(first.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(1L to "2")
        assertThat(second.items.map { it.notice.id to it.bidClsfcNo }).containsExactly(2L to "1")
        assertThat(empty.items).isEmpty()
        assertThat(listOf(first.totalElements, second.totalElements, empty.totalElements)).containsOnly(2L)
    }

    @Test
    @DisplayName("목록 조회는 기초금액 상태 행 누락을 C006으로 거부한다")
    fun findPage_missingBaseAmountState_throwsInternalError() {
        insertNotice(id = 1L, bidNtceNo = "MISSING-STATE")
        jdbcTemplate.update("DELETE FROM bid_notice_base_amount_collection_states WHERE bid_notice_id = ?", 1L)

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
        publishParticipationRegionNoRows(2L)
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
    @DisplayName("마지막 지역 HAS publication은 최신 attempt가 실패해도 표시 콘텐츠를 보존한다")
    fun findPage_regionAttemptFailedAfterHas_preservesPublishedContent() {
        insertNotice(id = 1L, bidNtceNo = "REGION-HAS-THEN-FAIL")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS)
        insertParticipationRegion(1L, "충청남도", "MATCHED_EXACT")
        updateParticipationRegionAttempt(1L, BidNoticeEnrichmentStatus.FETCH_FAILED)

        val item = bidNoticeQueryPort.findPage(pageQuery(size = 10)).items.single()

        assertThat(item.participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(item.participationRegionDisplayName).isEqualTo("충청남도")
        assertThat(item.participationRegions.map { it.name }).containsExactly("충청남도")
    }

    @Test
    @DisplayName("마지막 지역 NO publication은 최신 attempt가 실패해도 제한 없음 콘텐츠를 보존한다")
    fun findPage_regionAttemptFailedAfterNo_preservesPublishedNoRows() {
        insertNotice(id = 1L, bidNtceNo = "REGION-NO-THEN-FAIL")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.NO_ROWS)
        publishParticipationRegionNoRows(1L)
        updateParticipationRegionAttempt(1L, BidNoticeEnrichmentStatus.FETCH_FAILED)

        val item = bidNoticeQueryPort.findPage(pageQuery(size = 10)).items.single()

        assertThat(item.participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(item.participationRegionDisplayName).isEqualTo("지역 제한 없음")
        assertThat(item.participationRegions).isEmpty()
    }

    @Test
    @DisplayName("publication 없는 raw 지역은 실패 attempt 뒤에도 공개 콘텐츠와 공개 지역 필터에 노출되지 않는다")
    fun findPage_rawRegionWithoutPublicationAfterFailure_isNotExposed() {
        insertNotice(id = 1L, bidNtceNo = "REGION-RAW-PENDING")
        val regionId = ensureRegion("44", "충청남도")
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id, region_id, raw_region_name, normalized_region_name, mapping_status, limit_sequence_no
            ) VALUES (1, ?, '충청남도', '충청남도', 'MATCHED_EXACT', 1)
            """.trimIndent(),
            regionId,
        )
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.FETCH_FAILED)

        val unfiltered = bidNoticeQueryPort.findPage(pageQuery(size = 10)).items.single()
        val filtered = bidNoticeQueryPort.findPage(pageQuery(regionCodes = setOf("44"), size = 10))

        assertThat(unfiltered.participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(unfiltered.participationRegionDisplayName).isNull()
        assertThat(unfiltered.participationRegions).isEmpty()
        assertThat(filtered.items).isEmpty()
    }

    @Test
    @DisplayName("공개·Admin 지역 콘텐츠 필터는 publication을 공유하고 Admin 상태 필터만 최신 attempt를 사용한다")
    fun findPage_publicAndAdminRegionFilters_sharePublicationButAttemptFilterUsesStatus() {
        insertNotice(id = 1L, bidNtceNo = "REGION-PUBLISHED")
        insertNotice(id = 2L, bidNtceNo = "REGION-RAW-ONLY")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS)
        insertParticipationRegion(
            bidNoticeId = 1L,
            rawRegionName = "충청남도",
            mappingStatus = "NEEDS_REVIEW",
            regionCode = "44",
        )
        updateParticipationRegionAttempt(1L, BidNoticeEnrichmentStatus.FETCH_FAILED)
        val regionId = ensureRegion("44", "충청남도")
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id, region_id, raw_region_name, normalized_region_name, mapping_status, limit_sequence_no
            ) VALUES (2, ?, '충청남도', '충청남도', 'NEEDS_REVIEW', 1)
            """.trimIndent(),
            regionId,
        )
        insertEnrichmentStatus(2L, BidNoticeEnrichmentStatus.FETCH_FAILED)

        val publicRegion = bidNoticeQueryPort.findPage(pageQuery(regionCodes = setOf("44"), size = 10))
        val adminContent =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            participationRegionKeyword = "충청남도",
                            regionMappingStatuses = setOf(BidNoticeParticipationRegionMappingStatus.NEEDS_REVIEW),
                        ),
                    size = 10,
                ),
            )
        val adminAttempt =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            participationRegionStatuses = setOf(BidNoticeEnrichmentStatus.FETCH_FAILED),
                        ),
                    size = 10,
                ),
            )

        assertThat(publicRegion.items.map { it.id }).containsExactly(1L)
        assertThat(adminContent.items.map { it.id }).containsExactly(1L)
        assertThat(adminAttempt.items.map { it.id }).containsExactly(1L, 2L)
    }

    @Test
    @DisplayName("삭제된 지역 master는 code 근거에서 제외하지만 current 원문·정규화 표시는 보존한다")
    fun findPage_deletedRegionMaster_preservesCurrentRawFallback() {
        insertNotice(id = 1L, bidNtceNo = "REG-DELETED-MASTER")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS)
        insertParticipationRegion(
            bidNoticeId = 1L,
            rawRegionName = "구 충청남도",
            normalizedRegionName = "충청남도",
            mappingStatus = "MATCHED_BY_NORMALIZATION",
            regionCode = "44",
        )
        jdbcTemplate.update("UPDATE regions SET deleted_at = ? WHERE code = '44'", closeAt("2026-07-02T12:00:00+09:00"))

        val item = bidNoticeQueryPort.findPage(pageQuery(size = 10)).items.single()
        val rawKeyword =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            participationRegionKeyword = "구 충청남도",
                        ),
                    size = 10,
                ),
            )
        val deletedMasterCode = bidNoticeQueryPort.findPage(pageQuery(regionCodes = setOf("44"), size = 10))

        assertThat(item.participationRegionDisplayName).isEqualTo("충청남도")
        assertThat(item.participationRegions.single().rawRegionName).isEqualTo("구 충청남도")
        assertThat(rawKeyword.items.map { it.id }).containsExactly(1L)
        assertThat(deletedMasterCode.items).isEmpty()
    }

    @Test
    @DisplayName("전체·결과 목록 지역 필터는 선택 지역의 상·하위와 현재 승인된 이력 지역만 포함한다")
    fun findPublicRowPage_regionFilterUsesHierarchyAndCurrentApprovedMappings() {
        ensureRegion("TEST_PARENT", "테스트도")
        ensureRegion("TEST_CHILD", "테스트시", parentCode = "TEST_PARENT")
        ensureRegion("TEST_OTHER", "다른도")
        ensureRegion("TEST_OLD_ACTIVE", "구 테스트시")
        ensureRegion("TEST_OLD_EXPIRED", "만료된 테스트시")
        ensureRegion("TEST_OLD_MANUAL", "수동 테스트시")
        (1L..7L).forEach { id -> insertNotice(id, "REGION-$id") }
        insertParticipationRegion(1L, "테스트도", "MATCHED_EXACT", regionCode = "TEST_PARENT")
        insertParticipationRegion(2L, "테스트시", "MATCHED_EXACT", regionCode = "TEST_CHILD")
        insertParticipationRegion(3L, "다른도", "MATCHED_EXACT", regionCode = "TEST_OTHER")
        publishParticipationRegionNoRows(4L)
        insertParticipationRegion(5L, "구 테스트시", "MATCHED_EXACT", regionCode = "TEST_OLD_ACTIVE")
        insertParticipationRegion(6L, "만료된 테스트시", "MATCHED_EXACT", regionCode = "TEST_OLD_EXPIRED")
        insertParticipationRegion(7L, "수동 테스트시", "MATCHED_EXACT", regionCode = "TEST_OLD_MANUAL")
        insertRegionSearchMapping("TEST_CHILD", "TEST_OLD_ACTIVE", autoApply = true)
        insertRegionSearchMapping(
            "TEST_CHILD",
            "TEST_OLD_EXPIRED",
            autoApply = true,
            validTo = LocalDate.parse("2026-06-21"),
        )
        insertRegionSearchMapping("TEST_CHILD", "TEST_OLD_MANUAL", autoApply = false)

        val childWithUnrestricted =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(regionCodes = setOf("TEST_CHILD"), regionOnly = false),
            )
        val childRestricted =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(regionCodes = setOf("TEST_CHILD"), regionOnly = true),
            )
        val parentRestricted =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(regionCodes = setOf("TEST_PARENT"), regionOnly = true),
            )
        val unknownCode =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(regionCodes = setOf("테스트시"), regionOnly = false),
            )

        assertThat(childWithUnrestricted.items.map { it.notice.id }).containsExactly(1L, 2L, 4L, 5L)
        assertThat(childRestricted.items.map { it.notice.id }).containsExactly(1L, 2L, 5L)
        assertThat(parentRestricted.items.map { it.notice.id }).containsExactly(1L, 2L)
        assertThat(unknownCode.items).isEmpty()

        // 결과 목록은 같은 조건을 다른 방식으로 읽으므로 고르는 공고가 같은지 본다.
        (1L..7L).forEach {
            insertResult(
                it,
                id = it,
                status = BidNoticeResultStatus.OPENED,
                actualOpenAt = closeAt("2026-06-21T11:00:00+09:00"),
            )
        }

        fun resultIds(
            regionCode: String,
            regionOnly: Boolean,
        ) = publicBidNoticeListRowQueryPort
            .findPage(publicRowPageQuery(view = BidNoticeListView.RESULT, regionCodes = setOf(regionCode), regionOnly = regionOnly))
            .items
            .map { it.notice.id }
        assertThat(resultIds("TEST_CHILD", regionOnly = false)).containsExactly(1L, 2L, 4L, 5L)
        assertThat(resultIds("TEST_CHILD", regionOnly = true)).containsExactly(1L, 2L, 5L)
        assertThat(resultIds("테스트시", regionOnly = false)).isEmpty()
    }

    @Test
    @DisplayName("협상계약 필터는 계약방법이 일치한 공고만 선택하고 제목의 협상계약 문구는 제외한다")
    fun findPage_negotiatedContract_matchesOnlyContractMethod() {
        insertNotice(id = 1L, bidNtceNo = "MATCH", contractMethod = ContractMethod.NEGOTIATED)
        insertNotice(id = 2L, bidNtceNo = "TITLE", noticeName = "협상계약", contractMethod = ContractMethod.GENERAL)

        val page = bidNoticeQueryPort.findPage(pageQuery(contractMethods = setOf(ContractMethod.NEGOTIATED)))

        assertThat(page.totalElements).isEqualTo(1)
        assertThat(page.items.single().bidNtceNo).isEqualTo("MATCH")
        assertThat(page.items.single().contractMethod).isEqualTo(ContractMethod.NEGOTIATED)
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
    @DisplayName("진행상태는 취소·결과·시작·마감(마감일이 없으면 개찰일) 우선순위로 계산하고 같은 조건으로 필터링한다")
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
        listOf("OPENED" to "2026-06-21T10:00:00+09:00", "OPENS-LATER" to "2026-06-23T10:00:00+09:00").forEachIndexed {
            index,
            (number, openAt),
            ->
            insertNotice(id = 6L + index, bidNtceNo = number, bidBeginDate = null, bidEndDate = null, openDate = closeAt(openAt))
        }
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
            .containsEntry("OPENED", BidNoticeProgressState.CLOSED)
            .containsEntry("OPENS-LATER", BidNoticeProgressState.OPEN)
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
        assertThat(filtered.items.map { it.bidNtceNo }).containsExactlyInAnyOrder("OPEN", "RESULT", "OPENS-LATER")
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
    @DisplayName("전체·결과 목록 업종 필터는 현재 공개된 대체 허용 업종과 업종 제한 없음만 포함한다")
    fun findPublicRowPage_industryFilterIncludesAllowedAndUnrestrictedNotUnknown() {
        insertNotice(id = 1L, bidNtceNo = "IND-ALLOWED")
        insertNotice(id = 2L, bidNtceNo = "IND-UNRESTRICTED")
        insertNotice(id = 3L, bidNtceNo = "IND-UNKNOWN")
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "5246" to "필수 업종",
            allowedIndustries = listOf("1399" to "대체 허용 업종"),
        )
        publishLicenseLimitNoRows(2L)

        val result =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(industryCodes = setOf("1399")),
            )
        (1L..3L).forEach {
            insertResult(
                it,
                id = it,
                status = BidNoticeResultStatus.OPENED,
                actualOpenAt = closeAt("2026-06-21T11:00:00+09:00"),
            )
        }
        val opened =
            publicBidNoticeListRowQueryPort.findPage(
                publicRowPageQuery(view = BidNoticeListView.RESULT, industryCodes = setOf("1399")),
            )

        assertThat(result.items.map { it.notice.id }).containsExactly(1L, 2L)
        assertThat(opened.items.map { it.notice.id }).containsExactly(1L, 2L)
    }

    @Test
    @DisplayName("업종 성공 뒤 실패 attempt는 실패 상태를 보이되 마지막 정상 업종 publication을 유지한다")
    fun findDetail_licenseFailureAfterSuccess_preservesPublishedIndustries() {
        insertNotice(id = 1L, bidNtceNo = "LICENSE-PRESERVED")
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "5246" to "마지막 정상 업종",
            allowedIndustries = emptyList(),
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_enrichment_statuses " +
                "SET status = 'FETCH_FAILED', source_payload_id = NULL, error_message = '후속 수집 실패' " +
                "WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT' AND deleted_at IS NULL",
            1L,
        )

        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))

        assertThat(detail.licenseLimitStatus).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(detail.industries).extracting<String?> { it.code }.containsExactly("5246")
        assertThat(detail.industries.single().name).isEqualTo("마지막 정상 업종")
    }

    @Test
    @DisplayName("publication 밖의 raw 정규화·legacy index 업종은 공개·Admin 내용과 필터에 노출하지 않는다")
    fun findPage_licenseRawOutsidePublication_isInvisibleToContentAndFilters() {
        insertNotice(id = 1L, bidNtceNo = "LIC-PUBLISHED-ONLY")
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "5246" to "게시된 업종",
            allowedIndustries = emptyList(),
        )
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = "9998" to "아직 게시되지 않은 원문 업종",
            allowedIndustries = emptyList(),
            publish = false,
        )
        industryIndexPort.synchronize(
            BidNoticeLicenseLimitIndustryIndexSyncCommand(
                bidNoticeIds = setOf(1L),
                synchronizedAt = closeAt("2026-07-01T12:30:00+09:00"),
            ),
        )

        val publicRawMatch = bidNoticeQueryPort.findPage(pageQuery(industryCodes = setOf("9998"), size = 10))
        val adminRawMatch =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            industryKeyword = "게시되지 않은 원문",
                        ),
                    size = 10,
                ),
            )
        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))

        assertThat(publicRawMatch.items).isEmpty()
        assertThat(adminRawMatch.items).isEmpty()
        assertThat(detail.industries).extracting<String?> { it.code }.containsExactly("5246")
    }

    @Test
    @DisplayName("업종 코드와 이름이 모두 없는 면허 요구조건은 목록과 상세의 최종 업종에서 제외한다")
    fun findPage_licenseRequirementWithoutIndustryMeaning_ignoresEmptyCandidate() {
        insertNotice(id = 1L, bidNtceNo = "LICENSE-INDUSTRIES")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.LICENSE_LIMIT)
        insertLicenseLimitNormalization(
            bidNoticeId = 1L,
            requiredIndustry = null,
            allowedIndustries = emptyList(),
        )

        val page = bidNoticeQueryPort.findPage(pageQuery(size = 10))
        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))

        assertThat(page.items.single().industries).isEmpty()
        assertThat(detail.industries).isEmpty()
    }

    @Test
    @DisplayName("파싱값 없이 원문 이름만 있는 직접 허용 업종은 목록과 상세의 최종 업종에 보존한다")
    fun findPage_allowedIndustryWithRawNameOnly_preservesNoticeSourceCandidate() {
        insertNotice(id = 1L, bidNtceNo = "LICENSE-INDUSTRIES")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.LICENSE_LIMIT)
        val requirementId =
            insertLicenseLimitNormalization(
                bidNoticeId = 1L,
                requiredIndustry = null,
                allowedIndustries = listOf("1399" to "임시 파싱 이름"),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_allowed_industries
            SET raw_industry_name = '원문 허용 업종',
                parsed_industry_name = NULL,
                parsed_industry_code = NULL
            WHERE requirement_id = ?
            """.trimIndent(),
            requirementId,
        )
        republishLicenseCurrentForRequirement(requirementId)

        val pageIndustry =
            bidNoticeQueryPort
                .findPage(pageQuery(size = 10))
                .items
                .single()
                .industries
                .single()
        val detailIndustry = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L))).industries.single()

        assertThat(pageIndustry.code).isNull()
        assertThat(pageIndustry.name).isEqualTo("원문 허용 업종")
        assertThat(pageIndustry.referenceStatus).isEqualTo(BidNoticeIndustryReferenceStatus.UNMAPPED)
        assertThat(pageIndustry.sources).containsExactly(BidNoticeIndustrySource.NOTICE_API)
        assertThat(detailIndustry).isEqualTo(pageIndustry)
    }

    @Test
    @DisplayName("목록·상세는 직접 원천과 snapshot을 결정적으로 정렬하고 첫 업종을 대표 업종으로 사용한다")
    fun findPage_inclusionSnapshots_mergesSourcesAndSupportsPublicAndAdminFilters() {
        insertNotice(id = 1L, bidNtceNo = "LICENSE-INDUSTRIES")
        insertEnrichmentStatus(1L, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.LICENSE_LIMIT)
        val requirementId =
            insertLicenseLimitNormalization(
                bidNoticeId = 1L,
                requiredIndustry = "5246" to "식품판매업",
                allowedIndustries = listOf("1399" to "식품제조·가공업 직접 원천"),
            )
        insertInclusionSnapshots(
            requirementId = requirementId,
            snapshots =
                listOf(
                    SnapshotFixture("5211", "식품소분업", active = false),
                    SnapshotFixture("1399", "식품제조·가공업 마스터", active = true),
                    SnapshotFixture("4013", "축산물판매업", active = false),
                ),
        )
        industryIndexPort.synchronize(
            BidNoticeLicenseLimitIndustryIndexSyncCommand(
                bidNoticeIds = setOf(1L),
                synchronizedAt = closeAt("2026-07-01T12:30:00+09:00"),
            ),
        )

        val publicByLegacyCode = bidNoticeQueryPort.findPage(pageQuery(industryCodes = setOf("4013"), size = 10))
        val adminByLegacyName =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            industryKeyword = "식품소분업",
                        ),
                    size = 10,
                ),
            )
        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))
        val firstPublicList = bidNoticeQueryUseCase.getBidNotices(BidNoticeListQuery(size = 10))
        val secondPublicList = bidNoticeQueryUseCase.getBidNotices(BidNoticeListQuery(size = 10))
        val firstRepresentative = firstPublicList.items.single().representativeIndustry
        val secondRepresentative = secondPublicList.items.single().representativeIndustry

        assertThat(publicByLegacyCode.items).extracting<String> { it.bidNtceNo }.containsExactly("LICENSE-INDUSTRIES")
        assertThat(adminByLegacyName.items).extracting<String> { it.bidNtceNo }.containsExactly("LICENSE-INDUSTRIES")
        assertThat(detail.industries).extracting<String?> { it.code }.containsExactly("5246", "1399", "5211", "4013")
        assertThat(firstRepresentative?.code).isEqualTo("5246")
        assertThat(secondRepresentative).isEqualTo(firstRepresentative)
        assertThat(firstPublicList.items.single().industryCount).isEqualTo(4)

        val activeDuplicate = detail.industries.single { it.code == "1399" }
        assertThat(activeDuplicate.name).isEqualTo("식품제조·가공업 마스터")
        assertThat(activeDuplicate.mappedToMaster).isTrue()
        assertThat(activeDuplicate.referenceStatus).isEqualTo(BidNoticeIndustryReferenceStatus.ACTIVE)
        assertThat(activeDuplicate.sources)
            .containsExactly(BidNoticeIndustrySource.NOTICE_API, BidNoticeIndustrySource.INDUSTRY_MASTER)

        listOf("4013", "5211").forEach { code ->
            val legacy = detail.industries.single { it.code == code }
            assertThat(legacy.mappedToMaster).isFalse()
            assertThat(legacy.referenceStatus).isEqualTo(BidNoticeIndustryReferenceStatus.LEGACY_COMPATIBLE)
            assertThat(legacy.sources).containsExactly(BidNoticeIndustrySource.INDUSTRY_MASTER)
        }
        assertThat(activeLicenseLimitIndexCodes(1L)).containsExactly("1399")

        jdbcTemplate.update("UPDATE industries SET is_active = FALSE, deleted_at = CURRENT_TIMESTAMP WHERE code = '1399'")
        val afterMasterDeletion = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))
        val filteredAfterMasterDeletion = bidNoticeQueryPort.findPage(pageQuery(industryCodes = setOf("1399"), size = 10))

        assertThat(afterMasterDeletion.industries.single { it.code == "1399" }.name)
            .isEqualTo("식품제조·가공업 마스터")
        assertThat(filteredAfterMasterDeletion.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("LICENSE-INDUSTRIES")
    }

    @Test
    @DisplayName("관리자 목록은 서로 다른 필터 그룹을 모두 만족하는 공고만 반환한다")
    fun findPage_adminFilterGroups_combinesWithAnd() {
        insertNotice(
            id = 1L,
            bidNtceNo = "MATCH",
            bidBeginDate = closeAt("2026-06-21T10:00:00+09:00"),
            bidEndDate = closeAt("2026-06-23T10:00:00+09:00"),
            isLocalRestricted = true,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 50_000_000L,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "MISS-FLAG",
            bidBeginDate = closeAt("2026-06-21T10:00:00+09:00"),
            bidEndDate = closeAt("2026-06-23T10:00:00+09:00"),
            isLocalRestricted = false,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 50_000_000L,
        )
        insertNotice(
            id = 3L,
            bidNtceNo = "MISS-AMOUNT",
            bidBeginDate = closeAt("2026-06-21T10:00:00+09:00"),
            bidEndDate = closeAt("2026-06-23T10:00:00+09:00"),
            isLocalRestricted = true,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 100_000_000L,
        )

        val adminQuery =
            AdminBidNoticeListQuery(
                publicQuery = BidNoticeListQuery(),
                scheduleStatus = AdminBidNoticeScheduleStatus.OPEN,
                eligibilityFlags = setOf(AdminBidNoticeEligibilityFlag.LOCAL_RESTRICTED),
                amountType = AdminBidNoticeAmountType.BASE_PRICE,
                amountMin = 40_000_000L,
                amountMax = 60_000_000L,
            )

        val result = bidNoticeQueryPort.findPage(pageQuery(adminQuery = adminQuery, size = 10))

        assertThat(result.totalElements).isEqualTo(1)
        assertThat(result.items.single().bidNtceNo).isEqualTo("MATCH")
    }

    @Test
    @DisplayName("관리자 목록은 상태 행이 없는 보강 데이터를 UNKNOWN으로 조회한다")
    fun findPage_adminUnknownEnrichment_includesMissingStatusRow() {
        insertNotice(id = 1L, bidNtceNo = "MISSING-STATUS")
        insertNotice(id = 2L, bidNtceNo = "FAILED-STATUS")
        insertEnrichmentStatus(2L, BidNoticeEnrichmentStatus.FETCH_FAILED)

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            participationRegionStatuses = setOf(BidNoticeEnrichmentStatus.UNKNOWN),
                        ),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("MISSING-STATUS")
    }

    @Test
    @DisplayName("보강 미완료 빠른 필터는 면허제한 미수집과 실패 공고를 포함한다")
    fun findPage_enrichmentIncomplete_includesLicenseLimitIncompleteStatuses() {
        insertNotice(
            id = 1L,
            bidNtceNo = "LICENSE-MISSING",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            isApplicable = true,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "LICENSE-FAILED",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            isApplicable = true,
        )
        insertNotice(
            id = 3L,
            bidNtceNo = "COMPLETE",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            isApplicable = true,
        )
        listOf(1L, 2L).forEach {
            insertEnrichmentStatus(it, BidNoticeEnrichmentStatus.HAS_ROWS)
        }
        insertEnrichmentStatus(2L, BidNoticeEnrichmentStatus.FETCH_FAILED, BidNoticeEnrichmentType.LICENSE_LIMIT)
        val completeRunId = insertLatestCollectionRun(3L, "COMPLETE", "COMPLETED")
        listOf("PARTICIPATION_REGION", "LICENSE_LIMIT").forEach { operation ->
            jdbcTemplate.update(
                "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, ?, 'COMPLETED')",
                completeRunId,
                operation,
            )
        }
        insertEnrichmentStatus(3L, BidNoticeEnrichmentStatus.HAS_ROWS, collectionRunId = completeRunId)
        insertEnrichmentStatus(
            3L,
            BidNoticeEnrichmentStatus.HAS_ROWS,
            BidNoticeEnrichmentType.LICENSE_LIMIT,
            completeRunId,
        )

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            quickFilters = setOf(AdminBidNoticeQuickFilter.ENRICHMENT_INCOMPLETE),
                        ),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("LICENSE-MISSING", "LICENSE-FAILED")
    }

    @Test
    @DisplayName("수집 실패 빠른 필터는 최신 Collection Run이 최종 실패한 공고를 포함한다")
    fun findPage_collectionFailed_includesLatestFailedCollectionRun() {
        insertNotice(id = 1L, bidNtceNo = "RUN-FAILED")
        insertNotice(id = 2L, bidNtceNo = "RUN-PARTIALLY-FAILED")
        insertNotice(id = 3L, bidNtceNo = "RUN-COMPLETED")
        insertLatestCollectionRun(1L, "RUN-FAILED", "FAILED")
        insertLatestCollectionRun(2L, "RUN-PARTIALLY-FAILED", "PARTIALLY_FAILED")
        insertLatestCollectionRun(3L, "RUN-COMPLETED", "COMPLETED")

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            quickFilters = setOf(AdminBidNoticeQuickFilter.COLLECTION_FAILED),
                        ),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactlyInAnyOrder("RUN-FAILED", "RUN-PARTIALLY-FAILED")
    }

    @Test
    @DisplayName("수집 실패 빠른 필터는 active 기초금액 실패만 포함하고 삭제된 원문과 A값 Job은 제외한다")
    fun findPage_collectionFailed_excludesSoftDeletedBaseAndAValueSources() {
        insertNotice(
            id = 1L,
            bidNtceNo = "ACTIVE-BASE-FAILURE",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "DELETED-BASE-PAYLOAD",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
        )
        insertNotice(
            id = 3L,
            bidNtceNo = "DELETED-A-VALUE-JOB",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
        )
        val activePayloadId = baseAmountPayloadId(1L)
        val deletedPayloadId = baseAmountPayloadId(2L)
        val deletedJobPayloadId = baseAmountPayloadId(3L)
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs " +
                "SET status = 'FAILED', succeeded_item_count = 0, failed_item_count = 1 " +
                "WHERE id IN (SELECT processing_job_id FROM bid_notice_base_amount_source_payloads WHERE id IN (?, ?, ?))",
            activePayloadId,
            deletedPayloadId,
            deletedJobPayloadId,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_base_amount_source_payloads SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
            deletedPayloadId,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_a_values SET last_source_payload_id = ? WHERE bid_notice_id = 3",
            deletedJobPayloadId,
        )
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = CURRENT_TIMESTAMP " +
                "WHERE id = (SELECT processing_job_id FROM bid_notice_base_amount_source_payloads WHERE id = ?)",
            deletedJobPayloadId,
        )

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            quickFilters = setOf(AdminBidNoticeQuickFilter.COLLECTION_FAILED),
                        ),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("ACTIVE-BASE-FAILURE")
    }

    @Test
    @DisplayName("관리자 품질 빠른 필터는 각 기능의 최신 source Job 상태를 projector와 동일하게 분류한다")
    fun findPage_qualityQuickFilters_matchLatestFeatureSourceJobStatuses() {
        val failedNoticeIds =
            listOf(
                insertHealthyQualityNotice(11L, "BASE-FAILED", BidType.CONSTRUCTION),
                insertHealthyQualityNotice(12L, "A-VALUE-FAILED", BidType.CONSTRUCTION),
                insertHealthyQualityNotice(13L, "PURCHASE-FAILED", BidType.GOODS),
                insertHealthyQualityNotice(14L, "RESULT-FAILED", BidType.CONSTRUCTION),
            )
        val partialNoticeIds =
            listOf(
                insertHealthyQualityNotice(21L, "BASE-PARTIAL", BidType.CONSTRUCTION),
                insertHealthyQualityNotice(22L, "A-VALUE-PARTIAL", BidType.CONSTRUCTION),
                insertHealthyQualityNotice(23L, "PURCHASE-PARTIAL", BidType.GOODS),
                insertHealthyQualityNotice(24L, "RESULT-PARTIAL", BidType.CONSTRUCTION),
            )
        attachBaseAmountSourceJob(11L, "FAILED", forAValue = false)
        attachBaseAmountSourceJob(12L, "FAILED", forAValue = true)
        attachPurchaseItemSourceJob(13L, "FAILED")
        attachBidResultSourceJob(14L, "FAILED")
        attachBaseAmountSourceJob(21L, "PARTIALLY_PROCESSED", forAValue = false)
        attachBaseAmountSourceJob(22L, "PARTIALLY_PROCESSED", forAValue = true)
        attachPurchaseItemSourceJob(23L, "PARTIALLY_PROCESSED")
        attachBidResultSourceJob(24L, "PARTIALLY_PROCESSED")

        val collectionFailed = findNoticeIds(AdminBidNoticeQuickFilter.COLLECTION_FAILED)
        val actionRequired = findNoticeIds(AdminBidNoticeQuickFilter.ACTION_REQUIRED)
        val dataAnomaly = findNoticeIds(AdminBidNoticeQuickFilter.DATA_ANOMALY)

        assertThat(collectionFailed).containsExactlyInAnyOrderElementsOf(failedNoticeIds)
        assertThat(actionRequired).containsExactlyInAnyOrderElementsOf(partialNoticeIds)
        assertThat(dataAnomaly).containsExactlyInAnyOrderElementsOf(failedNoticeIds + partialNoticeIds)
    }

    @Test
    @DisplayName("구매품목과 개찰결과 빠른 필터는 같은 target의 최신 active source Job만 사용한다")
    fun findPage_qualityQuickFilters_useLatestActivePurchaseAndResultSourceJobs() {
        val purchaseNoticeId = insertHealthyQualityNotice(31L, "PURCHASE-LATEST", BidType.GOODS)
        val resultNoticeId = insertHealthyQualityNotice(32L, "RESULT-LATEST", BidType.CONSTRUCTION)
        val purchaseTarget = attachPurchaseItemSourceJob(purchaseNoticeId, "FAILED")
        val resultTarget = attachBidResultSourceJob(resultNoticeId, "FAILED")
        appendPurchaseItemSourceJob(purchaseNoticeId, purchaseTarget, "PROCESSED")
        appendBidResultSourceJob(resultNoticeId, resultTarget, "PROCESSED")

        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.COLLECTION_FAILED))
            .doesNotContain(purchaseNoticeId, resultNoticeId)
        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.ACTION_REQUIRED))
            .doesNotContain(purchaseNoticeId, resultNoticeId)
        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.DATA_ANOMALY))
            .doesNotContain(purchaseNoticeId, resultNoticeId)
    }

    @Test
    @DisplayName("구매품목과 개찰결과 빠른 필터는 soft-delete된 최신 source Job 후보를 제외한다")
    fun findPage_qualityQuickFilters_excludeSoftDeletedPurchaseAndResultSourceJobs() {
        val purchaseNoticeId = insertHealthyQualityNotice(33L, "PURCHASE-DELETED", BidType.GOODS)
        val resultNoticeId = insertHealthyQualityNotice(34L, "RESULT-DELETED", BidType.CONSTRUCTION)
        val purchaseTarget = attachPurchaseItemSourceJob(purchaseNoticeId, "PROCESSED")
        val resultTarget = attachBidResultSourceJob(resultNoticeId, "PROCESSED")
        appendPurchaseItemSourceJob(purchaseNoticeId, purchaseTarget, "FAILED", deletePayload = true)
        appendBidResultSourceJob(resultNoticeId, resultTarget, "FAILED", deleteJob = true)

        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.COLLECTION_FAILED))
            .doesNotContain(purchaseNoticeId, resultNoticeId)
        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.DATA_ANOMALY))
            .doesNotContain(purchaseNoticeId, resultNoticeId)
    }

    @Test
    @DisplayName("구매품목 FETCH_FAILED와 개찰결과 EXTERNAL_FAILED는 source Job 성공과 무관하게 실패로 유지한다")
    fun findPage_qualityQuickFilters_preserveSectionAndExternalFailures() {
        val purchaseNoticeId = insertHealthyQualityNotice(35L, "PURCHASE-FETCH-FAIL", BidType.GOODS)
        val resultNoticeId = insertHealthyQualityNotice(36L, "RESULT-EXTERNAL-FAIL", BidType.CONSTRUCTION)
        attachPurchaseItemSourceJob(purchaseNoticeId, "PROCESSED")
        val resultTarget = attachBidResultSourceJob(resultNoticeId, "PROCESSED")
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_section_states
            SET status = 'FETCH_FAILED', error_code = 'HTTP_500', error_message = 'external failure'
            WHERE bid_notice_id = ?
            """.trimIndent(),
            purchaseNoticeId,
        )
        markBidResultTargetExternalFailed(resultTarget.targetId)

        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.COLLECTION_FAILED))
            .contains(purchaseNoticeId, resultNoticeId)
        assertThat(findNoticeIds(AdminBidNoticeQuickFilter.DATA_ANOMALY))
            .contains(purchaseNoticeId, resultNoticeId)
    }

    @Test
    @DisplayName("관리자 금액 정렬은 선택한 금액 유형과 ID로 안정 정렬한다")
    fun findPage_adminAmountSort_usesSelectedAmountAndStableId() {
        insertNotice(
            id = 3L,
            bidNtceNo = "LOW",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
        )
        insertNotice(
            id = 2L,
            bidNtceNo = "HIGH-SECOND",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 20_000L,
        )
        insertNotice(
            id = 1L,
            bidNtceNo = "HIGH-FIRST",
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 20_000L,
        )

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            amountType = AdminBidNoticeAmountType.BASE_PRICE,
                            sort = AdminBidNoticeListSort.AMOUNT_DESC,
                        ),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("HIGH-FIRST", "HIGH-SECOND", "LOW")
    }

    @Test
    @DisplayName("관리자 BASE_PRICE는 분류 값 중 하나라도 범위에 들면 매칭하고 공고 pagination을 유지한다")
    fun findPage_adminClassificationAmounts_matchAnyValueWithoutRowMultiplication() {
        insertNotice(id = 1L, bidNtceNo = "MULTI", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "SINGLE", bidType = BidType.SERVICE)
        insertNotice(id = 3L, bidNtceNo = "MISSING", bidType = BidType.GOODS)
        insertClassificationBaseAmounts(1L, "MULTI", "00", 100L, 1_000L)
        insertClassificationBaseAmounts(2L, "SINGLE", "00", 500L)

        val ranged =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            amountType = AdminBidNoticeAmountType.BASE_PRICE,
                            amountMin = 900L,
                            amountMax = 1_100L,
                        ),
                    size = 10,
                ),
            )
        val firstPage =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            amountType = AdminBidNoticeAmountType.BASE_PRICE,
                            sort = AdminBidNoticeListSort.AMOUNT_DESC,
                        ),
                    page = 0,
                    size = 2,
                ),
            )
        val secondPage =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            amountType = AdminBidNoticeAmountType.BASE_PRICE,
                            sort = AdminBidNoticeListSort.AMOUNT_DESC,
                        ),
                    page = 1,
                    size = 2,
                ),
            )

        assertThat(ranged.items.map { it.bidNtceNo }).containsExactly("MULTI")
        assertThat(ranged.totalElements).isEqualTo(1)
        assertThat(ranged.items.single().basePrice).isNull()
        assertThat(ranged.items.single().baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.PUBLISHED)
        assertThat(firstPage.totalElements).isEqualTo(3)
        assertThat(firstPage.items.map { it.bidNtceNo }).containsExactly("MULTI", "SINGLE")
        assertThat(secondPage.totalElements).isEqualTo(3)
        assertThat(secondPage.items.map { it.bidNtceNo }).containsExactly("MISSING")
    }

    @Test
    @DisplayName("관리자 batch summary는 다중 분류 count와 범위를 대표값 없이 반환한다")
    fun baseAmountSummary_classificationValues_returnsCountsRangeAndCatalogAvailability() {
        insertNotice(id = 1L, bidNtceNo = "SUMMARY-MULTI", bidType = BidType.GOODS)
        insertNotice(id = 2L, bidNtceNo = "SUMMARY-EMPTY", bidType = BidType.SERVICE)
        insertClassificationBaseAmounts(1L, "SUMMARY-MULTI", "00", 100L, 1_000L)

        val summaries = baseAmountSummaryPort.findByBidNoticeIds(setOf(1L, 2L))
        val multi = requireNotNull(summaries[1L])
        val empty = requireNotNull(summaries[2L])

        assertThat(multi.knownClassificationCount).isEqualTo(2)
        assertThat(multi.providedValueCount).isEqualTo(2)
        assertThat(multi.minBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(multi.maxBaseAmount).isEqualTo(1_000L.toBigDecimal())
        assertThat(multi.lastCompleteSnapshotAt).isNotNull()
        assertThat(empty.knownClassificationCount).isZero()
        assertThat(empty.providedValueCount).isZero()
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
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 80_900_909L,
            pureConstructionCost = 10_355_375L,
            isLocalRestricted = true,
            isIndustryRestricted = true,
            isSiteExplanationRequired = true,
            regionalMandatoryRule = "APPLICABLE",
            isPqRequired = true,
            performanceCompetition = true,
            mutualMarketEntryAllowed = true,
            isDetailedBid = true,
            bidMethod = "전자입찰",
            jointSupplyMethodName = "공동이행",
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
        assertThat(detail.amountMetadata.budgetAmount?.longValue()).isEqualTo(83_100_000L)
        assertThat(detail.amountMetadata.estimatedPrice?.longValue()).isEqualTo(80_900_909L)
        assertThat(detail.basePrice).isEqualTo(80_900_909L.toBigDecimal())
        assertThat(detail.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(detail.successfulBidMethod).isEqualTo("적격심사")
        assertThat(detail.lowerBoundRate).isEqualByComparingTo("87.745")
        assertThat(detail.baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.PUBLISHED)
        assertThat(detail.aValueAcquisitionStatus).isEqualTo(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED)
        assertThat(detail.pureConstructionCost?.longValue()).isEqualTo(10_355_375L)
        assertThat(detail.isLocalRestricted).isTrue()
        assertThat(detail.isIndustryRestricted).isTrue()
        assertThat(detail.isSiteExplanationRequired).isTrue()
        assertThat(detail.isPqRequired).isTrue()
        assertThat(detail.eligibilityMetadata.performanceCompetition).isTrue()
        assertThat(detail.eligibilityMetadata.mutualMarketEntryAllowed).isTrue()
        assertThat(detail.isDetailedBid).isTrue()
        assertThat(detail.bidMethod).isEqualTo("전자입찰")
        assertThat(detail.jointSupplyMetadata.methodName).isEqualTo("공동이행")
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
    fun findDetail_sourceDatesUseOnlyActiveLinkedListPayloads() {
        insertNotice(id = 1L, bidNtceNo = "DETAIL-SOURCE")
        insertNotice(id = 2L, bidNtceNo = "DETAIL-OTHER")
        jdbcTemplate.update("UPDATE bid_notices SET source_version_at = ? WHERE id = 1", closeAt("2026-07-01T01:00:00Z"))
        assertThat(requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L))).noticeLastFetchedAt).isNull()
        val first = insertLatestCollectionRun(1L, "DETAIL-FIRST", "COMPLETED")
        val second = insertLatestCollectionRun(1L, "DETAIL-SECOND", "COMPLETED")
        val deleted = insertLatestCollectionRun(1L, "DETAIL-DELETED", "COMPLETED")
        val other = insertLatestCollectionRun(2L, "DETAIL-OTHER", "COMPLETED")
        listOf(
            first to "2026-07-02T01:00:00Z",
            second to "2026-07-03T01:00:00Z",
            deleted to "2026-07-04T01:00:00Z",
            other to "2026-07-05T01:00:00Z",
        ).forEach { (run, time) ->
            jdbcTemplate.update("UPDATE bid_notice_source_payloads SET fetched_at = ? WHERE collection_run_id = ?", closeAt(time), run)
        }
        jdbcTemplate.update("UPDATE nara_collection_run_notices SET deleted_at = CURRENT_TIMESTAMP WHERE collection_run_id = ?", deleted)
        val detail = requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L)))
        assertThat(detail.noticeSourceVersionAt?.toInstant()).isEqualTo(closeAt("2026-07-01T01:00:00Z").toInstant())
        assertThat(detail.noticeLastFetchedAt?.toInstant()).isEqualTo(closeAt("2026-07-03T01:00:00Z").toInstant())
        jdbcTemplate.update("UPDATE bid_notice_source_payloads SET deleted_at = CURRENT_TIMESTAMP WHERE collection_run_id = ?", second)
        assertThat(requireNotNull(bidNoticeQueryPort.findDetail(BidNoticeDetailQuery(1L))).noticeLastFetchedAt?.toInstant())
            .isEqualTo(closeAt("2026-07-02T01:00:00Z").toInstant())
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
            jointSupplyMethodName = null,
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
        assertThat(detail.amountMetadata.budgetAmount).isNull()
        assertThat(detail.amountMetadata.estimatedPrice).isNull()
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
        assertThat(detail.isPqRequired).isFalse()
        assertThat(detail.eligibilityMetadata.performanceCompetition).isNull()
        assertThat(detail.eligibilityMetadata.mutualMarketEntryAllowed).isNull()
        assertThat(detail.isDetailedBid).isFalse()
        assertThat(detail.bidMethod).isNull()
        assertThat(detail.jointSupplyMetadata.methodName).isNull()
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
        adminQuery: AdminBidNoticeListQuery? = null,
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
            adminQuery = adminQuery,
        )

    private fun adminRowPageQuery(
        page: Int = 0,
        size: Int = 20,
        keyword: String? = null,
        amountType: AdminBidNoticeAmountType = AdminBidNoticeAmountType.BASE_PRICE,
        amountMin: Long? = null,
        amountMax: Long? = null,
        amountPresence: AdminBidNoticeAmountPresence? = null,
        dataQualityFlags: Set<AdminBidNoticeDataQualityFlag> = emptySet(),
        quickFilters: Set<AdminBidNoticeQuickFilter> = emptySet(),
        sort: AdminBidNoticeListSort = AdminBidNoticeListSort.BID_CLOSE_ASC,
    ): AdminBidNoticeListRowPageQuery =
        AdminBidNoticeListRowPageQuery(
            noticeQuery = pageQuery(keyword = keyword, page = page, size = size),
            adminQuery =
                AdminBidNoticeListQuery(
                    publicQuery = BidNoticeListQuery(keyword = keyword, page = page, size = size),
                    amountType = amountType,
                    amountMin = amountMin,
                    amountMax = amountMax,
                    amountPresence = amountPresence,
                    dataQualityFlags = dataQualityFlags,
                    quickFilters = quickFilters,
                    sort = sort,
                ),
        )

    @Test
    @DisplayName("공사 최신순은 공개된 공고만 게시일과 ID 내림차순으로 나누고 게시일이 없으면 마지막에 둔다")
    fun findPublicRowPage_constructionOrdersPublishedNoticesBeforePagination() {
        val latest = closeAt("2026-06-21T09:00:00+09:00")
        insertNotice(1L, "NO-DATE")
        insertNotice(2L, "FIRST", noticePublishedAt = latest.minusDays(1))
        insertNotice(3L, "TIED-A", noticePublishedAt = latest)
        insertNotice(4L, "TIED-B", noticePublishedAt = latest)
        insertNotice(5L, "HIDDEN", noticePublishedAt = latest.plusHours(1), userPublished = false)
        insertNotice(6L, "GOODS", bidType = BidType.GOODS, noticePublishedAt = latest.plusHours(1))
        val query = publicRowPageQuery(bidTypes = setOf(BidType.CONSTRUCTION), size = 2)
        val latestQuery = query.noticeQuery.copy(sort = BidNoticeListSort.NOTICE_PUBLISHED_DESC)
        val first = publicBidNoticeListRowQueryPort.findPage(query.copy(noticeQuery = latestQuery))
        val second = publicBidNoticeListRowQueryPort.findPage(query.copy(noticeQuery = latestQuery.copy(page = 1)))
        val mixed = publicBidNoticeListRowQueryPort.findPage(query.copy(noticeQuery = latestQuery.copy(bidTypes = emptySet())))
        val closing = publicBidNoticeListRowQueryPort.findPage(query)

        assertThat(first.totalElements).isEqualTo(4)
        assertThat(first.items.map { it.notice.id }).containsExactly(4L, 3L)
        assertThat(second.items.map { it.notice.id }).containsExactly(2L, 1L)
        assertThat(mixed.items.map { it.notice.id }).containsExactly(6L, 4L)
        assertThat(closing.items.map { it.notice.id }).containsExactly(1L, 2L)
    }

    @Test
    @DisplayName("공사 목록에서 지역·업종·기초금액을 함께 적용하고 0원과 미수집을 구분한 뒤 페이지를 나눈다")
    fun findPublicRowPage_constructionFiltersBeforePagination() {
        ensureRegion("TEST_CHILD", "테스트시")
        insertNotice(1L, "MISSING")
        for (id in 2L..5L) {
            insertNotice(
                id,
                "PRICE-$id",
                baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
                baseAmount = if (id == 2L) 100L else 0L,
            )
        }
        for (id in 1L..5L) {
            if (id != 3L) insertParticipationRegion(id, "테스트시", "MATCHED_EXACT", regionCode = "TEST_CHILD")
            if (id != 4L) publishLicenseLimitNoRows(id)
        }
        val query =
            publicRowPageQuery(
                size = 1,
                bidTypes = setOf(BidType.CONSTRUCTION),
                amountType = PersonalBidNoticeAmountType.BASE_PRICE,
                amountMin = 0L,
                amountMax = 0L,
                regionCodes = setOf("TEST_CHILD"),
                regionOnly = true,
                industryCodes = setOf("1399"),
            )
        val result = publicBidNoticeListRowQueryPort.findPage(query)
        assertThat(result.totalElements).isEqualTo(1)
        val item = result.items.single()
        assertThat(item.notice.id).isEqualTo(5L)
        assertThat(item.baseAmount).isZero()
        assertThat(item.knownClassificationCount).isZero()
        assertThat(item.bidClsfcNo).isNull()
    }

    private fun publicRowPageQuery(
        view: BidNoticeListView = BidNoticeListView.ALL,
        keyword: String? = null,
        page: Int = 0,
        size: Int = 20,
        bidTypes: Set<BidType> = emptySet(),
        regionCodes: Set<String> = emptySet(),
        industryCodes: Set<String> = emptySet(),
        contractMethods: Set<ContractMethod> = emptySet(),
        dateType: PersonalBidNoticeDateType? = null,
        dateFrom: LocalDate? = null,
        dateTo: LocalDate? = null,
        amountType: PersonalBidNoticeAmountType? = null,
        amountMin: Long? = null,
        amountMax: Long? = null,
        regionOnly: Boolean = false,
        jointContract: PersonalBidNoticeJointContract = PersonalBidNoticeJointContract.ALL,
        requestedAt: OffsetDateTime = closeAt("2026-06-22T09:00:00+09:00"),
    ): PublicBidNoticeListRowPageQuery =
        PublicBidNoticeListRowPageQuery(
            noticeQuery =
                pageQuery(
                    keyword = keyword,
                    bidTypes = bidTypes,
                    regionCodes = regionCodes,
                    industryCodes = industryCodes,
                    contractMethods = contractMethods,
                    page = page,
                    size = size,
                    requestedAt = requestedAt,
                ),
            view = view,
            dateType = dateType,
            dateFrom = dateFrom,
            dateTo = dateTo,
            amountType = amountType,
            amountMin = amountMin,
            amountMax = amountMax,
            regionOnly = regionOnly,
            jointContract = jointContract,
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
        baseAmount: Long? = null,
        aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
        isApplicable: Boolean? = null,
        pureConstructionCost: Long? = null,
        isLocalRestricted: Boolean = false,
        isIndustryRestricted: Boolean = false,
        isSiteExplanationRequired: Boolean = false,
        regionalMandatoryRule: String? = null,
        isPqRequired: Boolean = false,
        performanceCompetition: Boolean? = null,
        mutualMarketEntryAllowed: Boolean? = null,
        isDetailedBid: Boolean = false,
        bidMethod: String? = null,
        jointSupplyMethodCode: String? = null,
        jointSupplyMethodName: String? = null,
        noticeUrl: String? = null,
        deleted: Boolean = false,
        userPublished: Boolean = !deleted,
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
                regional_mandatory_joint_contract_rule,
                is_pq_required,
                performance_competition,
                mutual_market_entry_allowed,
                is_detailed_bid,
                bid_method,
                joint_supply_method_code,
                joint_supply_method_name,
                notice_url,
                deleted_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
            regionalMandatoryRule,
            isPqRequired,
            performanceCompetition,
            mutualMarketEntryAllowed,
            isDetailedBid,
            bidMethod,
            jointSupplyMethodCode,
            jointSupplyMethodName,
            noticeUrl,
            if (deleted) closeAt("2026-07-01T12:00:00+09:00") else null,
        )
        if (userPublished) {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, ?)",
                id,
                closeAt("2026-06-20T10:00:00+09:00"),
            )
        }
        val baseAmountSourcePayloadId =
            if (baseAmountPublicationStatus == BidNoticeBaseAmountPublicationStatus.PUBLISHED) {
                insertBaseAmountSourcePayload(id, bidNtceNo, bidNtceOrd)
            } else {
                null
            }
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status)
            VALUES (?, ?)
            """.trimIndent(),
            id,
            baseAmountPublicationStatus.name,
        )
        if (baseAmountSourcePayloadId != null) {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amounts (
                    bid_notice_id,
                    scope,
                    base_amount,
                    pure_construction_cost,
                    source_input_at,
                    source_payload_id
                ) VALUES (?, 'NOTICE', ?, ?, ?, ?)
                """.trimIndent(),
                id,
                requireNotNull(baseAmount),
                pureConstructionCost,
                closeAt("2026-06-20T10:00:00+09:00"),
                baseAmountSourcePayloadId,
            )
        }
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

    private fun insertBaseAmountSourcePayload(
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Long {
        val requestKey = "query-published-$bidNoticeId-${UUID.randomUUID()}"
        val businessType =
            requireNotNull(
                jdbcTemplate.queryForObject("SELECT bid_type FROM bid_notices WHERE id = ?", String::class.java, bidNoticeId),
            )
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status, started_at
                    ) VALUES (?, 'MANUAL_REPAIR', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            runId,
        )
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation,
                        business_type, status, item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', ?, 'PROCESSED', 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    runId,
                    businessType,
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_source_payloads (
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                ) VALUES (
                    ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'BID_NOTICE', ?, '{}'::jsonb, ?,
                    ?, ?, 1, '{}'::jsonb, CURRENT_TIMESTAMP
                )
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                runId,
                businessType,
                requestKey,
                bidNoticeId,
                bidNtceNo,
                bidNtceOrd,
            ),
        )
    }

    private fun insertClassificationBaseAmounts(
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
        vararg amounts: Long,
    ) {
        val payloadId = insertBaseAmountSourcePayload(bidNoticeId, bidNtceNo, bidNtceOrd)
        amounts.forEachIndexed { index, amount ->
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amounts (
                    bid_notice_id, scope, bid_classification_no, base_amount,
                    source_input_at, source_payload_id, created_at
                ) VALUES (?, 'CLASSIFICATION', ?, ?, ?, ?, ?)
                """.trimIndent(),
                bidNoticeId,
                (index + 1).toString(),
                amount,
                closeAt("2026-06-20T10:00:00+09:00"),
                payloadId,
                closeAt("2026-06-${20 + index}T10:00:00+09:00"),
            )
        }
        jdbcTemplate.update(
            """
            UPDATE bid_notice_base_amount_collection_states
               SET publication_status='PUBLISHED',
                   last_complete_snapshot_at=?,
                   last_complete_source_payload_id=?
             WHERE bid_notice_id=?
            """.trimIndent(),
            closeAt("2026-06-30T10:00:00+09:00"),
            payloadId,
            bidNoticeId,
        )
    }

    private fun insertClassificationBaseAmountsByIdentity(
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
        vararg amounts: Pair<String, Number>,
    ) {
        val payloadId = insertBaseAmountSourcePayload(bidNoticeId, bidNtceNo, bidNtceOrd)
        amounts.forEachIndexed { index, (identity, amount) ->
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_base_amounts (
                    bid_notice_id, scope, bid_classification_no, base_amount,
                    source_input_at, source_payload_id, created_at
                ) VALUES (?, 'CLASSIFICATION', ?, ?, ?, ?, ?)
                """.trimIndent(),
                bidNoticeId,
                identity,
                amount,
                closeAt("2026-06-20T10:00:00+09:00"),
                payloadId,
                closeAt("2026-06-${20 + index}T10:00:00+09:00"),
            )
        }
        jdbcTemplate.update(
            """
            UPDATE bid_notice_base_amount_collection_states
               SET publication_status='PUBLISHED',
                   last_complete_snapshot_at=?,
                   last_complete_source_payload_id=?
             WHERE bid_notice_id=?
            """.trimIndent(),
            closeAt("2026-06-30T10:00:00+09:00"),
            payloadId,
            bidNoticeId,
        )
    }

    private fun insertPurchaseItemObservation(
        bidNoticeId: Long,
        bidClassificationNo: String,
        createdAt: OffsetDateTime,
    ) {
        val target = attachPurchaseItemSourceJob(bidNoticeId, "PROCESSED")
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT source_payload_id FROM bid_notice_purchase_item_target_payloads WHERE target_id = ?",
                    Long::class.java,
                    target.targetId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_purchase_items (
                bid_notice_id, bid_clsfc_no, product_sequence_no,
                last_source_payload_id, last_target_id, created_at
            ) VALUES (?, ?, 1, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            bidClassificationNo,
            payloadId,
            target.targetId,
            createdAt,
        )
    }

    private fun insertLatestCollectionRun(
        bidNoticeId: Long,
        requestKey: String,
        runStatus: String,
    ): Long {
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status, started_at
                    ) VALUES (?, 'INCREMENTAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, CURRENT_TIMESTAMP)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "FILTER-$requestKey",
                    runStatus,
                ),
            )
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation, page_no,
                        status, business_type, query_type, item_count, succeeded_item_count
                    ) VALUES ('BID_NOTICE_LIST', ?, ?, 'BID_NOTICE_LIST', 1,
                              'PROCESSED', 'CONSTRUCTION', 'REGISTERED_AT', 1, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "FILTER-$requestKey",
                    runId,
                ),
            )
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_source_payloads (
                        processing_job_id, source, operation, collection_mode, request_key,
                        request_params, payload_json, fetched_at, item_count,
                        collection_run_id, collection_operation
                    ) VALUES (?, 'NARA', 'GET_BID_PBLANC_LIST_INFO', 'INCREMENTAL', ?,
                              '{}'::jsonb, '{}'::jsonb, CURRENT_TIMESTAMP, 1, ?, 'BID_NOTICE_LIST')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    "FILTER-$requestKey",
                    runId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices (
                collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord, source_payload_id
            ) SELECT ?, id, bid_ntce_no, bid_ntce_ord, ? FROM bid_notices WHERE id = ?
            """.trimIndent(),
            runId,
            payloadId,
            bidNoticeId,
        )
        return runId
    }

    private fun insertHealthyQualityNotice(
        id: Long,
        bidNtceNo: String,
        bidType: BidType,
    ): Long {
        insertNotice(
            id = id,
            bidNtceNo = bidNtceNo,
            bidType = bidType,
            noticePublishedAt = closeAt("2026-06-20T09:00:00+09:00"),
            contractMethod = ContractMethod.GENERAL,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmount = 10_000L,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            isApplicable = true,
        )
        insertEnrichmentStatus(id, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.LICENSE_LIMIT)
        insertEnrichmentStatus(id, BidNoticeEnrichmentStatus.HAS_ROWS, BidNoticeEnrichmentType.PARTICIPATION_REGION)
        val runId = insertLatestCollectionRun(id, "QUALITY-$bidNtceNo", "COMPLETED")
        insertTerminalCoreJob(runId, bidNtceNo, "LICENSE_LIMIT")
        insertTerminalCoreJob(runId, bidNtceNo, "PARTICIPATION_REGION")
        return id
    }

    private fun insertTerminalCoreJob(
        runId: Long,
        bidNtceNo: String,
        operation: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type, request_key, collection_run_id, collection_operation,
                status, item_count, succeeded_item_count, failed_item_count, excluded_item_count
            ) VALUES (?, ?, ?, ?, 'PROCESSED', 1, 1, 0, 0)
            """.trimIndent(),
            operation,
            "QUALITY-$bidNtceNo-$operation",
            runId,
            operation,
        )
    }

    private fun attachBaseAmountSourceJob(
        bidNoticeId: Long,
        status: String,
        forAValue: Boolean,
    ) {
        if (forAValue) {
            val payloadId = insertAValueSourcePayload(bidNoticeId, status)
            jdbcTemplate.update(
                "UPDATE bid_notice_a_values SET last_source_payload_id = ? WHERE bid_notice_id = ?",
                payloadId,
                bidNoticeId,
            )
        } else {
            updateJobStatusForPayload("bid_notice_base_amount_source_payloads", baseAmountPayloadId(bidNoticeId), status)
        }
    }

    private fun insertAValueSourcePayload(
        bidNoticeId: Long,
        status: String,
    ): Long {
        val runId = insertCollectionRunForFeature("QUALITY-A-VALUE-$bidNoticeId")
        val businessType =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT bid_type FROM bid_notices WHERE id = ?",
                    String::class.java,
                    bidNoticeId,
                ),
            )
        val jobId =
            insertFeatureJob(
                runId,
                "BASE_AMOUNT",
                "QUALITY-A-VALUE-JOB-$bidNoticeId",
                status,
                businessType,
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_source_payloads (
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at
                ) SELECT ?, ?, 'BASE_AMOUNT', 'A_VALUE', bid_type, 'BID_NOTICE', ?, '{}'::jsonb, id,
                         bid_ntce_no, bid_ntce_ord, 1, '{}'::jsonb, CURRENT_TIMESTAMP
                  FROM bid_notices
                 WHERE id = ?
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                runId,
                "QUALITY-A-VALUE-PAYLOAD-$bidNoticeId",
                bidNoticeId,
            ),
        )
    }

    private fun attachPurchaseItemSourceJob(
        bidNoticeId: Long,
        status: String,
    ): FeatureTarget {
        // 공고를 초기화해도 수집 실행과 작업은 남으므로 같은 공고 ID를 쓰는 테스트끼리 키를 공유하지 않는다.
        val sourceKey = "$bidNoticeId-${UUID.randomUUID()}"
        val runId = insertCollectionRunForFeature("QUALITY-PURCHASE-$sourceKey")
        val jobId = insertFeatureJob(runId, "PURCHASE_ITEM", "QUALITY-PURCHASE-JOB-$sourceKey", status, "GOODS", "BID_NOTICE_NO")
        val targetId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_targets (
                        collection_run_id, bid_notice_id, business_type, direct_request_key,
                        outcome, resolved_at, apply_result
                    ) VALUES (?, ?, 'GOODS', ?, 'SOURCE_RECEIVED', CURRENT_TIMESTAMP, 'APPLIED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    bidNoticeId,
                    "QUALITY-PURCHASE-TARGET-$sourceKey",
                ),
            )
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_source_payloads (
                        processing_job_id, request_key, source, source_operation, collection_mode,
                        request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                        business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                    ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, ?, 1, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    "QUALITY-PURCHASE-PAYLOAD-$sourceKey",
                    runId,
                    targetId,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_purchase_item_section_states (
                bid_notice_id, status, applied_target_id, last_attempted_at, collection_run_id
            ) VALUES (?, 'HAS_ROWS', ?, CURRENT_TIMESTAMP, ?)
            """.trimIndent(),
            bidNoticeId,
            targetId,
            runId,
        )
        return FeatureTarget(runId, targetId)
    }

    private fun attachBidResultSourceJob(
        bidNoticeId: Long,
        status: String,
    ): FeatureTarget {
        val runId = insertCollectionRunForFeature("QUALITY-RESULT-$bidNoticeId")
        val jobId = insertFeatureJob(runId, "BID_RESULT", "QUALITY-RESULT-JOB-$bidNoticeId", status)
        val targetId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_result_collection_targets (
                        collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                        direct_request_key, expected_payload_count, outcome, resolved_at,
                        recheck_phase, selected_next_check_at
                    ) VALUES (?, 'SUMMARY', 'GET_OPENG_RESULT_LIST_INFO_CNSTWK', ?, 'CONSTRUCTION', ?, 1,
                              'SOURCE_RECEIVED', CURRENT_TIMESTAMP, 'OPENING_RESULT', CURRENT_TIMESTAMP)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    bidNoticeId,
                    "QUALITY-RESULT-TARGET-$bidNoticeId",
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_source_payloads (
                processing_job_id, request_key, source, source_operation, request_scope, business_type,
                request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                page_no, collection_target_id, target_page_count, item_count
            ) VALUES (?, ?, 'NARA', 'GET_OPENG_RESULT_LIST_INFO_CNSTWK', 'BID_NOTICE', 'CONSTRUCTION',
                      '{}'::jsonb, '{}'::jsonb, CURRENT_TIMESTAMP, ?, 'BID_RESULT', 1, ?, 1, 1)
            """.trimIndent(),
            jobId,
            "QUALITY-RESULT-PAYLOAD-$bidNoticeId",
            runId,
            targetId,
        )
        return FeatureTarget(runId, targetId)
    }

    private fun appendPurchaseItemSourceJob(
        bidNoticeId: Long,
        target: FeatureTarget,
        status: String,
        deletePayload: Boolean = false,
        deleteJob: Boolean = false,
    ) {
        val requestKey = "QUALITY-PURCHASE-PAGE-2-$bidNoticeId"
        val jobId = insertFeatureJob(target.runId, "PURCHASE_ITEM", requestKey, status, "GOODS", "BID_NOTICE_NO", pageNo = 2)
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_source_payloads (
                        processing_job_id, request_key, source, source_operation, collection_mode,
                        request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                        business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                    ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 2, ?, 2, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    requestKey,
                    target.runId,
                    target.targetId,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            target.targetId,
            payloadId,
        )
        if (deletePayload) {
            jdbcTemplate.update(
                "UPDATE bid_notice_purchase_item_source_payloads SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                payloadId,
            )
        }
        if (deleteJob) {
            jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", jobId)
        }
    }

    private fun appendBidResultSourceJob(
        bidNoticeId: Long,
        target: FeatureTarget,
        status: String,
        deletePayload: Boolean = false,
        deleteJob: Boolean = false,
    ) {
        val requestKey = "QUALITY-RESULT-PAGE-2-$bidNoticeId"
        val jobId = insertFeatureJob(target.runId, "BID_RESULT", requestKey, status, pageNo = 2)
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_result_source_payloads (
                        processing_job_id, request_key, source, source_operation, request_scope, business_type,
                        request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                        page_no, collection_target_id, target_page_count, item_count
                    ) VALUES (?, ?, 'NARA', 'GET_OPENG_RESULT_LIST_INFO_CNSTWK', 'BID_NOTICE', 'CONSTRUCTION',
                              '{}'::jsonb, '{}'::jsonb, CURRENT_TIMESTAMP, ?, 'BID_RESULT', 2, ?, 2, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    requestKey,
                    target.runId,
                    target.targetId,
                ),
            )
        if (deletePayload) {
            jdbcTemplate.update(
                "UPDATE bid_notice_result_source_payloads SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                payloadId,
            )
        }
        if (deleteJob) {
            jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", jobId)
        }
    }

    private fun insertCollectionRunForFeature(runKey: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES (?, 'INCREMENTAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                runKey,
            ),
        )

    private fun insertFeatureJob(
        runId: Long,
        operation: String,
        requestKey: String,
        status: String,
        businessType: String? = null,
        queryType: String? = null,
        pageNo: Int = 1,
    ): Long {
        val (itemCount, succeededCount, failedCount) = terminalCounts(status)
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation, page_no,
                    status, business_type, query_type, item_count, succeeded_item_count,
                    failed_item_count, excluded_item_count, processing_attempt_count
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                operation,
                requestKey,
                runId,
                operation,
                pageNo,
                status,
                businessType,
                queryType,
                itemCount,
                succeededCount,
                failedCount,
            ),
        )
    }

    private fun markBidResultTargetExternalFailed(targetId: Long) {
        val requestKey =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT direct_request_key FROM bid_notice_result_collection_targets WHERE id = ?",
                    String::class.java,
                    targetId,
                ),
            )
        val failureEventId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_result_collection_failure_events (
                        target_id, direct_request_key, failed_page_no, error_type, error_code,
                        error_message, retryable, failed_at
                    ) VALUES (?, ?, 1, 'HTTP', 'HTTP_500', 'external failure', true, CURRENT_TIMESTAMP)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetId,
                    requestKey,
                ),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_result_collection_targets
            SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """.trimIndent(),
            failureEventId,
            targetId,
        )
    }

    private fun updateJobStatusForPayload(
        payloadTable: String,
        payloadId: Long,
        status: String,
    ) {
        val (itemCount, succeededCount, failedCount) = terminalCounts(status)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET status = ?, item_count = ?, succeeded_item_count = ?, failed_item_count = ?, excluded_item_count = 0
            WHERE id = (SELECT processing_job_id FROM $payloadTable WHERE id = ?)
            """.trimIndent(),
            status,
            itemCount,
            succeededCount,
            failedCount,
            payloadId,
        )
    }

    private fun terminalCounts(status: String): Triple<Int, Int, Int> =
        when (status) {
            "PROCESSED" -> Triple(1, 1, 0)
            "FAILED" -> Triple(1, 0, 1)
            "PARTIALLY_PROCESSED" -> Triple(2, 1, 1)
            else -> error("unsupported test Job status: $status")
        }

    private data class FeatureTarget(
        val runId: Long,
        val targetId: Long,
    )

    private fun findNoticeIds(filter: AdminBidNoticeQuickFilter): List<Long> =
        bidNoticeQueryPort
            .findPage(
                pageQuery(
                    adminQuery =
                        AdminBidNoticeListQuery(
                            publicQuery = BidNoticeListQuery(),
                            quickFilters = setOf(filter),
                        ),
                    size = 20,
                ),
            ).items
            .map { it.id }

    private fun baseAmountPayloadId(bidNoticeId: Long): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT source_payload_id FROM bid_notice_base_amounts WHERE bid_notice_id = ? AND scope = 'NOTICE' AND deleted_at IS NULL",
                Long::class.java,
                bidNoticeId,
            ),
        )

    private fun insertEnrichmentStatus(
        bidNoticeId: Long,
        status: BidNoticeEnrichmentStatus,
        enrichmentType: BidNoticeEnrichmentType = BidNoticeEnrichmentType.PARTICIPATION_REGION,
        collectionRunId: Long? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id,
                enrichment_type,
                status,
                processed_at,
                collection_run_id
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            enrichmentType.name,
            status.name,
            closeAt("2026-07-01T12:00:00+09:00"),
            collectionRunId,
        )
    }

    private fun publishParticipationRegionNoRows(bidNoticeId: Long) {
        val publicationRunId = ensureParticipationRegionRun(bidNoticeId)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_publications (
                bid_notice_id, outcome, collection_run_id, published_at
            ) VALUES (?, 'NO_ROWS', ?, ?)
            ON CONFLICT (bid_notice_id) DO UPDATE
            SET outcome = 'NO_ROWS',
                collection_run_id = EXCLUDED.collection_run_id,
                published_at = EXCLUDED.published_at,
                updated_at = EXCLUDED.published_at
            """.trimIndent(),
            bidNoticeId,
            publicationRunId,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
        jdbcTemplate.update("UPDATE bid_notices SET is_local_restricted = FALSE WHERE id = ?", bidNoticeId)
    }

    private fun insertParticipationRegion(
        bidNoticeId: Long,
        rawRegionName: String,
        mappingStatus: String,
        normalizedRegionName: String = rawRegionName,
        regionCode: String? = null,
    ) {
        val regionId =
            regionCode?.let { code ->
                jdbcTemplate.queryForList("SELECT id FROM regions WHERE code = ?", Long::class.java, code).singleOrNull()
                    ?: ensureRegion(code, normalizedRegionName)
            }
        val sourcePayloadId = ensureParticipationRegionSourcePayload(bidNoticeId)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id,
                region_id,
                raw_region_name,
                normalized_region_name,
                mapping_status,
                limit_sequence_no,
                source_payload_id
            ) VALUES (?, ?, ?, ?, ?, 1, ?)
            ON CONFLICT (bid_notice_id, COALESCE(limit_sequence_no, -1), raw_region_name)
                WHERE deleted_at IS NULL
            DO UPDATE SET
                region_id = EXCLUDED.region_id,
                normalized_region_name = EXCLUDED.normalized_region_name,
                mapping_status = EXCLUDED.mapping_status,
                source_payload_id = EXCLUDED.source_payload_id
            """.trimIndent(),
            bidNoticeId,
            regionId,
            rawRegionName,
            normalizedRegionName,
            mappingStatus,
            sourcePayloadId,
        )
        val displayOrder =
            (
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bid_notice_participation_region_current_items WHERE bid_notice_id = ?",
                    Int::class.java,
                    bidNoticeId,
                ) ?: 0
            ) + 1
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_current_items (
                bid_notice_id,
                region_id,
                source_payload_id,
                raw_region_name,
                normalized_region_name,
                mapping_status,
                limit_sequence_no,
                display_order
            ) VALUES (?, ?, ?, ?, ?, ?, 1, ?)
            ON CONFLICT (bid_notice_id, COALESCE(limit_sequence_no, -1), raw_region_name)
            DO UPDATE SET
                region_id = EXCLUDED.region_id,
                source_payload_id = EXCLUDED.source_payload_id,
                normalized_region_name = EXCLUDED.normalized_region_name,
                mapping_status = EXCLUDED.mapping_status,
                display_order = EXCLUDED.display_order,
                updated_at = CURRENT_TIMESTAMP
            """.trimIndent(),
            bidNoticeId,
            regionId,
            sourcePayloadId,
            rawRegionName,
            normalizedRegionName,
            mappingStatus,
            displayOrder,
        )
    }

    private fun updateParticipationRegionAttempt(
        bidNoticeId: Long,
        status: BidNoticeEnrichmentStatus,
    ) {
        jdbcTemplate.update(
            """
            UPDATE bid_notice_enrichment_statuses
            SET status = ?, error_message = '현재 시도 실패', processed_at = ?, updated_at = ?
            WHERE bid_notice_id = ?
              AND enrichment_type = 'PARTICIPATION_REGION'
              AND deleted_at IS NULL
            """.trimIndent(),
            status.name,
            closeAt("2026-07-02T12:00:00+09:00"),
            closeAt("2026-07-02T12:00:00+09:00"),
            bidNoticeId,
        )
    }

    private fun ensureParticipationRegionRun(bidNoticeId: Long): Long {
        val key = "query-region-publication-$bidNoticeId"
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key, collection_mode, window_start, window_end, status, started_at
            ) VALUES (?, 'BACKFILL', ?, ?, 'COMPLETED', ?)
            ON CONFLICT (collection_run_key) DO NOTHING
            """.trimIndent(),
            key,
            closeAt("2026-07-01T10:00:00+09:00"),
            closeAt("2026-07-01T10:29:59+09:00"),
            closeAt("2026-07-01T10:00:00+09:00"),
        )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM nara_collection_runs WHERE collection_run_key = ?",
                Long::class.java,
                key,
            ),
        )
    }

    private fun ensureParticipationRegionSourcePayload(bidNoticeId: Long): Long {
        val runId = ensureParticipationRegionRun(bidNoticeId)
        val requestKey = "query-region-source-$bidNoticeId"
        var jobId =
            jdbcTemplate
                .queryForList(
                    "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key = ?",
                    Long::class.java,
                    requestKey,
                ).singleOrNull()
        if (jobId == null) {
            jobId =
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, collection_run_id, collection_operation, status,
                        page_no, item_count, succeeded_item_count, failed_item_count, processed_at
                    ) VALUES ('PARTICIPATION_REGION', ?, ?, 'PARTICIPATION_REGION', 'PROCESSED', 1, 1, 1, 0, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    runId,
                    closeAt("2026-07-01T11:00:00+09:00"),
                )
        }
        var payloadId =
            jdbcTemplate
                .queryForList(
                    "SELECT id FROM bid_notice_participation_region_source_payloads WHERE processing_job_id = ?",
                    Long::class.java,
                    jobId,
                ).singleOrNull()
        if (payloadId == null) {
            payloadId =
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_participation_region_source_payloads (
                        processing_job_id, source, operation, request_key, request_params, payload_json,
                        fetched_at, item_count, collection_run_id, collection_operation, request_scope
                    ) VALUES (?, 'NARA', 'test', ?, CAST('{"pageNo":1}' AS jsonb), CAST('{}' AS jsonb), ?, 1, ?, 'PARTICIPATION_REGION', 'WINDOW')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    requestKey,
                    closeAt("2026-07-01T10:50:00+09:00"),
                    runId,
                )
        }
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_publications (
                bid_notice_id, outcome, collection_run_id, published_at
            ) VALUES (?, 'HAS_ROWS', ?, ?)
            ON CONFLICT (bid_notice_id) DO UPDATE
            SET outcome = 'HAS_ROWS',
                collection_run_id = EXCLUDED.collection_run_id,
                published_at = EXCLUDED.published_at,
                updated_at = EXCLUDED.published_at
            """.trimIndent(),
            bidNoticeId,
            runId,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
        jdbcTemplate.update("UPDATE bid_notices SET is_local_restricted = TRUE WHERE id = ?", bidNoticeId)
        return requireNotNull(payloadId)
    }

    private fun ensureRegion(
        code: String,
        name: String,
        parentCode: String? = null,
    ): Long {
        val parentId =
            parentCode?.let {
                jdbcTemplate.queryForObject("SELECT id FROM regions WHERE code = ?", Long::class.java, it)
            }
        val depth = if (parentId == null) 1 else 2
        val fullName =
            parentId?.let {
                val parentName =
                    requireNotNull(
                        jdbcTemplate.queryForObject(
                            "SELECT full_name FROM regions WHERE id = ?",
                            String::class.java,
                            it,
                        ),
                    )
                "$parentName $name"
            } ?: name
        jdbcTemplate.update(
            """
            INSERT INTO regions (code, name, depth, full_name, parent_id)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (code) DO UPDATE
            SET name = EXCLUDED.name,
                depth = EXCLUDED.depth,
                full_name = EXCLUDED.full_name,
                parent_id = EXCLUDED.parent_id,
                is_active = TRUE,
                deleted_at = NULL
            """.trimIndent(),
            code,
            name,
            depth,
            fullName,
            parentId,
        )
        return requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM regions WHERE code = ?", Long::class.java, code))
    }

    private fun insertRegionSearchMapping(
        searchCode: String,
        targetCode: String,
        autoApply: Boolean,
        validTo: LocalDate? = null,
    ) {
        val searchId = requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM regions WHERE code = ?", Long::class.java, searchCode))
        val targetId = requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM regions WHERE code = ?", Long::class.java, targetCode))
        jdbcTemplate.update(
            """
            INSERT INTO region_search_mappings (
                mapping_key, search_region_id, target_region_id, include_descendants,
                relation_type, confidence, review_status, auto_apply,
                valid_from, valid_to, source, evidence_count
            ) VALUES (?, ?, ?, FALSE, 'RENAMED_OR_RECODED', 'HIGH', 'APPROVED', ?, NULL, ?, 'MANUAL_REVIEW', 1)
            """.trimIndent(),
            "test-$searchCode-$targetCode",
            searchId,
            targetId,
            autoApply,
            validTo,
        )
    }

    private fun insertMappedIndustry(
        bidNoticeId: Long,
        code: String,
        name: String,
    ) {
        insertLicenseLimitNormalization(
            bidNoticeId = bidNoticeId,
            requiredIndustry = code to name,
            allowedIndustries = emptyList(),
        )
    }

    private fun insertLicenseLimitNormalization(
        bidNoticeId: Long,
        requiredIndustry: Pair<String, String>?,
        allowedIndustries: List<Pair<String, String>>,
        publish: Boolean = true,
    ): Long {
        val runId = ensureLicenseLimitRun(bidNoticeId)
        val noticeKey =
            jdbcTemplate.queryForMap(
                "SELECT bid_ntce_no, bid_ntce_ord FROM bid_notices WHERE id = ?",
                bidNoticeId,
            )
        val bidNtceNo = requireNotNull(noticeKey["bid_ntce_no"] as String?)
        val bidNtceOrd = requireNotNull(noticeKey["bid_ntce_ord"] as String?)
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
                        collection_run_id,
                        collection_operation,
                        item_count,
                        succeeded_item_count,
                        failed_item_count,
                        excluded_item_count
                    ) VALUES ('LICENSE_LIMIT', ?, 'PROCESSED', 1, ?, 'LICENSE_LIMIT', 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                    runId,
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
                        request_scope,
                        collection_run_id,
                        collection_operation
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb, ?, 1, ?, ?, 'BID_NOTICE', ?, 'LICENSE_LIMIT')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    processingJobId,
                    requestKey,
                    closeAt("2026-07-01T12:00:00+09:00"),
                    bidNtceNo,
                    bidNtceOrd,
                    runId,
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
                    ) VALUES (?, ?, 1, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    sourcePayloadId,
                    bidNtceNo,
                    bidNtceOrd,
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
                    requiredIndustry?.second,
                    requiredIndustry?.first,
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
        if (publish) publishLicenseCurrentFromSource(bidNoticeId, sourcePayloadId, runId)
        return requirementId
    }

    private fun insertInclusionSnapshots(
        requirementId: Long,
        snapshots: List<SnapshotFixture>,
    ) {
        val sourceIndustryId = ensureIndustry("5246", "식품판매업")
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                            WITH j AS (
                        INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,processing_attempt_count,processed_at)
                        VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'PROCESSED',1,CURRENT_TIMESTAMP) RETURNING id
                    ), r AS (
                        INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,current_processing_job_id)
                        SELECT 'NARA','getIndstrytyBaseLawrgltInfoList',?,'{}'::jsonb,'{}'::jsonb,CURRENT_TIMESTAMP,j.id FROM j RETURNING id,current_processing_job_id
                    ), l AS (
                        INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at,
                            saved_master_item_count,deferred_relation_item_count,inserted_master_count,updated_master_count,skipped_deleted_master_count,skipped_stale_master_count)
                        SELECT current_processing_job_id,id,'INITIAL','industry-master-v2',CURRENT_TIMESTAMP,0,0,0,0,0,0 FROM r RETURNING source_payload_id
                    ) SELECT source_payload_id FROM l
                    """.trimIndent(),
                    Long::class.java,
                    "query-industry-${UUID.randomUUID()}",
                ),
            )

        snapshots.forEachIndexed { index, snapshot ->
            val relationId =
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        """
                        INSERT INTO industry_inclusion_relations (
                            source_industry_id, source_payload_id, sequence_no,
                            included_industry_code, included_industry_name
                        ) VALUES (?, ?, ?, ?, ?)
                        RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        sourceIndustryId,
                        sourcePayloadId,
                        index + 1,
                        snapshot.code,
                        snapshot.name,
                    ),
                )
            val industryId = if (snapshot.active) ensureIndustry(snapshot.code, snapshot.name) else null
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_license_limit_inclusion_snapshots (
                    requirement_id, industry_inclusion_relation_id, industry_source_payload_id,
                    industry_id, industry_code, industry_name, reference_status
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                requirementId,
                relationId,
                sourcePayloadId,
                industryId,
                snapshot.code,
                snapshot.name,
                if (snapshot.active) "ACTIVE" else "LEGACY_COMPATIBLE",
            )
        }
        val source =
            jdbcTemplate.queryForMap(
                """
                SELECT g.bid_notice_id, g.source_payload_id, p.collection_run_id
                FROM bid_notice_license_limit_requirements r
                JOIN bid_notice_license_limit_groups g ON g.id = r.group_id
                JOIN bid_notice_license_limit_source_payloads p ON p.id = g.source_payload_id
                WHERE r.id = ?
                """.trimIndent(),
                requirementId,
            )
        publishLicenseCurrentFromSource(
            bidNoticeId = requireNotNull((source["bid_notice_id"] as Number?)?.toLong()),
            sourcePayloadId = requireNotNull((source["source_payload_id"] as Number?)?.toLong()),
            runId = requireNotNull((source["collection_run_id"] as Number?)?.toLong()),
        )
    }

    private fun republishLicenseCurrentForRequirement(requirementId: Long) {
        val source =
            jdbcTemplate.queryForMap(
                """
                SELECT g.bid_notice_id, g.source_payload_id, p.collection_run_id
                FROM bid_notice_license_limit_requirements r
                JOIN bid_notice_license_limit_groups g ON g.id = r.group_id
                JOIN bid_notice_license_limit_source_payloads p ON p.id = g.source_payload_id
                WHERE r.id = ?
                """.trimIndent(),
                requirementId,
            )
        publishLicenseCurrentFromSource(
            bidNoticeId = requireNotNull((source["bid_notice_id"] as Number?)?.toLong()),
            sourcePayloadId = requireNotNull((source["source_payload_id"] as Number?)?.toLong()),
            runId = requireNotNull((source["collection_run_id"] as Number?)?.toLong()),
        )
    }

    private fun ensureLicenseLimitRun(bidNoticeId: Long): Long {
        val key = "query-license-publication-$bidNoticeId"
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key, collection_mode, window_start, window_end, status, started_at
            ) VALUES (?, 'BACKFILL', ?, ?, 'COMPLETED', ?)
            ON CONFLICT (collection_run_key) DO NOTHING
            """.trimIndent(),
            key,
            closeAt("2026-07-01T10:00:00+09:00"),
            closeAt("2026-07-01T10:29:59+09:00"),
            closeAt("2026-07-01T10:00:00+09:00"),
        )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM nara_collection_runs WHERE collection_run_key = ?",
                Long::class.java,
                key,
            ),
        )
    }

    private fun publishLicenseLimitNoRows(bidNoticeId: Long) {
        val runId = ensureLicenseLimitRun(bidNoticeId)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_publications (
                bid_notice_id, outcome, collection_run_id, source_payload_id, published_at
            ) VALUES (?, 'NO_ROWS', ?, NULL, ?)
            ON CONFLICT (bid_notice_id) DO UPDATE
            SET outcome = 'NO_ROWS',
                collection_run_id = EXCLUDED.collection_run_id,
                source_payload_id = NULL,
                published_at = EXCLUDED.published_at,
                updated_at = EXCLUDED.published_at
            """.trimIndent(),
            bidNoticeId,
            runId,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
        jdbcTemplate.update("UPDATE bid_notices SET is_industry_restricted = FALSE WHERE id = ?", bidNoticeId)
    }

    private fun publishLicenseCurrentFromSource(
        bidNoticeId: Long,
        sourcePayloadId: Long,
        runId: Long,
    ) {
        val industries = licenseSourceFinalIndustryReader.read(mapOf(bidNoticeId to sourcePayloadId)).getValue(bidNoticeId)
        if (industries.isEmpty()) {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_enrichment_statuses (
                    bid_notice_id, enrichment_type, status, collection_run_id, processed_at, error_message
                ) VALUES (?, 'LICENSE_LIMIT', 'UNKNOWN', ?, ?, '공개 가능한 최종 업종 없음')
                ON CONFLICT (bid_notice_id, enrichment_type) WHERE deleted_at IS NULL DO UPDATE
                SET status = 'UNKNOWN', collection_run_id = EXCLUDED.collection_run_id,
                    source_payload_id = NULL, processed_at = EXCLUDED.processed_at,
                    error_message = EXCLUDED.error_message, updated_at = EXCLUDED.processed_at
                """.trimIndent(),
                bidNoticeId,
                runId,
                closeAt("2026-07-01T12:00:00+09:00"),
            )
            return
        }
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_publications (
                bid_notice_id, outcome, collection_run_id, source_payload_id, published_at
            ) VALUES (?, 'HAS_ROWS', ?, ?, ?)
            ON CONFLICT (bid_notice_id) DO UPDATE
            SET outcome = 'HAS_ROWS',
                collection_run_id = EXCLUDED.collection_run_id,
                source_payload_id = EXCLUDED.source_payload_id,
                final_industry_fingerprint = NULL,
                published_at = EXCLUDED.published_at,
                updated_at = EXCLUDED.published_at
            """.trimIndent(),
            bidNoticeId,
            runId,
            sourcePayloadId,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
        jdbcTemplate.update("DELETE FROM bid_notice_license_limit_current_industries WHERE bid_notice_id = ?", bidNoticeId)
        industries.forEach { industry ->
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_license_limit_current_industries (
                    bid_notice_id, industry_key, industry_id, industry_code, industry_name,
                    mapped_to_master, reference_status, from_notice_api, from_industry_master, display_order
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                bidNoticeId,
                industry.industryKey,
                industry.industryId,
                industry.industryCode,
                industry.industryName,
                industry.mappedToMaster,
                industry.referenceStatus.name,
                BidNoticeIndustrySource.NOTICE_API in industry.sources,
                BidNoticeIndustrySource.INDUSTRY_MASTER in industry.sources,
                industry.displayOrder,
            )
        }
        jdbcTemplate.update("UPDATE bid_notices SET is_industry_restricted = TRUE WHERE id = ?", bidNoticeId)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id, enrichment_type, status, collection_run_id, source_payload_id, processed_at
            ) VALUES (?, 'LICENSE_LIMIT', 'HAS_ROWS', ?, ?, ?)
            ON CONFLICT (bid_notice_id, enrichment_type) WHERE deleted_at IS NULL DO UPDATE
            SET status = 'HAS_ROWS', collection_run_id = EXCLUDED.collection_run_id,
                source_payload_id = EXCLUDED.source_payload_id, processed_at = EXCLUDED.processed_at,
                error_message = NULL, updated_at = EXCLUDED.processed_at
            """.trimIndent(),
            bidNoticeId,
            runId,
            sourcePayloadId,
            closeAt("2026-07-01T12:00:00+09:00"),
        )
    }

    private fun ensureIndustry(
        code: String,
        name: String,
    ): Long {
        jdbcTemplate.update(
            """
            INSERT INTO industries (name, code, is_active)
            VALUES (?, ?, TRUE)
            ON CONFLICT (code) DO UPDATE
            SET name = EXCLUDED.name, is_active = TRUE, deleted_at = NULL
            """.trimIndent(),
            name,
            code,
        )
        return requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM industries WHERE code = ?", Long::class.java, code))
    }

    private fun activeLicenseLimitIndexCodes(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT i.code
            FROM bid_notice_industries bni
            JOIN industries i ON i.id = bni.industry_id
            WHERE bni.bid_notice_id = ?
              AND bni.source_type = 'LICENSE_LIMIT'
              AND bni.deleted_at IS NULL
            ORDER BY i.code
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private data class SnapshotFixture(
        val code: String,
        val name: String,
        val active: Boolean,
    )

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
        createdAt: OffsetDateTime = closeAt("2026-06-22T09:00:00+09:00"),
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
                participant_count,
                created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
            createdAt,
        )
    }

    private fun insertParticipantEvidence(
        noticeId: Long,
        resultId: Long,
        bidType: BidType = BidType.GOODS,
    ): Evidence {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "PUBLIC-$noticeId-$resultId",
                closeAt("2026-06-22T09:00:00+09:00"),
                closeAt("2026-06-22T09:00:00+09:00"),
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, expected_payload_count, outcome, resolved_at)
                VALUES (?, 'DETAIL', ?, ?, ?, ?, ?, 1, 'SOURCE_RECEIVED', ?) RETURNING id
                """.trimIndent(),
                runId,
                "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT",
                noticeId,
                resultId,
                bidType.name,
                "PUBLIC-TARGET-$noticeId-$resultId",
                closeAt("2026-06-22T09:00:00+09:00"),
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "PUBLIC-JOB-$noticeId-$resultId",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', ?, '{}'::jsonb, '{}'::jsonb,
                        ?, ?, 'BID_RESULT', 1, ?, 1, 3) RETURNING id
                """.trimIndent(),
                jobId,
                "PUBLIC-PAYLOAD-$noticeId-$resultId",
                "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT",
                bidType.name,
                closeAt("2026-06-22T09:00:00+09:00"),
                runId,
                targetId,
            )
        return Evidence(targetId, payloadId)
    }

    private fun insertParticipant(
        resultId: Long,
        evidence: Evidence,
        rank: String,
        order: Int,
        name: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, opening_rank, participant_name, source_row_order,
                 last_source_payload_id, last_target_id, source_operation)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            resultId,
            rank,
            name,
            order,
            evidence.payloadId,
            evidence.targetId,
            "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT",
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Evidence(
        val targetId: Long,
        val payloadId: Long,
    )

    private fun closeAt(value: String): OffsetDateTime = OffsetDateTime.parse(value)
}
