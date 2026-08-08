package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminSort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureHistoryReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminPageReadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminPageReadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionJobAuditReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionPayloadAuditReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID
import java.util.function.Consumer

class BidNoticeBaseAmountAdminQueryServiceTest {
    @DisplayName("대상 목록은 필터 query를 그대로 전달하고 페이지와 기술 상태를 매핑한다")
    @Test
    fun findTargets_mapsPageAndTargetFields() {
        val fixture = Fixture()
        fixture.targetPage = BidNoticeBaseAmountCollectionTargetAdminPageReadResult(listOf(target()), 41)
        val query = targetPageQuery()

        val result = fixture.service.findTargets(query)

        assertThat(fixture.capturedTargetPageQuery).isEqualTo(query)
        assertThat(result.items.single().lastFailureCode).isEqualTo("NARA-500")
        assertThat(result.items.single().technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW)
        assertThat(result.totalPages).isEqualTo(3)
        assertThat(result.hasNext).isTrue()
    }

    @DisplayName("대상 상세는 최근 실패를 20건으로 제한하고 실패 감사 필드를 손실 없이 매핑한다")
    @Test
    fun findTarget_mapsRecentFailureAuditWithLimit() {
        val fixture = Fixture()
        fixture.target = target()
        fixture.failures = listOf(failure())

        val result =
            fixture.service.findTarget(
                BidNoticeBaseAmountCollectionTargetAdminDetailQuery(
                    BID_NOTICE_ID,
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                ),
            )

        assertThat(fixture.failureLimit).isEqualTo(20)
        assertThat(result.target.bidNtceNo).isEqualTo("R26BK001")
        assertThat(result.recentFailures.single().failureSource)
            .isEqualTo(BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB)
        assertThat(result.recentFailures.single().processingJobId).isEqualTo(901L)
    }

    @DisplayName("수동 요청 목록과 상세는 요청자, Job, 원문 감사 정보를 모두 매핑한다")
    @Test
    fun findRequestsAndDetail_mapsAllAuditFields() {
        val fixture = Fixture()
        val request = manualRequest()
        fixture.manualPage = BidNoticeBaseAmountManualCollectionAdminPageReadResult(listOf(request), 21)
        fixture.manualDetail =
            BidNoticeBaseAmountManualCollectionAdminDetailReadModel(
                request = request,
                job = jobAudit(),
                sourcePayload = payloadAudit(),
            )
        val query = manualPageQuery()

        val page = fixture.service.findRequests(query)
        val detail = fixture.service.findRequest(REQUEST_ID)

        assertThat(fixture.capturedManualPageQuery).isEqualTo(query)
        assertThat(page.totalPages).isEqualTo(2)
        assertThat(page.hasNext).isTrue()
        assertThat(page.items.single().requestedByPrincipal).isEqualTo("operator")
        assertThat(detail.idempotencyKey).isEqualTo("manual-idempotency")
        assertThat(detail.requestKey).isEqualTo("manual-request-key")
        assertThat(detail.job?.status).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(detail.job?.deletedAt).isEqualTo(DELETED_AT)
        assertThat(detail.sourcePayload?.manualCollectionRequestId).isEqualTo(REQUEST_ID)
        assertThat(detail.sourcePayload?.processingJobId).isEqualTo(901L)
    }

    @DisplayName("0 이하 ID는 C001, 존재하지 않는 대상과 수동 요청은 C003이다")
    @Test
    fun findDetails_invalidOrMissingIds_returnExactErrors() {
        val fixture = Fixture()

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            fixture.service.findRequest(0)
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            fixture.service.findTarget(
                BidNoticeBaseAmountCollectionTargetAdminDetailQuery(
                    0,
                    BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                ),
            )
        }
        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            fixture.service.findRequest(REQUEST_ID)
        }
        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            fixture.service.findTarget(
                BidNoticeBaseAmountCollectionTargetAdminDetailQuery(
                    BID_NOTICE_ID,
                    BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                ),
            )
        }
    }

    private class Fixture {
        var targetPage = BidNoticeBaseAmountCollectionTargetAdminPageReadResult(emptyList(), 0)
        var target: BidNoticeBaseAmountCollectionTargetAdminReadModel? = null
        var failures = emptyList<BidNoticeBaseAmountCollectionFailureHistoryReadModel>()
        var manualPage = BidNoticeBaseAmountManualCollectionAdminPageReadResult(emptyList(), 0)
        var manualDetail: BidNoticeBaseAmountManualCollectionAdminDetailReadModel? = null
        var capturedTargetPageQuery: BidNoticeBaseAmountCollectionTargetAdminPageQuery? = null
        var capturedManualPageQuery: BidNoticeBaseAmountManualCollectionAdminPageQuery? = null
        var failureLimit: Int? = null

        private val targetPort =
            object : BidNoticeBaseAmountCollectionTargetAdminQueryPort {
                override fun findPage(
                    query: BidNoticeBaseAmountCollectionTargetAdminPageQuery,
                ): BidNoticeBaseAmountCollectionTargetAdminPageReadResult {
                    capturedTargetPageQuery = query
                    return targetPage
                }

                override fun findTarget(
                    bidNoticeId: Long,
                    targetType: BidNoticeBaseAmountCollectionTargetType,
                ): BidNoticeBaseAmountCollectionTargetAdminReadModel? = target

                override fun findRecentFailures(
                    bidNoticeId: Long,
                    targetType: BidNoticeBaseAmountCollectionTargetType,
                    limit: Int,
                ): List<BidNoticeBaseAmountCollectionFailureHistoryReadModel> {
                    failureLimit = limit
                    return failures
                }
            }
        private val manualPort =
            object : BidNoticeBaseAmountManualCollectionAdminQueryPort {
                override fun findPage(
                    query: BidNoticeBaseAmountManualCollectionAdminPageQuery,
                ): BidNoticeBaseAmountManualCollectionAdminPageReadResult {
                    capturedManualPageQuery = query
                    return manualPage
                }

                override fun findDetail(requestId: Long): BidNoticeBaseAmountManualCollectionAdminDetailReadModel? = manualDetail
            }
        val service = BidNoticeBaseAmountAdminQueryService(targetPort, manualPort)
    }

    private fun targetPageQuery() =
        BidNoticeBaseAmountCollectionTargetAdminPageQuery(
            technicalStatus = BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW,
            businessStatus = null,
            targetType = null,
            bidNoticeNo = null,
            keyword = null,
            lastFailureFrom = null,
            lastFailureTo = null,
            page = 0,
            size = 20,
            sort = BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC,
        )

    private fun manualPageQuery() =
        BidNoticeBaseAmountManualCollectionAdminPageQuery(
            status = null,
            targetType = null,
            bidNoticeNo = null,
            keyword = null,
            requestedFrom = null,
            requestedTo = null,
            requestedBy = null,
            page = 0,
            size = 20,
            sort = BidNoticeBaseAmountManualCollectionAdminSort.CREATED_DESC,
        )

    private fun target() =
        BidNoticeBaseAmountCollectionTargetAdminReadModel(
            bidNoticeId = BID_NOTICE_ID,
            bidNtceNo = "R26BK001",
            bidNtceOrd = "000",
            bidNtceNm = "관리자 조회 테스트",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessStatus = "PUBLISHED",
            technicalStatus = BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW,
            consecutiveFailureCount = 4,
            technicalRetryAt = null,
            lastFailureAt = FAILED_AT,
            lastFailureCode = "NARA-500",
            lastFailureMessage = "나라장터 장애",
            needsReviewAt = FAILED_AT,
            lastResumedAt = null,
        )

    private fun failure() =
        BidNoticeBaseAmountCollectionFailureHistoryReadModel(
            failureEventId = 301L,
            requestKey = "failure-request-key",
            collectionRunId = 501L,
            failureSource = BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
            processingJobId = 901L,
            errorCode = "NORMALIZE-500",
            errorMessage = "정규화 실패",
            failedAt = FAILED_AT,
        )

    private fun manualRequest() =
        BidNoticeBaseAmountManualCollectionAdminReadModel(
            requestId = REQUEST_ID,
            manualExecutionId = UUID.fromString("7cbce20b-d61d-4e20-8097-85d5f081665d"),
            idempotencyKey = "manual-idempotency",
            bidNoticeId = BID_NOTICE_ID,
            bidNtceNo = "R26BK001",
            bidNtceOrd = "000",
            bidNtceNm = "관리자 조회 테스트",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
            collectionRunId = 501L,
            requestKey = "manual-request-key",
            processingJobId = 901L,
            processingStartedAt = CREATED_AT.plusMinutes(1),
            completedAt = CREATED_AT.plusMinutes(2),
            lastErrorCode = null,
            lastErrorMessage = null,
            requestedByPrincipal = "operator",
            requestedByOperatorId = 11L,
            createdAt = CREATED_AT,
        )

    private fun jobAudit() =
        BidNoticeBaseAmountManualCollectionJobAuditReadModel(
            jobId = 901L,
            requestKey = "manual-request-key",
            collectionRunId = 501L,
            status = NaraSourcePayloadJobStatus.PROCESSED,
            itemCount = 1,
            succeededItemCount = 1,
            failedItemCount = 0,
            excludedItemCount = 0,
            deletedAt = DELETED_AT,
        )

    private fun payloadAudit() =
        BidNoticeBaseAmountManualCollectionPayloadAuditReadModel(
            sourcePayloadId = 801L,
            requestKey = "manual-request-key",
            collectionRunId = 501L,
            processingJobId = 901L,
            manualCollectionRequestId = REQUEST_ID,
            deletedAt = DELETED_AT,
        )

    private fun assertError(
        expected: GlobalErrorCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy(block)
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { exception ->
                    assertThat((exception as MateException).errorCode).isEqualTo(expected)
                },
            )
    }

    private companion object {
        private const val BID_NOTICE_ID = 71L
        private const val REQUEST_ID = 81L
        private val CREATED_AT = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
        private val FAILED_AT = OffsetDateTime.parse("2026-07-29T10:05:00+09:00")
        private val DELETED_AT = OffsetDateTime.parse("2026-07-29T11:00:00+09:00")
    }
}
