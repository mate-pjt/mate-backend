package kr.co.mate.mate_api.application.port.input.bid.notice

import java.time.LocalDateTime

interface BidNoticeSyncUseCase {
    /**
     * 지정된 시간 범위의 나라장터 공고 목록을 수집해 내부 공고 테이블에 동기화한다.
     *
     * @param from 조회 시작 일시
     * @param to 조회 종료 일시
     */
    fun syncNotices(
        from: LocalDateTime,
        to: LocalDateTime,
    )
}
