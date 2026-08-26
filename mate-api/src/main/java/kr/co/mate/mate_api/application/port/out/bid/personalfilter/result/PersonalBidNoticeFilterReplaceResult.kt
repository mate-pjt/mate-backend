package kr.co.mate.mate_api.application.port.out.bid.personalfilter.result

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterSnapshot

/** 개인 필터가 저장됐는지, 다른 변경과 버전이 충돌했는지 구분한다. */
sealed interface PersonalBidNoticeFilterReplaceResult {
    /** 저장된 최신 값과 새 버전을 반환한다. */
    data class Saved(
        val snapshot: PersonalBidNoticeFilterSnapshot,
    ) : PersonalBidNoticeFilterReplaceResult

    /** 요청 이후 다른 변경이 먼저 저장되어 현재 값을 덮어쓸 수 없음을 나타낸다. */
    data object Conflict : PersonalBidNoticeFilterReplaceResult
}
