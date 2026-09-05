package kr.co.mate.mate_api.application.port.out.bid.notice

/** 연결된 이전 공고의 실제 번호와 새 원문의 이전 공고번호가 충돌한다. */
class BidNoticeReannouncementHistoryConflictException(
    message: String,
) : RuntimeException(message)
