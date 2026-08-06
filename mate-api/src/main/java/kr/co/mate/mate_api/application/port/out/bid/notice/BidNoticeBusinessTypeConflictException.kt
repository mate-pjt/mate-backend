package kr.co.mate.mate_api.application.port.out.bid.notice

/** 기존 활성 공고와 같은 원천 key에 다른 업무 유형이 들어온 데이터 계약 오류다. */
class BidNoticeBusinessTypeConflictException(
    message: String,
) : RuntimeException(message)
