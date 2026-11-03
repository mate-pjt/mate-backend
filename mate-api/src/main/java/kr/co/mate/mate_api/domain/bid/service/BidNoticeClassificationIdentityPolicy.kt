package kr.co.mate.mate_api.domain.bid.service

/** 공고 분류번호의 canonical 형식과 overflow 없는 숫자 의미 순서를 정의한다. */
object BidNoticeClassificationIdentityPolicy {
    /**
     * 0 또는 선행 0 없는 양의 ASCII 정수인지 확인한다.
     *
     * @param value 원천 분류번호를 정규화한 문자열
     * @return 최대 50자의 유효한 분류번호이면 true
     */
    fun isCanonical(value: String): Boolean =
        value.length in 1..MAX_LENGTH &&
            (value == "0" || value.first() in '1'..'9') &&
            value.all { it in '0'..'9' }

    /** canonical 분류번호를 문자열 길이와 사전식 순서로 비교해 숫자 의미 순서를 만든다. */
    val comparator: Comparator<String> =
        Comparator { left, right ->
            left.length.compareTo(right.length).takeIf { it != 0 } ?: left.compareTo(right)
        }

    private const val MAX_LENGTH = 50
}
