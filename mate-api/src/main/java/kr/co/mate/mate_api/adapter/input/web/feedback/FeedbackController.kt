package kr.co.mate.mate_api.adapter.input.web.feedback

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.feedback.SubmitFeedbackUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/** 로그인한 회원의 의견을 접수하고 본문이나 계정 정보 없이 성공 여부만 응답한다. */
@RestController
class FeedbackController(
    private val submitFeedback: SubmitFeedbackUseCase,
) {
    /**
     * 서비스 이용 중 불편했던 점이나 제안을 접수한다.
     *
     * @param principal 액세스 토큰으로 확인한 회원
     * @param requestId 재시도에 사용할 접수 키. 생략하면 요청마다 새 키를 만든다.
     * @param request 회원이 입력한 의견
     * @return 새 접수 또는 같은 의견의 재시도에 대한 201 성공 응답
     * @throws MateException 의견 또는 키 형식이 유효하지 않거나 기존 접수 키와 내용이 다른 경우
     */
    @PostMapping("/api/v1/feedback", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun submit(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestHeader("Idempotency-Key", required = false) requestId: String?,
        @RequestBody request: SubmitFeedbackRequest,
    ): ResponseEntity<CommonResponse<Unit>> {
        val message =
            request.message?.takeIf { it.isString }?.stringValue()
                ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        submitFeedback.submit(principal.accountId, parseRequestId(requestId), message)
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(CommonResponse.success())
    }

    /** 헤더를 생략했을 때만 새 키를 만든다. 빈 값과 축약형 UUID는 재시도 키가 될 수 없다. */
    private fun parseRequestId(raw: String?): UUID {
        if (raw == null) return UUID.randomUUID()
        val key =
            try {
                UUID.fromString(raw)
            } catch (_: IllegalArgumentException) {
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        if (!key.toString().equals(raw, ignoreCase = true)) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        return key
    }
}

/** 숫자나 참거짓 값이 의견으로 자동 변환되지 않도록 JSON 타입을 검사하며 본문은 문자열 표현에서 제외한다. */
class SubmitFeedbackRequest(
    val message: JsonNode?,
) {
    override fun toString(): String = "SubmitFeedbackRequest([REDACTED])"
}
