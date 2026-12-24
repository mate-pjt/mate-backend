package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountNormalizationEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionLifecycleSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

/** 공고번호로 조회한 단건 응답에 다른 차수 행만 온 경우의 재확인 일정 전진을 확인한다. */
class BidNoticeBaseAmountNormalizationServiceOtherOrdTest {
    private val evidencePort = mock(BidNoticeBaseAmountNormalizationEvidencePort::class.java)
    private val collectionStatePort = mock(BidNoticeBaseAmountCollectionStatePort::class.java)
    private val service =
        BidNoticeBaseAmountNormalizationService(
            evidencePort = evidencePort,
            collectionStatePort = collectionStatePort,
            aValueStatePort = mock(BidNoticeAValueStatePort::class.java),
            aValueNormalizationService = mock(BidNoticeAValueNormalizationService::class.java),
            officialValueApplier = mock(BidNoticeBaseAmountOfficialValueApplier::class.java),
            completeSnapshotReconciler = mock(BidNoticeBaseAmountCompleteSnapshotReconciler::class.java),
        )

    private val checkedAt = OffsetDateTime.parse("2026-12-07T10:00:00+09:00")
    private val notice =
        BidNoticeBaseAmountNotice(
            id = TARGET_ID,
            key = BidNoticeBaseAmountNoticeKey("R26BK00000001", "000"),
            businessType = BidType.SERVICE,
            recheckBaseDate = OffsetDateTime.parse("2026-12-10T10:00:00+09:00"),
        )
    private val state =
        BidNoticeBaseAmountCollectionState(
            id = 1L,
            bidNoticeId = TARGET_ID,
            publicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
            lastCheckedAt = null,
            lastCompleteSnapshotAt = null,
            lastCompleteSourcePayloadId = null,
            nextCheckAt = OffsetDateTime.parse("2026-11-09T11:31:06+09:00"),
            recheckEndedAt = null,
            recheckEndReason = null,
        )

    @DisplayName("다른 차수 행만 온 단건 응답은 요청 공고의 다음 확인 시각을 전진시킨다")
    @Test
    fun normalize_onlyOtherOrdItems_advancesTargetLifecycle() {
        `when`(evidencePort.findNotice(TARGET_ID)).thenReturn(notice)
        `when`(collectionStatePort.lockAll(listOf(TARGET_ID))).thenReturn(mapOf(TARGET_ID to state))

        val result = service.normalize(command(failures = emptyList()))

        val saved = savedLifecycles().single()
        assertThat(saved.lastCheckedAt).isEqualTo(checkedAt)
        assertThat(saved.nextCheckAt).isEqualTo(checkedAt.plusMinutes(10))
        assertThat(saved.publicationStatus).isEqualTo(BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(result.targetObservation).isEqualTo(BidNoticeBaseAmountTargetObservation.NO_DATA)
    }

    @DisplayName("다른 차수 행과 함께 처리 실패가 있으면 일정을 전진시키지 않는다")
    @Test
    fun normalize_otherOrdWithFailure_keepsLifecycle() {
        `when`(evidencePort.findNotice(TARGET_ID)).thenReturn(notice)
        `when`(collectionStatePort.lockAll(listOf(TARGET_ID))).thenReturn(mapOf(TARGET_ID to state))
        val failure = mock(BidNoticeBaseAmountNormalizeFailure::class.java)
        `when`(failure.itemIndex).thenReturn(1)

        service.normalize(command(failures = listOf(failure), itemCount = 2))

        assertThat(savedLifecycles()).isEmpty()
    }

    @DisplayName("뒤 페이지가 남은 응답이면 다른 차수 행만 받아도 일정을 전진시키지 않는다")
    @Test
    fun normalize_otherOrdOnPartialPage_keepsLifecycle() {
        `when`(evidencePort.findNotice(TARGET_ID)).thenReturn(notice)
        `when`(collectionStatePort.lockAll(listOf(TARGET_ID))).thenReturn(mapOf(TARGET_ID to state))

        service.normalize(command(failures = emptyList(), wholeFirstPage = false))

        assertThat(savedLifecycles()).isEmpty()
    }

    @DisplayName("A값 조회 응답은 다른 차수 행만 와도 일정을 전진시키지 않는다")
    @Test
    fun normalize_otherOrdOnAValue_keepsLifecycle() {
        `when`(evidencePort.findNotice(TARGET_ID)).thenReturn(notice)
        `when`(collectionStatePort.lockAll(listOf(TARGET_ID))).thenReturn(mapOf(TARGET_ID to state))

        service.normalize(
            command(failures = emptyList(), sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE),
        )

        assertThat(savedLifecycles()).isEmpty()
    }

    /** Kotlin non-null 인자에서는 Mockito matcher가 null을 돌려주므로 호출 기록에서 저장 명령을 꺼낸다. */
    private fun savedLifecycles(): List<BidNoticeBaseAmountCollectionLifecycleSaveCommand> =
        mockingDetails(collectionStatePort)
            .invocations
            .filter { it.method.name == "saveLifecycle" }
            .map { it.getArgument<BidNoticeBaseAmountCollectionLifecycleSaveCommand>(0) }

    private fun command(
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
        itemCount: Int = 1,
        wholeFirstPage: Boolean = true,
        sourceOperation: BidNoticeBaseAmountSourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
    ) = BidNoticeBaseAmountNormalizeCommand(
        sourcePayloadId = 100L,
        sourceOperation = sourceOperation,
        businessType = BidType.SERVICE,
        requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
        targetBidNoticeId = TARGET_ID,
        requestedBidNtceNo = "R26BK00000001",
        requestedBidNtceOrd = "000",
        itemCount = itemCount,
        excludedItemCount = 1,
        items = emptyList(),
        valueCandidates = emptyList(),
        completeSnapshot = null,
        failures = failures,
        candidates = emptyList(),
        sourcePayloadFetchedAt = checkedAt,
        checkedAt = checkedAt,
        normalizedAt = checkedAt,
        wholeFirstPage = wholeFirstPage,
    )

    private companion object {
        const val TARGET_ID = 30231L
    }
}
