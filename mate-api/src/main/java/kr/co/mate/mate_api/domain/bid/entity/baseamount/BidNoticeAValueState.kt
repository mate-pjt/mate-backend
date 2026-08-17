package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import java.time.OffsetDateTime

/** 공고별 A값 획득·출처·재확인 lifecycle을 application 정책에서 다루기 위한 상태다. */
data class BidNoticeAValueState(
    val id: Long,
    val bidNoticeId: Long,
    val acquisitionStatus: BidNoticeAValueAcquisitionStatus,
    val isApplicable: Boolean?,
    val lastBaseAmountSourceAt: OffsetDateTime?,
    val lastBaseAmountSourceFingerprint: String?,
    val lastBaseAmountSourcePayloadId: Long?,
    val lastAValueFetchedAt: OffsetDateTime?,
    val lastAValueSourceFingerprint: String?,
    val lastAValueSourcePayloadId: Long?,
    val aValueOpenedAt: OffsetDateTime?,
    val lastSourcePayloadId: Long?,
    val lastCheckedAt: OffsetDateTime?,
    val nextCheckAt: OffsetDateTime?,
    val recheckEndedAt: OffsetDateTime?,
    val recheckEndReason: String?,
)
