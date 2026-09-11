package kr.co.mate.mate_api.domain.adminnotification

import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 정규화한 안내 문구와 저장 가능한 내부 경로를 검증한다. 입력 원문은 오류에 담지 않는다. */
internal object AdminNotificationTextPolicy {
    // JVM/DB의 공백 분류가 locale에 따라 달라지지 않게 Kotlin 공백 집합을 명시한다.
    private const val EDGE_WHITESPACE =
        "\u0009\u000a\u000b\u000c\u000d\u001c\u001d\u001e\u001f\u0020\u00a0\u1680\u2000\u2001" +
            "\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000"
    private val encodedSeparator = Regex("%(25)*(2f|5c)", RegexOption.IGNORE_CASE)

    /**
     * 문구를 정규화하고 코드포인트 길이와 줄바꿈 규칙을 검사한다.
     * @param value 관리자가 입력한 제목 또는 본문 원문
     * @param maxLength 정규화 뒤 허용하는 최대 Unicode 코드포인트 수
     * @param multiline true이면 본문으로 판단해 LF와 탭을 허용하고 false이면 한 줄 제목으로 검사한다.
     * @return 양끝 공백과 CRLF를 정리한 저장 문구
     * @throws MateException 길이·Unicode·제어문자 규칙을 만족하지 않는 경우
     */
    internal fun normalize(
        value: String,
        maxLength: Int,
        multiline: Boolean,
    ): String {
        val normalized = normalizeName(value, maxLength)
        if (normalized.any { isControl(it) && !(multiline && (it == '\n' || it == '\t')) } ||
            (!multiline && normalized.any { it == '\u2028' || it == '\u2029' })
        ) {
            invalid()
        }
        return normalized
    }

    /**
     * 이름은 양끝 공백과 CRLF를 정리하고 글자 수만 검사한다. 내용 전용 제어문자 정책을 이름에 추가하지 않는다.
     * @param value 정규화할 원문
     * @param maxLength 정규화 뒤 허용하는 최대 Unicode 코드포인트 수
     * @return 저장 가능한 Unicode로 구성된 비어 있지 않은 값
     * @throws MateException 빈 값·길이 초과·NUL·짝 없는 surrogate가 있는 경우
     */
    internal fun normalizeName(
        value: String,
        maxLength: Int,
    ): String {
        validateUnicode(value)
        val normalized = value.replace("\r\n", "\n").trim { it in EDGE_WHITESPACE }
        if (normalized.codePointCount(0, normalized.length) !in 1..maxLength) invalid()
        return normalized
    }

    /**
     * 내부 절대 경로를 정규화한다. 연결 화면의 존재나 접근 권한은 연결 화면이 검사한다.
     * @param value 관리자가 입력한 선택적 이동 경로 중 null이 아닌 원문
     * @return 외부 host나 인코딩 우회를 포함하지 않는 저장 경로
     * @throws MateException 빈 값·길이 초과·외부 주소·공백·제어문자·금지 인코딩이 있는 경우
     */
    internal fun normalizePath(value: String): String {
        val path = normalizeName(value, 1000)
        if (!path.startsWith("/") ||
            path.startsWith("//") ||
            path.contains('\\') ||
            path.contains("://") ||
            encodedSeparator.containsMatchIn(path) ||
            path.any { isControl(it) || it in EDGE_WHITESPACE }
        ) {
            invalid()
        }
        return path
    }

    /** PostgreSQL UTF-8에 저장할 수 없는 NUL과 짝 없는 UTF-16 surrogate를 정규화 전에 거부한다. */
    private fun validateUnicode(value: String) {
        var index = 0
        while (index < value.length) {
            val current = value[index]
            if (current == '\u0000' || Character.isLowSurrogate(current)) invalid()
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= value.length || !Character.isLowSurrogate(value[index + 1])) invalid()
                index++
            }
            index++
        }
    }

    /** C0/C1 제어문자는 본문에서 따로 허용하는 LF/탭 외에는 표시 내용으로 사용하지 않는다. */
    private fun isControl(value: Char): Boolean = value.code in 0..31 || value.code in 127..159

    /** 입력을 재현하지 않는 공통 업무 오류로 검증 실패를 끝낸다. */
    private fun invalid(): Nothing = throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
}
