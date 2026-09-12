package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import java.time.OffsetDateTime

/** INITIAL에는 due 시각이 없으며 RECHECK는 snapshot에 고정한 실제 due 시각만 허용한다. */
object NaraInitialTargetObservationPolicy {
    /**
     * 최초 대상 요청에 가짜 nextCheckAt을 허용하지 않고 기존 재확인의 절대 시각 일치를 유지한다.
     * @param origin 저장된 target의 선택 이유이며 요청 입력으로 대체하지 않는다.
     * @param selectedNextCheckAt immutable snapshot의 실제 due 시각이다.
     * @param requestedNextCheckAt 원문 또는 실패 보고의 due 시각이다.
     * @return 두 시각의 nullable 계약까지 정확히 맞을 때만 true다.
     */
    fun matches(
        origin: NaraInitialTargetSelectionOrigin,
        selectedNextCheckAt: OffsetDateTime?,
        requestedNextCheckAt: OffsetDateTime?,
    ): Boolean =
        when (origin) {
            NaraInitialTargetSelectionOrigin.INITIAL -> selectedNextCheckAt == null && requestedNextCheckAt == null
            NaraInitialTargetSelectionOrigin.RECHECK ->
                selectedNextCheckAt != null &&
                    requestedNextCheckAt != null &&
                    selectedNextCheckAt.toInstant() == requestedNextCheckAt.toInstant()
        }
}
