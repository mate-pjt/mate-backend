package kr.co.mate.mate_api.global.config.runtime

/** SSM 문자열을 설정 참조식이 아닌 실제 값으로 전달하기 위해 Spring의 기본 escape 문자만 추가한다. */
internal object ParameterStoreLiteralValues {
    /**
     * 완결된 placeholder 시작에 escape 한 개를 더한다. Spring이 그 한 개만 소비하므로 기존 역슬래시도 보존된다.
     * @param value 복호화된 SSM 원문이며 파일·로그에 기록하지 않는다
     * @return 표준 Spring placeholder 해석 한 번을 거치면 원문과 같아지는 내부 표현
     */
    fun escape(value: String): String =
        buildString {
            value.forEachIndexed { index, character ->
                if (value.startsWith("\${", index) && hasClosingBrace(value, index + 2)) append('\\')
                append(character)
            }
        }

    // Spring 기본 문법은 중첩 '{'와 '}'의 균형이 맞아야 escape를 소비한다. 미완결 문자열은 그대로 둔다.
    private fun hasClosingBrace(
        value: String,
        from: Int,
    ): Boolean {
        var nested = 0
        for (index in from until value.length) {
            when (value[index]) {
                '{' -> nested++
                '}' -> if (nested == 0) return true else nested--
            }
        }
        return false
    }
}
