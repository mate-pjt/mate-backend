package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailCandidate
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailSnapshotContext
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailSnapshotRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryTargetState
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetPage
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetRecord
import kr.co.mate.mate_api.application.service.bid.collectionrange.ingestionOnlyFence
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeResultDetailTargetServicesTest {
    private val clock = Clock.fixed(Instant.parse("2026-08-12T00:00:00Z"), ZoneOffset.UTC)

    @Test
    @DisplayName("summary 실행 증거가 없으면 0건 detail snapshot도 확정하지 않는다")
    fun create_noSummaryEvidence_throwsResourceConflict() {
        val port = FakeSnapshotPort(context())
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val exception = assertThrows<MateException> { service.create(1) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(port.insertedTargets).isNull()
    }

    @Test
    @DisplayName("recheck 0건 marker는 detail target 0건 snapshot을 정상 확정한다")
    fun create_zeroRecheckMarker_createsZeroTargetSnapshot() {
        val port = FakeSnapshotPort(context(recheckCount = 0))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val result = service.create(1)

        assertThat(result.selectedTargetCount).isZero()
        assertThat(result.duplicate).isFalse()
        assertThat(port.insertedTargets).isEmpty()
    }

    @Test
    @DisplayName("summary FAILED Job은 terminal이므로 성공 discovery로 detail target을 확정한다")
    fun create_failedSummaryJobWithDiscovery_createsTargets() {
        val port = FakeSnapshotPort(context(jobStatuses = listOf("FAILED"), discoveries = listOf(candidate())))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val result = service.create(1)

        assertThat(result.selectedTargetCount).isEqualTo(3)
        assertThat(port.insertedTargets).hasSize(3)
    }

    @Test
    @DisplayName("기존 marker 재호출은 target을 재선정하지 않고 저장 count를 반환한다")
    fun create_existingMarker_returnsStoredDuplicate() {
        val port = FakeSnapshotPort(context(existing = BidNoticeResultDetailSnapshotRecord(2)), stored = 2)
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val result = service.create(1)

        assertThat(result.selectedTargetCount).isEqualTo(2)
        assertThat(result.duplicate).isTrue()
        assertThat(port.insertedTargets).isNull()
    }

    @Test
    @DisplayName("recheck marker count와 summary target 수가 다르면 C006이다")
    fun create_recheckMarkerTargetMismatch_throwsInternalServerError() {
        val port = FakeSnapshotPort(context(recheckCount = 1))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val exception = assertThrows<MateException> { service.create(1) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("Window summary page 불변식 위반이 있으면 detail snapshot을 확정하지 않는다")
    fun create_incompleteWindowSummary_throwsResourceConflict() {
        val port = FakeSnapshotPort(context(jobStatuses = listOf("PROCESSED"), windowPageViolations = 1))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val exception = assertThrows<MateException> { service.create(1) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(port.insertedTargets).isNull()
    }

    @Test
    @DisplayName("detail target은 10000건까지 snapshot으로 확정한다")
    fun create_tenThousandDetailTargets_createsSnapshot() {
        val port = FakeSnapshotPort(context(jobStatuses = listOf("PROCESSED"), discoveries = candidates(10_000)))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val result = service.create(1)

        assertThat(result.selectedTargetCount).isEqualTo(10_000)
        assertThat(port.insertedTargets).hasSize(10_000)
    }

    @Test
    @DisplayName("재확인 공고 20건이 결과 여러 건으로 detail target 100건을 넘어도 snapshot을 확정한다")
    fun create_twentyNoticesWithManyResults_createsSnapshotOverOneHundred() {
        val discoveries =
            (1..20).flatMap { notice ->
                (1..3).map { result ->
                    BidNoticeResultDetailCandidate(
                        (notice * 10 + result).toLong(),
                        notice.toLong(),
                        "R26BK${notice.toString().padStart(8, '0')}",
                        "000",
                        BidType.CONSTRUCTION,
                        "UNSUCCESSFUL",
                        emptyMap(),
                    )
                }
            }
        val port = FakeSnapshotPort(context(jobStatuses = listOf("PROCESSED"), discoveries = discoveries))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val result = service.create(1)

        // 결과마다 개찰완료·유찰·재입찰 3개, 공고마다 복수예가 1개: 20 × (3 × 3 + 1) = 200
        assertThat(result.selectedTargetCount).isEqualTo(200)
        assertThat(port.insertedTargets).hasSize(200)
    }

    @Test
    @DisplayName("detail target이 10001건이면 일부를 자르지 않고 snapshot을 거부한다")
    fun create_tenThousandOneDetailTargets_throwsResourceConflict() {
        val port = FakeSnapshotPort(context(jobStatuses = listOf("PROCESSED"), discoveries = candidates(10_001)))
        val service =
            BidNoticeResultDetailTargetSnapshotService(port, BidNoticeResultDetailTargetSelectionPolicy(), clock, ingestionOnlyFence())

        val exception = assertThrows<MateException> { service.create(1) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(port.insertedTargets).isNull()
    }

    @Test
    @DisplayName("unresolved 조회는 limit+1로 읽고 targetId keyset cursor를 반환한다")
    fun find_moreThanLimit_returnsStableNextCursor() {
        val port = FakeUnresolvedPort(page(targets = listOf(unresolved(10), unresolved(20), unresolved(30)), marker = 3, count = 3))
        val service = BidNoticeResultUnresolvedTargetQueryService(port)

        val result = service.find(1, null, 2)

        assertThat(port.requestedLimit).isEqualTo(3)
        assertThat(result.targets.map { it.targetId }).containsExactly(10, 20)
        assertThat(result.nextAfterTargetId).isEqualTo(20)
        assertThat(result.hasNext).isTrue()
    }

    @Test
    @DisplayName("detail marker가 없으면 unresolved 조회를 허용하지 않는다")
    fun find_missingMarker_throwsResourceConflict() {
        val service = BidNoticeResultUnresolvedTargetQueryService(FakeUnresolvedPort(page(marker = null)))

        val exception = assertThrows<MateException> { service.find(1, null, 100) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("marker count와 저장 detail target 수가 다르면 C006이다")
    fun find_markerTargetCountMismatch_throwsInternalServerError() {
        val service = BidNoticeResultUnresolvedTargetQueryService(FakeUnresolvedPort(page(marker = 1, count = 0)))

        val exception = assertThrows<MateException> { service.find(1, null, 100) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("result binding인데 result identity가 없는 저장 target은 C006이다")
    fun find_invalidStoredResultTarget_throwsInternalServerError() {
        val invalid = unresolved(10).copy(bidResultId = null, bidClassificationNo = null, rebidNo = null)
        val service = BidNoticeResultUnresolvedTargetQueryService(FakeUnresolvedPort(page(listOf(invalid), 1, 1)))

        val exception = assertThrows<MateException> { service.find(1, null, 100) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun context(
        existing: BidNoticeResultDetailSnapshotRecord? = null,
        recheckCount: Int? = null,
        jobStatuses: List<String> = emptyList(),
        summaryTargets: List<BidNoticeResultSummaryTargetState> = emptyList(),
        discoveries: List<BidNoticeResultDetailCandidate> = emptyList(),
        windowPageViolations: Long = 0,
    ) = BidNoticeResultDetailSnapshotContext(
        NaraCollectionRunOperationStatus.PENDING,
        existing,
        recheckCount,
        jobStatuses,
        summaryTargets,
        discoveries,
        windowPageViolations,
    )

    private fun candidate() = BidNoticeResultDetailCandidate(100, 5, "R26BK00000001", "000", BidType.CONSTRUCTION, "OPENED", emptyMap())

    private fun candidates(count: Int): List<BidNoticeResultDetailCandidate> =
        (1..count).map { id ->
            BidNoticeResultDetailCandidate(
                id.toLong(),
                id.toLong(),
                "R26BK${id.toString().padStart(8, '0')}",
                "000",
                BidType.CONSTRUCTION,
                "OPENED",
                mapOf(
                    BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK to "HAS_ROWS",
                    BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL to "HAS_ROWS",
                ),
            )
        }

    private fun page(
        targets: List<BidNoticeResultUnresolvedTargetRecord> = emptyList(),
        marker: Int? = 0,
        count: Int = 0,
    ) = BidNoticeResultUnresolvedTargetPage(marker, count, 0, targets)

    private fun unresolved(id: Long) =
        BidNoticeResultUnresolvedTargetRecord(
            id,
            BidNoticeResultTargetStage.DETAIL,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
            BidType.CONSTRUCTION,
            5,
            "R26BK00000001",
            "000",
            100,
            "1",
            "001",
            "direct-$id",
        )

    private class FakeSnapshotPort(
        private val context: BidNoticeResultDetailSnapshotContext,
        private val stored: Int = 0,
    ) : BidNoticeResultDetailTargetSnapshotPort {
        var insertedTargets: List<BidNoticeResultDetailTargetInsertItem>? = null

        override fun lockContext(collectionRunId: Long) = context

        override fun insertSnapshot(
            collectionRunId: Long,
            targets: List<BidNoticeResultDetailTargetInsertItem>,
            finalizedAt: OffsetDateTime,
        ): BidNoticeResultDetailSnapshotRecord {
            insertedTargets = targets
            return BidNoticeResultDetailSnapshotRecord(targets.size)
        }

        override fun validateStoredSnapshot(collectionRunId: Long) = BidNoticeResultDetailSnapshotRecord(stored)
    }

    private class FakeUnresolvedPort(
        private val page: BidNoticeResultUnresolvedTargetPage,
    ) : BidNoticeResultUnresolvedTargetQueryPort {
        var requestedLimit: Int? = null

        override fun find(
            collectionRunId: Long,
            afterTargetId: Long?,
            limit: Int,
        ): BidNoticeResultUnresolvedTargetPage {
            requestedLimit = limit
            return page
        }
    }
}
