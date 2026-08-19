package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import java.time.OffsetDateTime

/** application이 원문 관찰 시각으로 확정한 분류 membership 적용 방식이다. */
enum class BidNoticeBaseAmountClassificationMembershipDecision {
    ACTIVATE,
    PRESERVE,
}

/** identity별 공식 값과 명시적인 분류 membership 결정을 persistence에 전달하는 명령이다. */
data class BidNoticeBaseAmountOfficialValueSaveCommand(
    val bidNoticeId: Long,
    val identity: BidNoticeBaseAmountIdentity,
    val sourcePayloadId: Long,
    val snapshot: BidNoticeBaseAmountSnapshot,
    val classificationMembershipDecision: BidNoticeBaseAmountClassificationMembershipDecision,
    val savedAt: OffsetDateTime,
)

/** 최신 complete snapshot에서 관찰되지 않은 활성 분류를 비활성화하는 명령이다. */
data class BidNoticeBaseAmountClassificationReconcileCommand(
    val bidNoticeId: Long,
    val observedIdentities: Set<BidNoticeBaseAmountIdentity>,
    val reconciledAt: OffsetDateTime,
)
