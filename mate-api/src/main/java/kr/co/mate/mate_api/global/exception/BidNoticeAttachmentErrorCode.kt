package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 첨부파일 조회·미리보기와 나라장터 본문 중계 실패를 사용자 HTTP 상태로 구분한다. */
enum class BidNoticeAttachmentErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    ATTACHMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "BNA001", "입찰공고 첨부파일을 찾을 수 없습니다."),
    INLINE_NOT_SUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "BNA002", "미리보기를 지원하지 않는 첨부파일 형식입니다."),
    PREVIEW_LENGTH_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "BNA003", "파일 크기를 확인할 수 없어 미리보기를 제공할 수 없습니다."),
    PREVIEW_SIZE_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE, "BNA004", "미리보기 허용 크기를 초과했습니다."),
    UPSTREAM_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "BNA005", "첨부파일 원천 서버 응답 시간이 초과되었습니다."),
    UPSTREAM_BAD_GATEWAY(HttpStatus.BAD_GATEWAY, "BNA006", "첨부파일 원천 서버 응답이 올바르지 않습니다."),
    STREAM_CAPACITY_EXCEEDED(HttpStatus.SERVICE_UNAVAILABLE, "BNA007", "현재 처리 가능한 첨부파일 다운로드 수를 초과했습니다."),
}
