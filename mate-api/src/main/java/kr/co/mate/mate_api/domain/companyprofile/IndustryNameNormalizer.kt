package kr.co.mate.mate_api.domain.companyprofile

/** 업종명 비교에 허용된 구분자·ASCII 공백·ASCII 대문자만 정규화하는 정책이다. */
object IndustryNameNormalizer {
    /** 의미 추측 없이 제한된 문자만 제거하거나 소문자로 바꾼 비교용 이름을 반환한다. */
    fun normalize(value: String): String =
        buildString(value.length) {
            value.forEach { character ->
                when {
                    character in 'A'..'Z' -> append(character.lowercaseChar())
                    character in REMOVED_CHARACTERS -> Unit
                    else -> append(character)
                }
            }
        }

    private val REMOVED_CHARACTERS =
        setOf(
            'ㆍ',
            '·',
            '・',
            '.',
            ' ',
            '\t',
            '\n',
            '\u000B',
            '\u000C',
            '\r',
        )
}
