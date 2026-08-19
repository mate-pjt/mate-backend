package kr.co.mate.mate_api.domain.bid.service

/** 공고 분류번호의 canonical 형식과 overflow 없는 숫자 의미 순서를 정의한다. */
object BidNoticeClassificationIdentityPolicy {
    /** ASCII 양의 10진 문자열이며 공통 source 최대 길이를 넘지 않는지 확인한다. */
    fun isCanonical(value: String): Boolean =
        value.length in 1..MAX_LENGTH &&
            value.first() in '1'..'9' &&
            value.all { it in '0'..'9' }

    /** canonical 분류번호를 문자열 길이와 사전식 순서로 비교해 숫자 의미 순서를 만든다. */
    val comparator: Comparator<String> =
        Comparator { left, right ->
            left.length.compareTo(right.length).takeIf { it != 0 } ?: left.compareTo(right)
        }

    private const val MAX_LENGTH = 50
}
