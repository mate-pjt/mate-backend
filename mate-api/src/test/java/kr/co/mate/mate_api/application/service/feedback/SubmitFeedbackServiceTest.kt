package kr.co.mate.mate_api.application.service.feedback

import kr.co.mate.mate_api.application.port.out.feedback.FeedbackPersistencePort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class SubmitFeedbackServiceTest {
    private val key = UUID.randomUUID()

    @Test
    fun `양끝 공백만 제거하고 한 글자부터 이모지 2000자까지 접수한다`() {
        val messages = mutableListOf<String>()
        val service = SubmitFeedbackService(FeedbackPersistencePort { _, _, text -> messages.add(text) })
        val limit = "🙂".repeat(2000)

        service.submit(1L, key, "  가\n")
        service.submit(1L, UUID.randomUUID(), "제목\n본문")
        service.submit(1L, UUID.randomUUID(), " $limit ")

        assertThat(messages).containsExactly("가", "제목\n본문", limit)
    }

    @Test
    fun `공백뿐이거나 한도 초과 또는 저장할 수 없는 문자는 원문 노출 없이 거절한다`() {
        val service = SubmitFeedbackService(FeedbackPersistencePort { _, _, _ -> error("잘못된 의견은 저장하면 안 됩니다.") })
        listOf("", " \n\t\u3000", "🙂".repeat(2001), "의견\u0000", "의견\uD800").forEach { message ->
            assertThatThrownBy { service.submit(1L, key, message) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                    assertThat(it.message).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE.message)
                }
        }
    }

    @Test
    fun `같은 접수 키의 다른 의견은 충돌로 반환한다`() {
        val service = SubmitFeedbackService(FeedbackPersistencePort { _, _, _ -> false })
        assertThatThrownBy { service.submit(1L, key, "바뀐 내용") }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
            }
    }
}
