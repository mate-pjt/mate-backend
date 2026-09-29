package kr.co.mate.mate_api.adapter.out.mail.transport

/** 기능별 본문 작성과 외부 메일 서버 제출 사이의 기술 경계다. 업무 재시도는 호출자가 결정한다. */
fun interface MailTransport {
    /**
     * 확정된 한 수신자 메일을 외부 서버에 최대 한 번 제출한다.
     * @param message 크기 검사 뒤에도 다시 인코딩하지 않을 발신·수신 정보와 전체 MIME
     * @return 접수 근거와 안전한 사유. 응답 유실 등 불명확한 실패는 UNKNOWN이며 수신함 도착을 보장하지 않는다.
     * 외부 오류 원문과 cause는 반환하거나 전파하지 않는다. 이 경계에서 자동 재시도하지 않는다.
     */
    fun submit(message: PreparedMail): MailSubmissionResult
}
