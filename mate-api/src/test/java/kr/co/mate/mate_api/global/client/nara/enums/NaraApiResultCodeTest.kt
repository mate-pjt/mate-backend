package kr.co.mate.mate_api.global.client.nara.enums

import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.function.Consumer

class NaraApiResultCodeTest {
    @Test
    @DisplayName("00 정상, 03 데이터없음 코드는 예외를 발생시키지 않는다")
    fun normalCodes_ShouldNotThrowException() {
        val normalCode = NaraApiResultCode.from("00")
        val noDataCode = NaraApiResultCode.from("03")

        normalCode.validate("정상 응답")
        noDataCode.validate("데이터 없음")
    }

    @Test
    @DisplayName("22 트래픽 제한 초과 코드는 API_RATE_LIMIT_EXCEEDED 예외를 발생시킨다")
    fun rateLimitCode_ShouldThrowRateLimitException() {
        val rateLimitCode = NaraApiResultCode.from("22")

        assertThatThrownBy { rateLimitCode.validate("일일 트래픽 초과") }
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { e ->
                    val mateException = e as MateException
                    assertThat(mateException.errorCode).isEqualTo(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED)
                    assertThat(mateException.message).contains("일일 트래픽 초과")
                },
            )
    }

    @Test
    @DisplayName("10, 11, 20 등 인증 관련 에러 코드는 API_INVALID_KEY 예외를 발생시킨다")
    fun invalidKeyCodes_ShouldThrowInvalidKeyException() {
        val invalidKeyCodes = arrayOf("10", "11", "12", "20", "21", "30", "31", "32", "33")

        for (code in invalidKeyCodes) {
            val resultCode = NaraApiResultCode.from(code)

            assertThatThrownBy { resultCode.validate("인증 에러 메시지") }
                .isInstanceOf(MateException::class.java)
                .satisfies(
                    Consumer { e ->
                        val mateException = e as MateException
                        assertThat(mateException.errorCode).isEqualTo(NaraApiErrorCode.API_INVALID_KEY)
                        assertThat(mateException.message).contains(resultCode.description)
                    },
                )
        }
    }

    @Test
    @DisplayName("01, 02, 04, 05 등의 서버/시스템 에러 코드는 API_SERVER_ERROR 예외를 발생시킨다")
    fun serverErrorCodes_ShouldThrowServerErrorException() {
        val serverErrorCodes = arrayOf("01", "02", "04", "05")

        for (code in serverErrorCodes) {
            val resultCode = NaraApiResultCode.from(code)

            assertThatThrownBy { resultCode.validate("서버 에러 메시지") }
                .isInstanceOf(MateException::class.java)
                .satisfies(
                    Consumer { e ->
                        val mateException = e as MateException
                        assertThat(mateException.errorCode).isEqualTo(NaraApiErrorCode.API_SERVER_ERROR)
                        assertThat(mateException.message).contains(resultCode.description)
                    },
                )
        }
    }

    @Test
    @DisplayName("목록에 없는 매직 넘버(예: 99, 88)는 UNKNOWN으로 매핑되어 API_SERVER_ERROR 예외를 발생시킨다")
    fun unknownCode_ShouldThrowServerErrorException() {
        val unknownCode = NaraApiResultCode.from("88")

        assertThat(unknownCode).isEqualTo(NaraApiResultCode.UNKNOWN)

        assertThatThrownBy { unknownCode.validate("알 수 없는 에러 발생") }
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { e ->
                    val mateException = e as MateException
                    assertThat(mateException.errorCode).isEqualTo(NaraApiErrorCode.API_SERVER_ERROR)
                    assertThat(mateException.message).contains("알 수 없는 에러")
                },
            )
    }
}
