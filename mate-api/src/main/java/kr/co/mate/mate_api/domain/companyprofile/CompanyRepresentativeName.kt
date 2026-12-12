package kr.co.mate.mate_api.domain.companyprofile

/**
 * 소속 신청자가 이름 전체를 보지 않고도 회사를 구분할 수 있게 대표자 이름을 가린다.
 * 공백을 빼고 한 글자면 전부 가리고, 두 글자면 첫 글자만, 세 글자 이상이면 처음과 끝만 남긴다.
 *
 * @param representativeName 회사에 등록된 대표자 이름
 * @return 가린 글자를 별표로 표시한 이름. 미등록이거나 공백뿐이면 null이다.
 */
internal fun maskCompanyRepresentativeName(representativeName: String?): String? {
    val name = representativeName?.filterNot(Char::isWhitespace) ?: return null
    val length = name.codePointCount(0, name.length)
    if (length == 0) return null
    if (length == 1) return "*"
    if (length == 2) return Character.toString(name.codePointAt(0)) + "*"
    return buildString {
        appendCodePoint(name.codePointAt(0))
        append("*".repeat(length - 2))
        appendCodePoint(name.codePointBefore(name.length))
    }
}
