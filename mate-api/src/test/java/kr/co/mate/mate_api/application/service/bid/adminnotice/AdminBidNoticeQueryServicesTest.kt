package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventPageReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventQueryPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditTargetType
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryFacts
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentOperationJobs
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.toPageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class AdminBidNoticeQueryServicesTest {
    @Test
    @DisplayName("관리자 목록은 빈 row page에서 batch 조회를 생략하고 page metadata를 보존한다")
    fun listQuery_emptyRowPage_skipsBatchLookup() {
        val rowQuery = mock(AdminBidNoticeListRowQueryPort::class.java)
        val facts = mock(AdminBidNoticeFactsPort::class.java)
        val summaries = mock(AdminBidNoticeBaseAmountSummaryPort::class.java)
        `when`(rowQuery.findPage(anyRowPageQuery()))
            .thenReturn(AdminBidNoticeListRowPageReadModel(emptyList(), 2, 20, 40))
        val service = listService(rowQuery, facts, summaries)

        val result = service.getBidNotices(AdminBidNoticeListQuery(BidNoticeListQuery()))

        assertThat(result.items).isEmpty()
        assertThat(result.page).isEqualTo(2)
        assertThat(result.totalElements).isEqualTo(40)
        verifyNoInteractions(facts)
        verifyNoInteractions(summaries)
    }

    @Test
    @DisplayName("관리자 목록은 distinct 공고 facts와 summary를 한 번 조회해 sibling에서 management를 재사용한다")
    fun listQuery_siblingRows_reuseNoticeManagementAndPreserveRowPage() {
        val rowQuery = mock(AdminBidNoticeListRowQueryPort::class.java)
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        val summaryPort = mock(AdminBidNoticeBaseAmountSummaryPort::class.java)
        val summaryProjector = spy(AdminBidNoticeBaseAmountSummaryProjector())
        val notice17Summary = summaryFacts(17L, 2, 2, 100L, 200L)
        val notice18Summary = summaryFacts(18L, 0, 0, null, null)
        `when`(rowQuery.findPage(anyRowPageQuery()))
            .thenReturn(
                AdminBidNoticeListRowPageReadModel(
                    listOf(row(17L, "1", 2, 100L), row(17L, "2", 2, 200L), row(18L, null, 0, null)),
                    page = 1,
                    size = 3,
                    totalElements = 5,
                ),
            )
        `when`(factsPort.findByBidNoticeIds(setOf(17L, 18L)))
            .thenReturn(mapOf(17L to healthyFacts(17L), 18L to healthyFacts(18L)))
        `when`(summaryPort.findByBidNoticeIds(setOf(17L, 18L)))
            .thenReturn(mapOf(17L to notice17Summary, 18L to notice18Summary))
        val service = listService(rowQuery, factsPort, summaryPort, summaryProjector)

        val result = service.getBidNotices(AdminBidNoticeListQuery(BidNoticeListQuery()))

        val item = result.items.first()
        assertThat(result.items.map { it.row.bidClsfcNo }).containsExactly("1", "2", null)
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(3)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.items[0].admin).isSameAs(result.items[1].admin)
        assertThat(item.notice.id).isEqualTo(17L)
        assertThat(item.admin.dataQualityStatus.name).isEqualTo("HEALTHY")
        assertThat(item.admin.qualityIssueCount).isZero()
        assertThat(item.admin.userPublished).isTrue()
        assertThat(item.admin.displayState.licenseLimit.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.participationRegion.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.baseAmount.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.aValue.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.purchaseItem.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.bidResult.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(item.admin.displayState.bidResult.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
        assertThat(item.admin.displayState.bidResultCompleteness).isEqualTo(BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE)
        assertThat(item.admin.displayState.projectAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(item.admin.displayState.pureConstructionCostAvailability).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
        assertThat(item.admin.revision).isEqualTo("17:${UPDATED_AT.toInstant().toEpochMilli()}")
        assertThat(item.admin.availableActions.map { it.name }).containsExactly(
            "RECOLLECT_PURCHASE_ITEMS",
            "RECOLLECT_BASE_AMOUNT",
            "RECOLLECT_A_VALUE",
        )
        verify(factsPort).findByBidNoticeIds(setOf(17L, 18L))
        verify(summaryPort).findByBidNoticeIds(setOf(17L, 18L))
        verify(summaryProjector).project(notice17Summary)
        verify(summaryProjector).project(notice18Summary)
    }

    @Test
    @DisplayName("관리자 row page의 active 공고 facts가 누락되면 부분 응답 대신 C006으로 중단한다")
    fun listQuery_missingFacts_rejectsInconsistentPage() {
        val rowQuery = mock(AdminBidNoticeListRowQueryPort::class.java)
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        `when`(rowQuery.findPage(anyRowPageQuery()))
            .thenReturn(AdminBidNoticeListRowPageReadModel(listOf(row(18L, null, 0, null)), 0, 20, 1))
        `when`(factsPort.findByBidNoticeIds(setOf(18L))).thenReturn(emptyMap())

        assertThatThrownBy { listService(rowQuery, factsPort).getBidNotices(AdminBidNoticeListQuery(BidNoticeListQuery())) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @Test
    @DisplayName("관리자 row page의 기초금액 summary가 누락되면 부분 응답 대신 C006으로 중단한다")
    fun listQuery_missingBaseAmountSummary_rejectsInconsistentPage() {
        val rowQuery = mock(AdminBidNoticeListRowQueryPort::class.java)
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        val summaryPort = mock(AdminBidNoticeBaseAmountSummaryPort::class.java)
        `when`(rowQuery.findPage(anyRowPageQuery()))
            .thenReturn(AdminBidNoticeListRowPageReadModel(listOf(row(18L, null, 0, null)), 0, 20, 1))
        `when`(factsPort.findByBidNoticeIds(setOf(18L))).thenReturn(mapOf(18L to healthyFacts(18L)))
        `when`(summaryPort.findByBidNoticeIds(setOf(18L))).thenReturn(emptyMap())

        assertThatThrownBy {
            listService(rowQuery, factsPort, summaryPort).getBidNotices(AdminBidNoticeListQuery(BidNoticeListQuery()))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    @DisplayName("관리자 facts와 기초금액 summary의 공고 유형이 다르면 C006으로 중단한다")
    fun listQuery_summaryBidTypeMismatch_rejectsInconsistentPage() {
        val rowQuery = mock(AdminBidNoticeListRowQueryPort::class.java)
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        val summaryPort = mock(AdminBidNoticeBaseAmountSummaryPort::class.java)
        `when`(rowQuery.findPage(anyRowPageQuery()))
            .thenReturn(AdminBidNoticeListRowPageReadModel(listOf(row(18L, null, 0, null)), 0, 20, 1))
        `when`(factsPort.findByBidNoticeIds(setOf(18L))).thenReturn(mapOf(18L to healthyFacts(18L)))
        `when`(summaryPort.findByBidNoticeIds(setOf(18L)))
            .thenReturn(mapOf(18L to summaryFacts(18L, 0, 0, null, null).copy(bidType = BidType.SERVICE)))

        assertThatThrownBy {
            listService(rowQuery, factsPort, summaryPort).getBidNotices(AdminBidNoticeListQuery(BidNoticeListQuery()))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    @DisplayName("관리자 목록 조회는 repeatable read transaction 계약을 유지한다")
    fun listQuery_transaction_preservesRepeatableRead() {
        val annotation =
            AdminBidNoticeListQueryService::class.java.getAnnotation(
                org.springframework.transaction.annotation.Transactional::class.java,
            )

        assertThat(annotation.readOnly).isTrue()
        assertThat(annotation.isolation).isEqualTo(org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    }

    @Test
    @DisplayName("관리 요약은 잘못된 ID와 없는 active 공고를 서로 다른 오류 계약으로 처리한다")
    fun managementQuery_invalidAndMissingNotice_returnsContractErrors() {
        val facts = mock(AdminBidNoticeFactsPort::class.java)
        val service =
            AdminBidNoticeManagementQueryService(
                facts,
                AdminBidNoticeQualityProjector(),
                AdminBidNoticeActionPolicy(),
                AdminBidNoticeRevisionPolicy(),
            )
        `when`(facts.findByBidNoticeId(17L)).thenReturn(null)

        assertThatThrownBy { service.getManagementSummary(AdminBidNoticeManagementQuery(0L)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE) }
        assertThatThrownBy { service.getManagementSummary(AdminBidNoticeManagementQuery(17L)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND) }
        verify(facts).findByBidNoticeId(17L)
    }

    @Test
    @DisplayName("관리 요약은 현재 품질과 수집 시각을 한 revision으로 반환한다")
    fun managementQuery_activeNotice_returnsCurrentSummary() {
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        `when`(factsPort.findByBidNoticeId(19L)).thenReturn(healthyFacts(19L))
        val service =
            AdminBidNoticeManagementQueryService(
                factsPort,
                AdminBidNoticeQualityProjector(),
                AdminBidNoticeActionPolicy(),
                AdminBidNoticeRevisionPolicy(),
            )

        val result = service.getManagementSummary(AdminBidNoticeManagementQuery(19L))

        assertThat(result.bidNoticeId).isEqualTo(19L)
        assertThat(result.dataQualityStatus.name).isEqualTo("HEALTHY")
        assertThat(result.latestCollectionRunId).isEqualTo(900L)
        assertThat(result.userPublished).isTrue()
        assertThat(result.revision).isEqualTo("19:${UPDATED_AT.toInstant().toEpochMilli()}")
    }

    @Test
    @DisplayName("품질 조회는 없는 active 공고를 조회 facts 없이 404 계약으로 처리한다")
    fun qualityQuery_missingNotice_returnsNotFound() {
        val facts = mock(AdminBidNoticeFactsPort::class.java)
        `when`(facts.findByBidNoticeId(18L)).thenReturn(null)
        val service =
            AdminBidNoticeQualityQueryService(
                facts,
                AdminBidNoticeQualityProjector(),
                AdminBidNoticeRevisionPolicy(),
            )

        assertThatThrownBy { service.getQualityIssues(AdminBidNoticeQualityQuery(18L)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND) }
        verify(facts).findByBidNoticeId(18L)
    }

    @Test
    @DisplayName("품질 조회는 projector 결과와 공고 revision을 함께 반환한다")
    fun qualityQuery_activeNotice_returnsProjectedIssuesAndRevision() {
        val factsPort = mock(AdminBidNoticeFactsPort::class.java)
        val incomplete = healthyFacts(20L).copy(contractMethod = null)
        `when`(factsPort.findByBidNoticeId(20L)).thenReturn(incomplete)
        val service =
            AdminBidNoticeQualityQueryService(
                factsPort,
                AdminBidNoticeQualityProjector(),
                AdminBidNoticeRevisionPolicy(),
            )

        val result = service.getQualityIssues(AdminBidNoticeQualityQuery(20L))

        assertThat(result.issueCount).isEqualTo(1)
        assertThat(
            result.issues
                .single()
                .code.name,
        ).isEqualTo("CONTRACT_METHOD_MISSING")
        assertThat(result.revision).isEqualTo("20:${UPDATED_AT.toInstant().toEpochMilli()}")
    }

    @Test
    @DisplayName("감사 조회는 잘못된 page와 size를 query port 호출 전에 거부한다")
    fun auditQuery_invalidPage_rejectsBeforePersistence() {
        val queryPort = mock(AdminAuditEventQueryPort::class.java)
        val service = AdminBidNoticeAuditEventQueryService(queryPort)

        assertThatThrownBy { service.getAuditEvents(AdminBidNoticeAuditEventQuery(1L, page = -1, size = 20)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE) }
        assertThatThrownBy { service.getAuditEvents(AdminBidNoticeAuditEventQuery(1L, page = 0, size = 101)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE) }
        verifyNoInteractions(queryPort)
    }

    @Test
    @DisplayName("감사 조회는 active 공고의 이벤트 enum과 페이지 메타데이터를 공개 계약으로 변환한다")
    fun auditQuery_activeNotice_mapsStoredEvents() {
        val queryPort = mock(AdminAuditEventQueryPort::class.java)
        val occurredAt = OffsetDateTime.parse("2026-08-14T09:10:00+09:00")
        val commandId = UUID.fromString("00000000-0000-0000-0000-000000000091")
        `when`(queryPort.existsActiveBidNotice(21L)).thenReturn(true)
        `when`(
            queryPort.findPage(
                kr.co.mate.mate_api.application.port.out.adminaudit
                    .AdminAuditEventPageQuery(21L, 1, 20),
            ),
        ).thenReturn(
            AdminAuditEventPageReadModel(
                listOf(
                    AdminAuditEventReadModel(
                        71L,
                        AdminAuditAction.RECOLLECT_BASE_AMOUNT,
                        commandId,
                        AdminAuditTargetType.BID_NOTICE,
                        21L,
                        "admin@example.com",
                        3L,
                        AdminAuditResult.FAILED,
                        "수집 실패",
                        "NARA_TIMEOUT",
                        occurredAt,
                    ),
                ),
                1,
                20,
                21,
            ),
        )

        val result = AdminBidNoticeAuditEventQueryService(queryPort).getAuditEvents(AdminBidNoticeAuditEventQuery(21L, 1, 20))

        assertThat(result.totalElements).isEqualTo(21)
        assertThat(result.totalPages).isEqualTo(2)
        assertThat(result.hasNext).isFalse()
        val item = result.items.single()
        assertThat(item.action.name).isEqualTo("RECOLLECT_BASE_AMOUNT")
        assertThat(item.manualExecutionId).isEqualTo(commandId)
        assertThat(item.result.name).isEqualTo("FAILED")
        assertThat(item.errorCode).isEqualTo("NARA_TIMEOUT")
    }

    @Test
    @DisplayName("감사 조회는 잘못된 ID와 없는 공고를 이벤트 조회 전에 거부한다")
    fun auditQuery_invalidOrMissingNotice_rejectsBeforePageLookup() {
        val queryPort = mock(AdminAuditEventQueryPort::class.java)
        val service = AdminBidNoticeAuditEventQueryService(queryPort)
        `when`(queryPort.existsActiveBidNotice(22L)).thenReturn(false)

        assertThatThrownBy { service.getAuditEvents(AdminBidNoticeAuditEventQuery(0L)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE) }
        assertThatThrownBy { service.getAuditEvents(AdminBidNoticeAuditEventQuery(22L)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND) }
    }

    private fun listService(
        rowQuery: AdminBidNoticeListRowQueryPort,
        facts: AdminBidNoticeFactsPort,
        summaries: AdminBidNoticeBaseAmountSummaryPort = baseAmountSummaryPort(),
        summaryProjector: AdminBidNoticeBaseAmountSummaryProjector = AdminBidNoticeBaseAmountSummaryProjector(),
    ) = AdminBidNoticeListQueryService(
        rowQuery,
        facts,
        summaries,
        summaryProjector,
        AdminBidNoticeListManagementProjector(
            AdminBidNoticeQualityProjector(),
            AdminBidNoticeActionPolicy(),
            AdminBidNoticeRevisionPolicy(),
        ),
        AdminBidNoticeListRowProjector(),
        CLOCK,
    )

    private fun baseAmountSummaryPort() =
        AdminBidNoticeBaseAmountSummaryPort { bidNoticeIds ->
            bidNoticeIds.associateWith { id ->
                AdminBidNoticeBaseAmountSummaryFacts(
                    bidNoticeId = id,
                    bidType = BidType.GOODS,
                    knownClassificationCount = 0,
                    providedValueCount = 0,
                    minBaseAmount = null,
                    maxBaseAmount = null,
                    lastCompleteSnapshotAt = null,
                    lastCompleteSourcePayloadId = null,
                )
            }
        }

    private fun notice(id: Long) =
        BidNoticeSummaryReadModel(
            id = id,
            bidNtceNo = "R26BK$id",
            bidNtceOrd = "000",
            noticeName = "관리자 조회 공고 $id",
            bidType = BidType.GOODS,
            status = BidNoticeStatus.NORMAL,
            noticeAgencyName = "발주기관",
            demandAgencyName = "수요기관",
            bidBeginAt = null,
            bidCloseAt = null,
            openAt = null,
            budgetAmount = null,
            estimatedPrice = null,
            basePrice = null,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            lowerBoundRate = null,
        )

    private fun row(
        id: Long,
        bidClsfcNo: String?,
        count: Int,
        baseAmount: Long?,
    ) = AdminBidNoticeListRowReadModel(
        notice = notice(id),
        bidClsfcNo = bidClsfcNo,
        observedAt = bidClsfcNo?.let { UPDATED_AT.minusDays(1) },
        knownClassificationCount = count,
        baseAmount = baseAmount?.toBigDecimal(),
    )

    private fun summaryFacts(
        id: Long,
        count: Int,
        providedCount: Int,
        min: Long?,
        max: Long?,
    ) = AdminBidNoticeBaseAmountSummaryFacts(
        bidNoticeId = id,
        bidType = BidType.GOODS,
        knownClassificationCount = count,
        providedValueCount = providedCount,
        minBaseAmount = min?.toBigDecimal(),
        maxBaseAmount = max?.toBigDecimal(),
        lastCompleteSnapshotAt = UPDATED_AT,
        lastCompleteSourcePayloadId = 1L,
    )

    private fun healthyFacts(id: Long): AdminBidNoticeFactsReadModel {
        val completeJobs = AdminBidNoticeCurrentOperationJobs(1, 0, 0, 0)
        return AdminBidNoticeFactsReadModel(
            bidNoticeId = id,
            bidType = BidType.GOODS,
            userPublished = true,
            noticePublishedAt = UPDATED_AT.minusDays(1),
            contractMethod = ContractMethod.GENERAL,
            estimatedPrice = 100L,
            vatAmount = 10L,
            updatedAt = UPDATED_AT,
            latestCollectionRunId = 900L,
            latestCollectionRunStatus = NaraCollectionRunStatus.COMPLETED,
            lastCollectedAt = UPDATED_AT.minusHours(2),
            lastEnrichedAt = UPDATED_AT.minusHours(1),
            currentRunOperationJobs = NaraCollectionRunOperation.entries.associateWith { completeJobs },
            participationRegionStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
            licenseLimitStatus = BidNoticeEnrichmentStatus.NO_ROWS,
            participationRegionCollectionFacts = successfulEnrichmentFacts(BidNoticeEnrichmentStatus.HAS_ROWS),
            licenseLimitCollectionFacts = successfulEnrichmentFacts(BidNoticeEnrichmentStatus.NO_ROWS),
            regionMappingReviewCount = 0,
            purchaseItemState = AdminBidNoticeCurrentFeatureState(false, NaraSourcePayloadJobStatus.PROCESSED),
            purchaseItemCollectionFacts = successfulEnrichmentFacts(BidNoticeEnrichmentStatus.HAS_ROWS),
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmountSourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            baseAmountCollectionFacts = successfulFacts(),
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            aValueSourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            aValueCollectionFacts = successfulFacts(),
            bidResultState = AdminBidNoticeCurrentFeatureState(false, NaraSourcePayloadJobStatus.PROCESSED),
            bidResultCollectionFacts = successfulFacts(),
            bidResultHasResults = true,
        )
    }

    private fun successfulFacts() =
        BidNoticeSectionCollectionFacts(
            requestExists = true,
            sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            currentAttemptMatchesContent = true,
            lastAttemptedAt = UPDATED_AT.minusHours(1),
            lastSuccessfulAt = UPDATED_AT.minusHours(1),
        )

    private fun successfulEnrichmentFacts(contentStatus: BidNoticeEnrichmentStatus) =
        successfulFacts().copy(
            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
            contentStatus = contentStatus,
        )

    private companion object {
        val CLOCK: Clock = Clock.fixed(OffsetDateTime.parse("2026-08-14T09:00:00Z").toInstant(), ZoneOffset.UTC)
        val UPDATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00Z")

        fun anyRowPageQuery(): AdminBidNoticeListRowPageQuery =
            org.mockito.ArgumentMatchers.any(AdminBidNoticeListRowPageQuery::class.java)
                ?: AdminBidNoticeListRowPageQuery(
                    noticeQuery = BidNoticeListQuery().toPageQuery(OffsetDateTime.parse("2026-08-14T09:00:00Z")),
                    adminQuery = AdminBidNoticeListQuery(BidNoticeListQuery()),
                )
    }
}
