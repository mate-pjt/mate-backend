package kr.co.mate.mate_api.application.service.feedback

import kr.co.mate.mate_api.application.port.input.feedback.SubmitFeedbackUseCase
import kr.co.mate.mate_api.application.port.out.feedback.FeedbackPersistencePort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** 의견 본문을 저장 가능한 문자와 길이로 제한하고 접수 키 충돌을 구분한다. */
@Service
class SubmitFeedbackService(
    private val feedback: FeedbackPersistencePort,
) : SubmitFeedbackUseCase {
    @Transactional
    override fun submit(
        accountId: Long,
        requestId: UUID,
        message: String,
    ) {
        val text = message.trim()
        // DB의 문자 수와 일치하도록 이모지도 코드 포인트 단위로 세고, 저장할 수 없는 문자만 거절한다.
        if (text.codePointCount(0, text.length) !in 1..2000 || '\u0000' in text || !Charsets.UTF_8.newEncoder().canEncode(text)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        if (!feedback.save(accountId, requestId, text)) throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
    }
}
