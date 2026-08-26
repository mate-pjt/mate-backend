package kr.co.mate.mate_api.application.port.out.bid.personalfilter.command

import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import java.time.OffsetDateTime

/** 개인 필터 저장 계층에 새 값, 기대 버전, 변경 시각을 전달한다. */
data class ReplacePersonalBidNoticeFilterCommand(
    val accountId: Long,
    val expectedVersion: Long?,
    val filter: PersonalBidNoticeFilter,
    val changedAt: OffsetDateTime,
)
