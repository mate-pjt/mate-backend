package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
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
        val service = service(port)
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
        assertThat(result.items.single().baseAmountCollectionState).isNull()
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
        val service = service(port)

        val result = service.getBidNotices(BidNoticeListQuery())

        assertThat(result.items).isEmpty()
        assertThat(result.totalPages).isZero()
        assertThat(result.hasNext).isFalse()
    }

    @Test
    @DisplayName("view가 있으면 분류 행 port를 호출하고 현재 행 정보를 반환한다")
    fun getBidNotices_activeView_usesClassificationRowPort() {
        val legacyPort = FakeBidNoticeQueryPort()
        val rowPort =
            FakePublicBidNoticeListRowQueryPort(
                PublicBidNoticeListRowPageReadModel(
                    items =
                        listOf(
                            PublicBidNoticeListRowReadModel(
                                notice = summaryReadModel(20L),
                                bidClsfcNo = "2",
                                knownClassificationCount = 3,
                                baseAmount = null,
                            ),
                        ),
                    page = 0,
                    size = 20,
                    totalElements = 1,
                ),
            )
        val processingFacts =
            factsReadModel(20L).copy(
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING,
                    ),
            )
        val service = service(legacyPort, facts = processingFacts, rowPort = rowPort)

        val result = service.getBidNotices(BidNoticeListQuery(view = BidNoticeListView.ALL))

        assertThat(legacyPort.pageQuery).isNull()
        assertThat(rowPort.query?.view).isEqualTo(BidNoticeListView.ALL)
        assertThat(
            result.items
                .single()
                .row
                ?.bidClsfcNo,
        ).isEqualTo("2")
        assertThat(
            result.items
                .single()
                .row
                ?.knownClassificationCount,
        ).isEqualTo(3)
        assertThat(
            result.items
                .single()
                .row
                ?.baseAmount,
        ).isNull()
        assertThat(result.items.single().baseAmountPublicationStatus)
            .isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(
            result.items
                .single()
                .baseAmountCollectionState
                ?.status,
        ).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
        assertThat(
            result.items
                .single()
                .baseAmountCollectionState
                ?.reasonCode,
        ).isEqualTo(BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING)
        assertThat(
            result.items
                .single()
                .baseAmountCollectionState
                ?.freshness,
        ).isEqualTo(BidNoticeSectionFreshness.NO_SUCCESS)
    }

    @Test
    @DisplayName("금액이 없어도 정상 확인과 수집 실패를 서로 다른 상태로 반환한다")
    fun getBidNotices_missingAmount_distinguishesUnpublishedFromCollectionFailure() {
        val notice = summaryReadModel(20L)
        val rowPort =
            FakePublicBidNoticeListRowQueryPort(
                PublicBidNoticeListRowPageReadModel(
                    items = listOf(PublicBidNoticeListRowReadModel(notice, "1", 1, null)),
                    page = 0,
                    size = 20,
                    totalElements = 1,
                ),
            )
        val successfulFacts =
            factsReadModel(20L).copy(
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                        currentAttemptMatchesContent = true,
                        lastSuccessfulAt = OffsetDateTime.parse("2026-08-20T10:00:00+09:00"),
                    ),
            )
        val failedFacts =
            factsReadModel(20L).copy(
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                    ),
            )

        val unpublished =
            service(FakeBidNoticeQueryPort(), facts = successfulFacts, rowPort = rowPort)
                .getBidNotices(
                    BidNoticeListQuery(view = BidNoticeListView.ALL),
                ).items
                .single()
        val failed =
            service(FakeBidNoticeQueryPort(), facts = failedFacts, rowPort = rowPort)
                .getBidNotices(
                    BidNoticeListQuery(view = BidNoticeListView.ALL),
                ).items
                .single()

        assertThat(unpublished.row?.baseAmount).isNull()
        assertThat(unpublished.baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(unpublished.baseAmountCollectionState?.status)
            .isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(unpublished.baseAmountCollectionState?.reasonCode)
            .isEqualTo(BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED)
        assertThat(unpublished.baseAmountCollectionState?.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)

        assertThat(failed.row?.baseAmount).isNull()
        assertThat(failed.baseAmountPublicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(failed.baseAmountCollectionState?.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(failed.baseAmountCollectionState?.reasonCode)
            .isEqualTo(BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED)
        assertThat(failed.baseAmountCollectionState?.freshness).isEqualTo(BidNoticeSectionFreshness.NO_SUCCESS)
    }

    @Test
    @DisplayName("분류 행 목록은 마지막 정상 표시값과 현재 수집 진행 상태를 분리해 반환한다")
    fun getBidNotices_rowView_projectsPublishedRestrictionsAndCurrentCollectionState() {
        val notice =
            summaryReadModel(20L).copy(
                baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
                participationRegionPublishedStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                licenseLimitPublishedStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
            )
        val rowPort =
            FakePublicBidNoticeListRowQueryPort(
                PublicBidNoticeListRowPageReadModel(
                    items = listOf(PublicBidNoticeListRowReadModel(notice, "1", 1, 10_000L)),
                    page = 0,
                    size = 20,
                    totalElements = 1,
                ),
            )
        val processingFacts =
            factsReadModel(20L).copy(
                participationRegionCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING,
                        lastSuccessfulAt = OffsetDateTime.parse("2026-08-20T10:00:00+09:00"),
                    ),
                licenseLimitCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING,
                        lastSuccessfulAt = OffsetDateTime.parse("2026-08-20T10:00:00+09:00"),
                    ),
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING,
                        lastSuccessfulAt = OffsetDateTime.parse("2026-08-20T10:00:00+09:00"),
                    ),
            )
        val result =
            service(FakeBidNoticeQueryPort(), facts = processingFacts, rowPort = rowPort).getBidNotices(
                BidNoticeListQuery(view = BidNoticeListView.ALL),
            )

        assertThat(result.items.single().participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS)
        assertThat(result.items.single().licenseLimitStatus).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(result.items.single().baseAmountPublicationStatus)
            .isEqualTo(BidNoticeBaseAmountPublicationStatus.PUBLISHED)
        assertThat(
            result.items
                .single()
                .row
                ?.baseAmount
                ?.longValue(),
        ).isEqualTo(10_000L)
        assertThat(
            result.items
                .single()
                .baseAmountCollectionState
                ?.status,
        ).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
        assertThat(
            result.items
                .single()
                .baseAmountCollectionState
                ?.freshness,
        ).isEqualTo(BidNoticeSectionFreshness.STALE)
        assertThat(
            result.items
                .single()
                .participationRegionCollectionState
                ?.status,
        ).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
        assertThat(
            result.items
                .single()
                .participationRegionCollectionState
                ?.freshness,
        ).isEqualTo(BidNoticeSectionFreshness.STALE)
        assertThat(
            result.items
                .single()
                .licenseLimitCollectionState
                ?.status,
        ).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
    }

    @Test
    @DisplayName("분류 행 기초금액 수집 완료·부분 실패·실패 시에도 마지막 정상 금액을 보존한다")
    fun getBidNotices_rowView_preservesBaseAmountAcrossTerminalCollectionStates() {
        val notice =
            summaryReadModel(20L).copy(
                baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            )
        val rowPort =
            FakePublicBidNoticeListRowQueryPort(
                PublicBidNoticeListRowPageReadModel(
                    items = listOf(PublicBidNoticeListRowReadModel(notice, "1", 1, 10_000L)),
                    page = 0,
                    size = 20,
                    totalElements = 1,
                ),
            )

        data class TerminalStateExpectation(
            val sourceJobStatus: NaraSourcePayloadJobStatus,
            val currentAttemptMatchesContent: Boolean,
            val expectedStatus: BidNoticeSectionCollectionStatus,
            val expectedReasonCode: BidNoticeSectionCollectionReasonCode,
            val expectedFreshness: BidNoticeSectionFreshness,
        )

        val terminalStates =
            listOf(
                TerminalStateExpectation(
                    NaraSourcePayloadJobStatus.PROCESSED,
                    currentAttemptMatchesContent = true,
                    BidNoticeSectionCollectionStatus.SUCCEEDED,
                    BidNoticeSectionCollectionReasonCode.COLLECTION_COMPLETED,
                    BidNoticeSectionFreshness.CURRENT,
                ),
                TerminalStateExpectation(
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                    currentAttemptMatchesContent = false,
                    BidNoticeSectionCollectionStatus.PARTIALLY_FAILED,
                    BidNoticeSectionCollectionReasonCode.ITEM_PROCESSING_PARTIALLY_FAILED,
                    BidNoticeSectionFreshness.STALE,
                ),
                TerminalStateExpectation(
                    NaraSourcePayloadJobStatus.FAILED,
                    currentAttemptMatchesContent = false,
                    BidNoticeSectionCollectionStatus.FAILED,
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED,
                    BidNoticeSectionFreshness.STALE,
                ),
            )

        terminalStates.forEach { expectation ->
            val facts =
                factsReadModel(20L).copy(
                    baseAmountCollectionFacts =
                        BidNoticeSectionCollectionFacts(
                            requestExists = true,
                            sourceJobStatus = expectation.sourceJobStatus,
                            currentAttemptMatchesContent = expectation.currentAttemptMatchesContent,
                            lastSuccessfulAt = OffsetDateTime.parse("2026-08-20T10:00:00+09:00"),
                        ),
                )
            val result =
                service(FakeBidNoticeQueryPort(), facts = facts, rowPort = rowPort).getBidNotices(
                    BidNoticeListQuery(view = BidNoticeListView.RESULT),
                )

            assertThat(result.items.single().baseAmountPublicationStatus)
                .isEqualTo(BidNoticeBaseAmountPublicationStatus.PUBLISHED)
            assertThat(
                result.items
                    .single()
                    .row
                    ?.baseAmount
                    ?.longValue(),
            ).isEqualTo(10_000L)
            assertThat(
                result.items
                    .single()
                    .baseAmountCollectionState
                    ?.status,
            ).isEqualTo(expectation.expectedStatus)
            assertThat(
                result.items
                    .single()
                    .baseAmountCollectionState
                    ?.reasonCode,
            ).isEqualTo(expectation.expectedReasonCode)
            assertThat(
                result.items
                    .single()
                    .baseAmountCollectionState
                    ?.freshness,
            ).isEqualTo(expectation.expectedFreshness)
        }
    }

    @Test
    @DisplayName("상세 조회 id를 persistence port에 전달하고 섹션 결과로 변환한다")
    fun getBidNotice_existingDetail_returnsSectionResult() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L))
        val service = service(port, factsReadModel(100L))

        val result = service.getBidNotice(BidNoticeDetailQuery(id = 100L))

        assertThat(port.detailQuery).isEqualTo(BidNoticeDetailPortQuery(id = 100L))
        assertThat(result.id).isEqualTo(100L)
        assertThat(result.classificationContext.scope.name).isEqualTo("NOTICE")
        assertThat(result.classificationContext.selectedBidClsfcNo).isNull()
        assertThat(result.classificationContext.knownClassificationCount).isZero()
        assertThat(result.classificationContext.classifications).isEmpty()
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
    fun getBidNotice_siteExplanationSeparatesSourceNoFromUnknown() {
        val unknown =
            service(FakeBidNoticeQueryPort(detailResult = detailReadModel(100L)), factsReadModel(100L))
                .getBidNotice(BidNoticeDetailQuery(id = 100L))
        assertThat(unknown.eligibility.siteExplanationRequirement.value).isNull()
        assertThat(unknown.eligibility.siteExplanationRequirement.availability.name).isEqualTo("UNKNOWN")
        assertThat(unknown.schedule.siteExplanationAvailability.name).isEqualTo("UNKNOWN")

        val no = detailReadModel(100L).copy(siteExplanationSourceYn = false, siteExplanationObserved = true)
        val result =
            service(FakeBidNoticeQueryPort(detailResult = no), factsReadModel(100L))
                .getBidNotice(BidNoticeDetailQuery(id = 100L))
        assertThat(result.eligibility.siteExplanationRequirement.value).isFalse()
        assertThat(result.eligibility.siteExplanationRequirement.availability.name).isEqualTo("PROVIDED")
        assertThat(result.schedule.siteExplanationAvailability.name).isEqualTo("NOT_PROVIDED")
    }

    @Test
    @DisplayName("미공개 상세는 catalog와 상세 facts를 읽기 전에 C003으로 거부한다")
    fun getBidNotice_unpublished_rejectsBeforeDetailReads() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L))
        val service = service(port = port, published = false)

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 100L)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
        assertThat(port.detailQuery).isNull()
    }

    @Test
    @DisplayName("관리자 상세는 사용자 공개 전 공고도 조회한다")
    fun getAdminBidNotice_unpublished_returnsDetail() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L))
        val service = service(port = port, facts = factsReadModel(100L), published = false)

        val result = service.getAdminBidNotice(BidNoticeDetailQuery(id = 100L))

        assertThat(port.detailQuery).isEqualTo(BidNoticeDetailPortQuery(id = 100L))
        assertThat(result.id).isEqualTo(100L)
    }

    @Test
    @DisplayName("물품 상세의 선택 분류와 숫자 의미로 정렬된 전체 분류 catalog를 함께 반환한다")
    fun getBidNotice_selectedGoodsClassification_returnsSelectionAndWholeCatalog() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L, bidType = BidType.GOODS))
        val service =
            service(
                port = port,
                facts = factsReadModel(100L, BidType.GOODS),
                bidType = BidType.GOODS,
                classificationNos = arrayOf("10", "2", "1"),
            )

        val result = service.getBidNotice(BidNoticeDetailQuery(id = 100L, bidClsfcNo = "10"))

        assertThat(result.header.noticeName).isEqualTo("대전보건대학교 혁신지원사업 학과 환경개선공사")
        assertThat(result.classificationContext.scope.name).isEqualTo("CLASSIFICATION")
        assertThat(result.classificationContext.selectedBidClsfcNo).isEqualTo("10")
        assertThat(result.classificationContext.knownClassificationCount).isEqualTo(3)
        assertThat(result.classificationContext.classifications.map { it.bidClsfcNo }).containsExactly("1", "2", "10")
    }

    @Test
    @DisplayName("물품 상세은 분류가 0개 또는 1개여도 query 생략 시 임의 선택하지 않는다")
    fun getBidNotice_goodsWithoutClassificationQuery_neverSelectsFirstClassification() {
        listOf(emptyArray(), arrayOf("1")).forEach { classificationNos ->
            val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L, bidType = BidType.GOODS))
            val service =
                service(
                    port = port,
                    facts = factsReadModel(100L, BidType.GOODS),
                    bidType = BidType.GOODS,
                    classificationNos = classificationNos,
                )

            val result = service.getBidNotice(BidNoticeDetailQuery(id = 100L))

            assertThat(result.classificationContext.scope.name).isEqualTo("CLASSIFICATION")
            assertThat(result.classificationContext.selectedBidClsfcNo).isNull()
            assertThat(result.classificationContext.knownClassificationCount).isEqualTo(classificationNos.size)
            assertThat(result.classificationContext.classifications.map { it.bidClsfcNo })
                .containsExactly(*classificationNos)
        }
    }

    @Test
    @DisplayName("상세 조회 대상이 없으면 404 MateException으로 변환한다")
    fun getBidNotice_missingDetail_throwsNotFound() {
        val port = FakeBidNoticeQueryPort(detailResult = null)
        val service = service(port)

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
        val service = service(port)

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 101L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @Test
    @DisplayName("상세와 분류 catalog의 공고 ID가 다르면 identity guard에서 C006으로 중단한다")
    fun getBidNotice_detailAndCatalogIdMismatch_throwsConsistencyError() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 101L))
        val service = service(port, factsReadModel(100L))

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 100L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(it.message).contains("공고 상세와 분류 목록의 identity가 일치하지 않습니다. id=100")
            }
    }

    @Test
    @DisplayName("상세와 분류 catalog의 업무유형이 다르면 identity guard에서 C006으로 중단한다")
    fun getBidNotice_detailAndCatalogBusinessTypeMismatch_throwsConsistencyError() {
        val port = FakeBidNoticeQueryPort(detailResult = detailReadModel(id = 100L, bidType = BidType.SERVICE))
        val service =
            service(
                port = port,
                facts = factsReadModel(100L, BidType.GOODS),
                bidType = BidType.GOODS,
                classificationNos = arrayOf("1"),
            )

        assertThatThrownBy { service.getBidNotice(BidNoticeDetailQuery(id = 100L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(it.message).contains("공고 상세와 분류 목록의 identity가 일치하지 않습니다. id=100")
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

    private class FakePublicBidNoticeListRowQueryPort(
        private val result: PublicBidNoticeListRowPageReadModel =
            PublicBidNoticeListRowPageReadModel(emptyList(), 0, 20, 0),
    ) : PublicBidNoticeListRowQueryPort {
        var query: PublicBidNoticeListRowPageQuery? = null

        override fun findPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel {
            this.query = query
            return result
        }
    }

    private class FakeAdminBidNoticeFactsPort(
        private val facts: BidNoticeDisplayFactsReadModel? = null,
    ) : BidNoticeDisplayFactsPort {
        override fun findDisplayFactsByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, BidNoticeDisplayFactsReadModel> =
            facts?.takeIf { it.bidNoticeId in bidNoticeIds }?.let { mapOf(it.bidNoticeId to it) }.orEmpty()
    }

    private fun service(
        port: BidNoticeQueryPort,
        facts: BidNoticeDisplayFactsReadModel? = null,
        bidType: BidType = BidType.CONSTRUCTION,
        classificationNos: Array<String> = emptyArray(),
        rowPort: PublicBidNoticeListRowQueryPort = FakePublicBidNoticeListRowQueryPort(),
        published: Boolean = true,
    ): BidNoticeQueryService {
        val catalogPort =
            BidNoticeClassificationCatalogQueryPort { bidNoticeId ->
                BidNoticeClassificationCatalogReadModel(
                    bidNoticeId = bidNoticeId,
                    businessType = bidType,
                    items =
                        classificationNos.mapIndexed { index, value ->
                            BidNoticeClassificationCatalogReadModel.Item(
                                bidClsfcNo = value,
                                observedAt = OffsetDateTime.parse("2026-08-18T10:00:00+09:00").plusMinutes(index.toLong()),
                            )
                        },
                )
            }
        return BidNoticeQueryService(
            port,
            rowPort,
            FakeAdminBidNoticeFactsPort(facts),
            PublicBidNoticeListRowProjector(),
            BidNoticeClassificationSelectionResolver(
                catalogPort,
                BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published }),
            ),
            FIXED_CLOCK,
        )
    }

    private fun factsReadModel(
        id: Long,
        bidType: BidType = BidType.CONSTRUCTION,
    ) = BidNoticeDisplayFactsReadModel(
        bidNoticeId = id,
        bidType = bidType,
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
                    rebidNo = "000",
                    status = BidNoticeResultStatus.AWARDED,
                    plannedOpenAt = LocalDateTime.of(2026, 7, 1, 11, 0),
                    actualOpenAt = LocalDateTime.of(2026, 7, 1, 11, 5),
                    winnerName = "주식회사 메이트",
                    successfulBidAmount = BigDecimal("78000000"),
                    successfulBidRate = BigDecimal("88.123"),
                    participantCount = 12,
                ),
        )

    private fun detailReadModel(
        id: Long,
        bidType: BidType = BidType.CONSTRUCTION,
    ): BidNoticeDetailReadModel =
        BidNoticeDetailReadModel(
            id = id,
            bidNtceNo = "R25BK01252718",
            bidNtceOrd = "00",
            noticeName = "대전보건대학교 혁신지원사업 학과 환경개선공사",
            bidType = bidType,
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
