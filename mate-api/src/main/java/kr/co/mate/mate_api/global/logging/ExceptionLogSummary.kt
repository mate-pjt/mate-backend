package kr.co.mate.mate_api.global.logging

import java.util.Collections
import java.util.IdentityHashMap

/** 예외 메시지를 읽지 않고 종류와 제한된 코드 위치만 선별한다. 로깅과 HTTP 오류 분류는 호출자가 소유한다. */
internal object ExceptionLogSummary {
    private const val MAX_THROWABLES = 4
    private const val MAX_TOP_FRAMES = 3
    private const val MAX_FRAME_SCAN = 64
    private const val MAX_SUPPRESSED_TYPES = 2
    private const val MAX_CLASS_CHARS = 160
    private const val MAX_METHOD_CHARS = 80
    private const val MAX_SUMMARY_CHARS = 4096
    private const val TRUNCATED = " summaryTruncated=true"

    /**
     * 본 예외를 포함해 직접 이어진 원인 최대 4개에서 종류와 코드 위치를 골라 최대 4096문자로 반환한다.
     * 각 예외의 상위 3위치와 처음 64위치 안의 첫 kr.co.mate 위치만 남기며 전체 stack 보존은 아니다.
     * root의 suppressed는 종류 2개만 읽고 그 원인이나 stack은 따라가지 않는다.
     * 총 길이 상한을 넘으면 뒤쪽을 자르고 잘림 여부를 표시하므로 모든 원인의 위치가 남는 보장은 아니다.
     * @param ex 요약할 예외. message/localizedMessage/toString은 호출하지 않는다.
     * @return 허용한 메타데이터 요약. 접근 중 RuntimeException이 나면 종류와 metadataUnavailable만 반환한다.
     * 표준 stackTrace/suppressed 접근자가 만드는 배열 복사까지 고정 크기로 제한하는 보장은 아니다.
     */
    internal fun render(ex: Throwable): String =
        try {
            val summary = summarize(ex)
            if (summary.length <= MAX_SUMMARY_CHARS) summary else summary.take(MAX_SUMMARY_CHARS - TRUNCATED.length) + TRUNCATED
        } catch (_: RuntimeException) {
            "exception=${identifier(ex.javaClass.name, MAX_CLASS_CHARS)} metadataUnavailable=true"
        }

    /** 객체 동일성으로 원인 고리를 끊는다. 종류·위치를 먼저 고르고 root의 suppressed 종류만 별도로 붙인다. */
    private fun summarize(ex: Throwable): String {
        val result = StringBuilder()
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = ex
        var count = 0
        // 원문이나 객체의 toString 대신 실제 클래스 이름과 선별한 위치만 사용한다.
        while (current != null && count < MAX_THROWABLES) {
            if (!seen.add(current)) {
                result.append(" causeCycle=true")
                break
            }
            result.append(if (count == 0) "exception=" else " cause[$count]=")
            result.append(identifier(current.javaClass.name, MAX_CLASS_CHARS))
            result.append('{').append(locations(current.stackTrace)).append('}')
            current = current.cause
            count++
        }
        if (current != null && count == MAX_THROWABLES) result.append(" causeLimitReached=true")

        // suppressed의 하위 그래프는 방문하지 않아 억제된 오류가 많아도 순회가 늘어나지 않는다.
        val suppressed = ex.suppressed
        result.append(" suppressedTypes=[")
        result.append(suppressed.take(MAX_SUPPRESSED_TYPES).joinToString(",") { identifier(it.javaClass.name, MAX_CLASS_CHARS) })
        result.append("] suppressedOmitted=").append(maxOf(0, suppressed.size - MAX_SUPPRESSED_TYPES))
        return result.toString()
    }

    /**
     * 상위 3위치 외에 첫 64위치에서 찾은 첫 application 위치를 보존한다.
     * 이미 상위 목록에 있으면 그 index를 표시하고, 없으면 unavailable을 남긴다. 나머지 위치는 출력하지 않는다.
     */
    private fun locations(stack: Array<StackTraceElement>): String {
        val top = stack.take(MAX_TOP_FRAMES).joinToString(",", "top=[", "]") { location(it) }
        var applicationIndex = -1
        for (index in 0 until minOf(stack.size, MAX_FRAME_SCAN)) {
            if (stack[index].className.startsWith("kr.co.mate.")) {
                applicationIndex = index
                break
            }
        }
        val application =
            when {
                applicationIndex < 0 -> "unavailable"
                applicationIndex < MAX_TOP_FRAMES -> "top[$applicationIndex]"
                else -> location(stack[applicationIndex])
            }
        return "$top application=$application"
    }

    /**
     * 클래스·메서드와 0 이상 실제 줄번호만 남기며 unknown/native의 음수 줄번호는 -1로 통일한다.
     * 파일명/경로·module·classloader·frame.toString은 읽지 않는다.
     */
    private fun location(frame: StackTraceElement): String {
        val className = identifier(frame.className, MAX_CLASS_CHARS)
        val method =
            if (frame.methodName == "<init>" || frame.methodName == "<clinit>") {
                frame.methodName
            } else {
                identifier(frame.methodName, MAX_METHOD_CHARS)
            }
        return "$className#$method:${maxOf(-1, frame.lineNumber)}"
    }

    /**
     * 메타데이터 식별자는 양수 maxChars 이내의 ASCII 영숫자·밑줄·달러·점만 허용한다.
     * 비어 있거나 길이/문자 범위를 벗어나면 통째로 unavailable로 바꾼다. 임의 메시지 마스킹 용도가 아니다.
     */
    private fun identifier(
        value: String,
        maxChars: Int,
    ): String =
        if (value.length in 1..maxChars && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_$." }) {
            value
        } else {
            "unavailable"
        }
}
