package kr.co.mate.mate_api.application.port.input.bid.notice

import java.time.LocalDateTime

interface BidNoticeSyncUseCase {
    /**
     * 지정된 시간 범위 내의 입찰 공고를 나라장터 API로부터 수집하여 DB에 동기화(Upsert)합니다.
     *
     * @param from 조회 시작 일시
     * @param to 조회 종료 일시
     */
    fun syncNotices(
        from: LocalDateTime,
        to: LocalDateTime,
    )
}
