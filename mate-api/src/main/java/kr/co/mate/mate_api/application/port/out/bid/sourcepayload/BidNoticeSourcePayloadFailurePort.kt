package kr.co.mate.mate_api.application.port.out.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand

/** 공고 목록 원문의 항목별 파싱 실패를 멱등 저장하는 출력 포트다. */
fun interface BidNoticeSourcePayloadFailurePort {
    fun saveFailures(commands: List<SourcePayloadFailureSaveCommand>)
}
