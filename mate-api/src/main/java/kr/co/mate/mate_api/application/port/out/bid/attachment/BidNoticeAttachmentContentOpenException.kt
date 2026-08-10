package kr.co.mate.mate_api.application.port.out.bid.attachment

/** 나라장터 첨부파일을 사용자 응답 시작 전에 열지 못했을 때 output adapter가 전달하는 오류다. */
sealed class BidNoticeAttachmentContentOpenException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    /** 연결 또는 첫 buffer 읽기 제한 시간을 소진했다. */
    class Timeout(
        cause: Throwable,
    ) : BidNoticeAttachmentContentOpenException("첨부파일 원천 서버 응답 시간이 초과되었습니다.", cause)

    /** 나라장터 응답 상태, redirect 또는 header 계약이 올바르지 않다. */
    class BadGateway(
        message: String,
        cause: Throwable? = null,
    ) : BidNoticeAttachmentContentOpenException(message, cause)
}
