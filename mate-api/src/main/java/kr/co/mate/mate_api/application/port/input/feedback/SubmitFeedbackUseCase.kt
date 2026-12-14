package kr.co.mate.mate_api.application.port.input.feedback

import kr.co.mate.mate_api.global.exception.MateException
import java.util.UUID

/** 로그인한 회원이 서비스 이용 의견을 남기는 경계다. */
fun interface SubmitFeedbackUseCase {
    /**
     * 회원이 보낸 의견 한 건을 접수한다. 같은 계정에서 같은 키와 내용을 다시 보내면 처음 접수한 건을 유지한다.
     *
     * @param accountId 로그인한 회원의 계정 ID
     * @param requestId 같은 전송의 재시도를 구분할 접수 키
     * @param message 양끝 공백을 제외하고 1~2000자인 의견 원문
     * @throws MateException 내용이 유효하지 않거나 같은 키로 다른 내용을 제출한 경우
     */
    fun submit(
        accountId: Long,
        requestId: UUID,
        message: String,
    )
}
