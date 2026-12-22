package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQuery
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeBaseAmountSectionQueryServiceTest {
    @Test
    @DisplayName("공사 NOTICE 값은 raw 분류번호를 노출하지 않고 한 entry로 반환한다")
    fun get_constructionNotice_hidesRawClassificationIdentity() {
        val result = service(BidType.CONSTRUCTION, emptyList(), readModel(value("NOTICE", null))).get(query())

        assertThat(result.items).hasSize(1)
        assertThat(result.items.single().bidClsfcNo).isNull()
        assertThat(result.items.single().baseAmount).isEqualTo(3_322_297L.toBigDecimal())
        assertThat(result.items.single().availability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.classificationCatalogAvailability).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
    }

    @Test
    @DisplayName("완전 snapshot 뒤 관찰된 값 없는 분류는 NOT_EVALUATED다")
    fun get_classificationObservedAfterSnapshot_isNotEvaluated() {
        val result =
            service(
                BidType.GOODS,
                listOf(classification("2", SNAPSHOT_AT.plusNanos(1))),
                readModel(lastCompleteSnapshotAt = SNAPSHOT_AT),
            ).get(query())

        assertThat(result.items.single().availability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
    }

    @Test
    @DisplayName("완전 snapshot과 같은 instant에 관찰된 값 없는 분류는 SOURCE_NOT_PROVIDED다")
    fun get_classificationObservedAtSnapshot_isSourceNotProvided() {
        val sameInstantDifferentOffset = SNAPSHOT_AT.withOffsetSameInstant(java.time.ZoneOffset.UTC)
        val result =
            service(
                BidType.SERVICE,
                listOf(classification("2", sameInstantDifferentOffset)),
                readModel(lastCompleteSnapshotAt = SNAPSHOT_AT),
            ).get(query())

        assertThat(result.items.single().availability).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
    }

    @Test
    @DisplayName("특정 분류 선택은 다른 분류 값을 대표값으로 사용하지 않는다")
    fun get_selectedClassificationWithoutValue_returnsSelectedEmptyItem() {
        val result =
            service(
                BidType.GOODS,
                listOf(classification("2", OBSERVED_AT), classification("10", OBSERVED_AT)),
                readModel(value("CLASSIFICATION", "10"), lastCompleteSnapshotAt = SNAPSHOT_AT),
            ).get(BidNoticeBaseAmountSectionQuery(1L, "2"))

        assertThat(result.requestedBidClsfcNo).isEqualTo("2")
        assertThat(result.items.single().bidClsfcNo).isEqualTo("2")
        assertThat(result.items.single().baseAmount).isNull()
        assertThat(result.items.single().availability).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
    }

    @Test
    @DisplayName("빈 catalog는 complete snapshot이 없으면 NOT_EVALUATED로 반환한다")
    fun get_emptyCatalogWithoutSnapshot_isNotEvaluated() {
        val result = service(BidType.GOODS, emptyList(), readModel()).get(query())

        assertThat(result.items).isEmpty()
        assertThat(result.classificationCatalogAvailability).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
    }

    @Test
    @DisplayName("미공개 공고는 기초금액 section을 읽기 전에 C003으로 거부한다")
    fun get_unpublished_rejectsBeforeSectionRead() {
        var sectionQueried = false
        val service =
            service(
                BidType.CONSTRUCTION,
                emptyList(),
                readModel(),
                published = false,
                onSectionRead = { sectionQueried = true },
            )

        assertThatThrownBy { service.get(query()) }
            .isInstanceOfSatisfying(kr.co.mate.mate_api.global.exception.MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(kr.co.mate.mate_api.global.exception.GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
        assertThat(sectionQueried).isFalse()
    }

    private fun service(
        bidType: BidType,
        classifications: List<BidNoticeClassificationCatalogReadModel.Item>,
        readModel: BidNoticeBaseAmountSectionReadModel,
        published: Boolean = true,
        onSectionRead: () -> Unit = {},
    ): BidNoticeBaseAmountSectionQueryService {
        val catalogPort =
            BidNoticeClassificationCatalogQueryPort {
                BidNoticeClassificationCatalogReadModel(1L, bidType, classifications)
            }
        return BidNoticeBaseAmountSectionQueryService(
            BidNoticeClassificationSelectionResolver(
                catalogPort,
                BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published }),
            ),
            BidNoticeBaseAmountSectionQueryPort {
                onSectionRead()
                readModel
            },
        )
    }

    private fun query() = BidNoticeBaseAmountSectionQuery(1L, null)

    private fun classification(
        number: String,
        observedAt: OffsetDateTime,
    ) = BidNoticeClassificationCatalogReadModel.Item(number, observedAt)

    private fun readModel(
        vararg values: BidNoticeBaseAmountSectionReadModel.Value,
        lastCompleteSnapshotAt: OffsetDateTime? = null,
    ) = BidNoticeBaseAmountSectionReadModel(
        bidNoticeId = 1L,
        collectionState =
            BidNoticeBaseAmountCollectionState(
                id = 1L,
                bidNoticeId = 1L,
                publicationStatus =
                    if (values.isEmpty()) {
                        BidNoticeBaseAmountPublicationStatus.UNCHECKED
                    } else {
                        BidNoticeBaseAmountPublicationStatus.PUBLISHED
                    },
                lastCheckedAt = SNAPSHOT_AT,
                lastCompleteSnapshotAt = lastCompleteSnapshotAt,
                lastCompleteSourcePayloadId = lastCompleteSnapshotAt?.let { 10L },
                nextCheckAt = null,
                recheckEndedAt = null,
                recheckEndReason = null,
            ),
        collectionFacts = BidNoticeSectionCollectionFacts(requestExists = false),
        values = values.toList(),
    )

    private fun value(
        scope: String,
        bidClsfcNo: String?,
    ) = BidNoticeBaseAmountSectionReadModel.Value(
        scope = scope,
        bidClsfcNo = bidClsfcNo,
        baseAmount = 3_322_297L.toBigDecimal(),
        evaluationBaseAmount = null,
        pureConstructionCost = null,
        availableAmount = null,
        baseAmountOpenedAt = null,
        sourceInputAt = OBSERVED_AT,
        reservePriceRangeBeginRate = null,
        reservePriceRangeEndRate = null,
        difficultyCoefficient = null,
        otherGeneralExpenseBaseRate = null,
        generalManagementBaseRate = null,
        profitBaseRate = null,
        laborCostBaseRate = null,
        environmentConservationCost = null,
        subcontractPaymentGuaranteeFee = null,
        remark1 = null,
        remark2 = null,
    )

    private companion object {
        val OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T10:00:00+09:00")
        val SNAPSHOT_AT: OffsetDateTime = OBSERVED_AT.plusHours(1)
    }
}
