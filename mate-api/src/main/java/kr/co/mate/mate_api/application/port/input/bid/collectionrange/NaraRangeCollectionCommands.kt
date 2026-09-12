package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import java.time.Instant

/** 상태 변경 없이 확인할 명시적 목록 선택이다. 사유는 접수할 때만 요구한다. */
data class NaraRangePreviewCommand(
    val selection: NaraRangeSelection,
    val mode: NaraRangeRequestMode,
    val pageSize: Int,
)

/** 사용자가 확인한 시각·계획 digest다. 서명된 인증 토큰이 아니며 접수 시 현재 계획을 다시 계산한다. */
data class NaraRangePreviewConfirmation(
    val previewedAt: Instant,
    val stateFingerprint: String,
)

/** actor는 입력 adapter가 현재 인증 주체에서 취득한다. preview는 업무 본문 멱등 hash에 포함하지 않는다. */
data class NaraRangeCreateCommand(
    val requestKey: String,
    val selection: NaraRangeSelection,
    val mode: NaraRangeRequestMode,
    val pageSize: Int,
    val reason: String,
    val forceConfirmed: Boolean,
    val preview: NaraRangePreviewConfirmation,
    val actor: String,
)

/** 0부터 시작하는 조회 페이지다. size는 최대 100이고 음수·overflow offset은 허용하지 않는다. */
data class NaraRangePageQuery(
    val page: Int = 0,
    val size: Int = 20,
)

/** 접수 계획의 실제 target과 판정 구간은 독립된 페이지로 조회한다. */
data class NaraRangeDetailQuery(
    val requestId: Long,
    val targets: NaraRangePageQuery = NaraRangePageQuery(),
    val intervals: NaraRangePageQuery = NaraRangePageQuery(),
)
