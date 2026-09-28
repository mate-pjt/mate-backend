package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.mock.web.MockHttpServletRequest
import java.util.UUID

class OAuthAttemptCookieReaderTest {
    private val reader = OAuthAttemptCookieReader()

    @Test
    @DisplayName("일곱 시도까지는 새 로그인을 시작할 수 있다")
    fun validateCanStart_sevenAttempts_acceptsRequest() {
        reader.validateCanStart(request(*attempts(7)))
    }

    @ParameterizedTest
    @ValueSource(ints = [8, 9])
    @DisplayName("여덟 개 이상의 시도가 있으면 기존 시도를 버리지 않고 새 시작을 거절한다")
    fun validateCanStart_limitReached_rejectsNewAttempt(count: Int) {
        assertError(AuthenticationErrorCode.OAUTH_TOO_MANY_ATTEMPTS) {
            reader.validateCanStart(request(*attempts(count)))
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [7, 8])
    @DisplayName("완료 요청은 여덟 시도까지 정확한 ID별 쿠키 값을 읽는다")
    fun read_atMostEightAttempts_preservesEveryBinding(count: Int) {
        val cookies = attempts(count)
        val expected = cookies.associate { UUID.fromString(it.name.removePrefix(PREFIX)) to it.value }

        assertThat(reader.read(request(*cookies))).containsExactlyInAnyOrderEntriesOf(expected)
    }

    @Test
    @DisplayName("아홉 시도가 담긴 완료 요청은 앞의 여덟 개만 선택하지 않고 거절한다")
    fun read_nineAttempts_rejectsRequest() {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) { reader.read(request(*attempts(9))) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "not-a-uuid", "1-1-1-1-1", "ABCDEFAB-CDEF-ABCD-EFAB-CDEFABCDEFAB"])
    @DisplayName("시도 쿠키 이름의 누락·잘못된 UUID·축약·대문자 표기는 거절한다")
    fun read_noncanonicalCookieName_rejectsRequest(suffix: String) {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            reader.read(request(Cookie("$PREFIX$suffix", BINDING)))
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 42, 44])
    @DisplayName("브라우저 결합값은 정확히 43자여야 한다")
    fun read_wrongBindingLength_rejectsRequest(length: Int) {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            reader.read(request(Cookie("$PREFIX$FLOW_ID", "B".repeat(length))))
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["+", "/", "=", " "])
    @DisplayName("43자여도 Base64 URL 허용 문자 밖의 결합값은 거절한다")
    fun read_nonUrlSafeBinding_rejectsRequest(character: String) {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            reader.read(request(Cookie("$PREFIX$FLOW_ID", "B".repeat(42) + character)))
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["B", "C"])
    @DisplayName("같은 시도의 중복 쿠키는 값이 같아도 거절한다")
    fun read_duplicateFlow_rejectsAmbiguousBinding(character: String) {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            reader.read(request(Cookie("$PREFIX$FLOW_ID", BINDING), Cookie("$PREFIX$FLOW_ID", character.repeat(43))))
        }
    }

    @Test
    @DisplayName("로그인 시작도 기존 시도 쿠키 형식을 검증한다")
    fun validateCanStart_malformedExistingCookie_rejectsRequest() {
        assertError(AuthenticationErrorCode.OAUTH_REQUEST_INVALID) {
            reader.validateCanStart(request(Cookie("${PREFIX}invalid", BINDING)))
        }
    }

    @Test
    @DisplayName("다른 용도의 쿠키는 시도 개수와 결합값에 포함하지 않는다")
    fun read_unrelatedCookies_ignoresUnrelatedValues() {
        val unrelated = Array(9) { Cookie("unrelated_$it", "not-an-attempt") }
        val request = request(*unrelated, Cookie("$PREFIX$FLOW_ID", BINDING))

        reader.validateCanStart(request)
        assertThat(reader.read(request)).containsExactlyEntriesOf(mapOf(FLOW_ID to BINDING))
    }

    @Test
    @DisplayName("시도 쿠키가 없는 요청은 빈 결합값 목록을 반환한다")
    fun read_noAttemptCookie_returnsEmptyMap() {
        assertThat(reader.read(request())).isEmpty()
    }

    private fun attempts(count: Int) =
        Array(count) { index -> Cookie("$PREFIX${UUID(0, index.toLong() + 1)}", ('A' + index).toString().repeat(43)) }

    private fun request(vararg cookies: Cookie) = MockHttpServletRequest().apply { setCookies(*cookies) }

    private fun assertError(
        expected: AuthenticationErrorCode,
        block: () -> Unit,
    ) {
        assertThat(assertThrows<MateException>(block).errorCode).isEqualTo(expected)
    }

    private companion object {
        const val PREFIX = OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX
        val FLOW_ID: UUID = UUID.fromString("abcdefab-cdef-abcd-efab-cdefabcdefab")
        val BINDING = "B".repeat(43)
    }
}
