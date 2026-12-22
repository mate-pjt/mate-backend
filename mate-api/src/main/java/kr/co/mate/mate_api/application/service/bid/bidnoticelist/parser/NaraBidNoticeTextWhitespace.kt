package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

private val INNER_WHITESPACE_CONTROL = Regex("[\\t\\r\\n]+")

/**
 * 나라장터 표시 문자열의 앞뒤 공백을 떼고, 중간에 섞인 탭·줄바꿈을 공백 하나로 바꾼다.
 * 발주기관이 붙여 넣은 탭 하나 때문에 공고 전체를 버리지 않기 위해서다. 그 밖의 제어문자는 그대로 두어 뒤 검사에서 거절한다.
 */
internal fun String.normalizeNaraText(): String = trim().replace(INNER_WHITESPACE_CONTROL, " ")
