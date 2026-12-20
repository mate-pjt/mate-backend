package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeBaseAmountSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AdminBidNoticeListRowProjectorTest {
    private val projector = AdminBidNoticeListRowProjector()

    @Test
    fun `분류 행은 canonical identity와 snapshot 경계로 availability를 계산한다`() {
        val summary = classificationSummary(count = 3, providedCount = 1, snapshotAt = SNAPSHOT_AT)

        val provided = projector.project(row("7", OBSERVED_AT, 3, 100L), BidType.GOODS, summary)
        val missingInSnapshot = projector.project(row("1", OBSERVED_AT, 3, null), BidType.GOODS, summary)
        val observedAfterSnapshot = projector.project(row("2", SNAPSHOT_AT.plusSeconds(1), 3, null), BidType.GOODS, summary)

        assertThat(provided.kind).isEqualTo(AdminBidNoticeListRowKind.CLASSIFICATION)
        assertThat(provided.bidClsfcNo).isEqualTo("7")
        assertThat(provided.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(provided.baseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(missingInSnapshot.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(missingInSnapshot.baseAmount).isNull()
        assertThat(observedAfterSnapshot.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(observedAfterSnapshot.baseAmount).isNull()
    }

    @Test
    fun `snapshot과 같은 시각에 관찰된 분류는 complete 결과에 포함되고 0원도 제공 값이다`() {
        val missingSummary = classificationSummary(count = 1, providedCount = 0, snapshotAt = SNAPSHOT_AT)
        val zeroSummary =
            classificationSummary(count = 1, providedCount = 1, snapshotAt = SNAPSHOT_AT).copy(
                minBaseAmount = 0L.toBigDecimal(),
                maxBaseAmount = 0L.toBigDecimal(),
                singleBaseAmount = 0L.toBigDecimal(),
            )

        val missing = projector.project(row("7", SNAPSHOT_AT, 1, null), BidType.GOODS, missingSummary)
        val zero = projector.project(row("7", SNAPSHOT_AT, 1, 0L), BidType.GOODS, zeroSummary)

        assertThat(missing.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(missing.baseAmount).isNull()
        assertThat(zero.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(zero.baseAmount).isZero()
    }

    @Test
    fun `물품 0분류 singleton은 complete 여부를 구분하고 raw 값은 거부한다`() {
        val complete = classificationSummary(count = 0, providedCount = 0, snapshotAt = SNAPSHOT_AT)
        val notEvaluated = classificationSummary(count = 0, providedCount = 0, snapshotAt = null)

        val completeResult = projector.project(row(null, null, 0, null), BidType.GOODS, complete)
        val notEvaluatedResult = projector.project(row(null, null, 0, null), BidType.GOODS, notEvaluated)

        assertThat(completeResult.kind).isEqualTo(AdminBidNoticeListRowKind.NOTICE)
        assertThat(completeResult.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
        assertThat(notEvaluatedResult.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertC006 { projector.project(row(null, null, 0, 100L), BidType.GOODS, complete) }
    }

    @Test
    fun `공사 NOTICE 값은 NOTICE scope availability로 투영한다`() {
        val summary =
            AdminBidNoticeBaseAmountSummaryResult(
                scope = BidNoticeBaseAmountScope.NOTICE,
                knownClassificationCount = 0,
                providedValueCount = 1,
                minBaseAmount = 500L.toBigDecimal(),
                maxBaseAmount = 500L.toBigDecimal(),
                singleBaseAmount = 500L.toBigDecimal(),
                lastCompleteSnapshotAt = SNAPSHOT_AT,
                classificationCatalogAvailability = BidNoticeValueAvailability.NOT_APPLICABLE,
            )

        val result = projector.project(row(null, null, 0, 500L, BidType.CONSTRUCTION), BidType.CONSTRUCTION, summary)

        assertThat(result.kind).isEqualTo(AdminBidNoticeListRowKind.NOTICE)
        assertThat(result.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.baseAmount).isEqualTo(500L.toBigDecimal())
    }

    @Test
    fun `공사 NOTICE 값이 없으면 complete snapshot 여부로 availability를 구분한다`() {
        val notEvaluated = constructionSummary(snapshotAt = null)
        val sourceNotProvided = constructionSummary(snapshotAt = SNAPSHOT_AT)

        val notEvaluatedResult =
            projector.project(row(null, null, 0, null, BidType.CONSTRUCTION), BidType.CONSTRUCTION, notEvaluated)
        val sourceNotProvidedResult =
            projector.project(row(null, null, 0, null, BidType.CONSTRUCTION), BidType.CONSTRUCTION, sourceNotProvided)

        assertThat(notEvaluatedResult.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(notEvaluatedResult.baseAmount).isNull()
        assertThat(sourceNotProvidedResult.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(sourceNotProvidedResult.baseAmount).isNull()
    }

    @Test
    fun `물품 용역 CLASSIFICATION은 complete snapshot 전이면 평가하지 않는다`() {
        val summary = classificationSummary(count = 1, providedCount = 0, snapshotAt = null)

        val result = projector.project(row("7", OBSERVED_AT, 1, null, BidType.SERVICE), BidType.SERVICE, summary)

        assertThat(result.kind).isEqualTo(AdminBidNoticeListRowKind.CLASSIFICATION)
        assertThat(result.bidClsfcNo).isEqualTo("7")
        assertThat(result.observedAt).isEqualTo(OBSERVED_AT)
        assertThat(result.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(result.baseAmount).isNull()
    }

    @Test
    fun `물품 용역 분류 0은 별도 분류 행과 기초금액으로 투영한다`() {
        val summary = classificationSummary(count = 1, providedCount = 1, snapshotAt = SNAPSHOT_AT)

        listOf(BidType.GOODS, BidType.SERVICE).forEach { bidType ->
            val result = projector.project(row("0", OBSERVED_AT, 1, 100L, bidType), bidType, summary)
            assertThat(result.kind).isEqualTo(AdminBidNoticeListRowKind.CLASSIFICATION)
            assertThat(result.bidClsfcNo).isEqualTo("0")
            assertThat(result.baseAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
            assertThat(result.baseAmount).isEqualTo(100L.toBigDecimal())
        }
    }

    @Test
    fun `row identity count scope와 금액 모순은 C006이다`() {
        val classification = classificationSummary(count = 1, providedCount = 0, snapshotAt = SNAPSHOT_AT)
        val notice = row(null, null, 0, null)

        listOf("", " 7", "01", "abc", "1 ", "0007", "9".repeat(51)).forEach { identity ->
            assertC006 { projector.project(row(identity, OBSERVED_AT, 1, null), BidType.GOODS, classification) }
        }
        assertC006 { projector.project(row("7", null, 1, null), BidType.GOODS, classification) }
        assertC006 { projector.project(notice.copy(observedAt = OBSERVED_AT), BidType.GOODS, classificationSummary(0, 0, SNAPSHOT_AT)) }
        assertC006 { projector.project(row("7", OBSERVED_AT, 2, null), BidType.GOODS, classification) }
        assertC006 { projector.project(row("7", OBSERVED_AT, 1, -1L), BidType.GOODS, classification.copy(providedValueCount = 1)) }
        assertC006 { projector.project(row("7", OBSERVED_AT, 1, 200L), BidType.GOODS, classification.copy(providedValueCount = 1)) }
        assertC006 { projector.project(row("7", OBSERVED_AT, 1, null), BidType.GOODS, classification.copy(providedValueCount = -1)) }
        assertC006 { projector.project(row("7", OBSERVED_AT, 1, null), BidType.GOODS, classification.copy(providedValueCount = 2)) }
        assertC006 {
            projector.project(
                row("7", OBSERVED_AT, 1, null),
                BidType.GOODS,
                classification.copy(scope = BidNoticeBaseAmountScope.NOTICE),
            )
        }
    }

    private fun classificationSummary(
        count: Int,
        providedCount: Int,
        snapshotAt: OffsetDateTime?,
    ) = AdminBidNoticeBaseAmountSummaryResult(
        scope = BidNoticeBaseAmountScope.CLASSIFICATION,
        knownClassificationCount = count,
        providedValueCount = providedCount,
        minBaseAmount = 100L.toBigDecimal().takeIf { providedCount > 0 },
        maxBaseAmount = 100L.toBigDecimal().takeIf { providedCount > 0 },
        singleBaseAmount = 100L.toBigDecimal().takeIf { providedCount == 1 },
        lastCompleteSnapshotAt = snapshotAt,
        classificationCatalogAvailability =
            when {
                count > 0 -> BidNoticeValueAvailability.PROVIDED
                snapshotAt == null -> BidNoticeValueAvailability.NOT_EVALUATED
                else -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
            },
    )

    private fun constructionSummary(snapshotAt: OffsetDateTime?) =
        AdminBidNoticeBaseAmountSummaryResult(
            scope = BidNoticeBaseAmountScope.NOTICE,
            knownClassificationCount = 0,
            providedValueCount = 0,
            minBaseAmount = null,
            maxBaseAmount = null,
            singleBaseAmount = null,
            lastCompleteSnapshotAt = snapshotAt,
            classificationCatalogAvailability = BidNoticeValueAvailability.NOT_APPLICABLE,
        )

    private fun row(
        bidClsfcNo: String?,
        observedAt: OffsetDateTime?,
        count: Int,
        baseAmount: Long?,
        bidType: BidType = BidType.GOODS,
    ) = AdminBidNoticeListRowReadModel(notice(bidType), bidClsfcNo, observedAt, count, baseAmount?.toBigDecimal())

    private fun notice(bidType: BidType) =
        BidNoticeSummaryReadModel(
            id = 1L,
            bidNtceNo = "R26BK1",
            bidNtceOrd = "00",
            noticeName = "관리자 행 공고",
            bidType = bidType,
            status = BidNoticeStatus.NORMAL,
            noticeAgencyName = "조달청",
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

    private fun assertC006(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    private companion object {
        val OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
        val SNAPSHOT_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T09:00:00+09:00")
    }
}
