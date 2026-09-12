package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import java.time.OffsetDateTime

/** 한 Run의 확정 대상을 batch snapshot으로 저장하기 위한 command다. */
data class BidNoticeBaseAmountCollectionRunTargetsInsertCommand(
    val collectionRunId: Long,
    val targets: List<BidNoticeBaseAmountCollectionRunTargetInsertItem>,
    val createdAt: OffsetDateTime,
)

/** 선택 시각과 canonical requestKey를 보존할 snapshot 항목이다. */
data class BidNoticeBaseAmountCollectionRunTargetInsertItem(
    val bidNoticeId: Long,
    val targetType: BidNoticeBaseAmountCollectionTargetType,
    val businessType: BidType,
    val selectedNextCheckAt: OffsetDateTime?,
    val requestKey: String,
    val selectionOrigin: NaraInitialTargetSelectionOrigin = NaraInitialTargetSelectionOrigin.RECHECK,
)
