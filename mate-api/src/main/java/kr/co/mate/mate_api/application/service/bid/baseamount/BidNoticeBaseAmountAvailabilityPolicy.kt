package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import java.time.OffsetDateTime

/** 공식 값과 complete snapshot 증거로 item 및 catalog availability를 판정한다. */
internal object BidNoticeBaseAmountAvailabilityPolicy {
    /** NOTICE 값은 값 존재를 우선하고 정상 complete snapshot 0건을 원천 미제공으로 해석한다. */
    fun notice(
        hasValue: Boolean,
        lastCompleteSnapshotAt: OffsetDateTime?,
    ): BidNoticeValueAvailability =
        when {
            hasValue -> BidNoticeValueAvailability.PROVIDED
            lastCompleteSnapshotAt == null -> BidNoticeValueAvailability.NOT_EVALUATED
            else -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
        }

    /** 분류 값이 없으면 complete snapshot이 분류 관찰 instant를 포함하는지 확인한다. */
    fun classification(
        hasValue: Boolean,
        lastCompleteSnapshotAt: OffsetDateTime?,
        observedAt: OffsetDateTime,
    ): BidNoticeValueAvailability =
        when {
            hasValue -> BidNoticeValueAvailability.PROVIDED
            lastCompleteSnapshotAt == null -> BidNoticeValueAvailability.NOT_EVALUATED
            lastCompleteSnapshotAt.toInstant().isBefore(observedAt.toInstant()) -> BidNoticeValueAvailability.NOT_EVALUATED
            else -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
        }

    /** 물품·용역 catalog 자체의 존재 여부를 complete snapshot과 분리해 설명한다. */
    fun catalog(
        hasClassifications: Boolean,
        lastCompleteSnapshotAt: OffsetDateTime?,
    ): BidNoticeValueAvailability =
        when {
            hasClassifications -> BidNoticeValueAvailability.PROVIDED
            lastCompleteSnapshotAt == null -> BidNoticeValueAvailability.NOT_EVALUATED
            else -> BidNoticeValueAvailability.SOURCE_NOT_PROVIDED
        }
}
