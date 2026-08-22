package kr.co.mate.mate_api.application.service.bid.classification

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.util.Collections

/** 공고 section들이 공유하는 optional 분류 선택 요청이다. */
data class BidNoticeClassificationSelectionQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String?,
)

/** 현재 활성 projection에서 확인된 하나의 공고 분류다. */
data class BidNoticeClassification(
    val bidClsfcNo: String,
    val observedAt: OffsetDateTime,
)

/** 공고 유형과 optional query를 검증한 뒤 후속 section에 전달하는 불변 선택 결과다. */
sealed interface BidNoticeClassificationSelection {
    val bidNoticeId: Long
    val businessType: BidType

    /** 공사 공고의 NOTICE scope 선택이다. */
    data class Notice(
        override val bidNoticeId: Long,
        override val businessType: BidType,
    ) : BidNoticeClassificationSelection

    /** query를 생략한 물품·용역 공고의 전체 분류 선택이며 빈 목록도 유효하다. */
    class AllClassifications(
        override val bidNoticeId: Long,
        override val businessType: BidType,
        classifications: List<BidNoticeClassification>,
    ) : BidNoticeClassificationSelection {
        val classifications: List<BidNoticeClassification> =
            Collections.unmodifiableList(ArrayList(classifications))
    }

    /** 물품·용역 공고가 소유한 특정 분류 하나의 선택이다. */
    class SelectedClassification(
        override val bidNoticeId: Long,
        override val businessType: BidType,
        val classification: BidNoticeClassification,
        classifications: List<BidNoticeClassification>,
    ) : BidNoticeClassificationSelection {
        val classifications: List<BidNoticeClassification> =
            Collections.unmodifiableList(ArrayList(classifications))

        init {
            if (this.classifications.count { it.bidClsfcNo == classification.bidClsfcNo } != 1) {
                throw MateException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    "선택 분류는 전체 분류 목록에 정확히 한 번 포함되어야 합니다.",
                )
            }
        }
    }
}
