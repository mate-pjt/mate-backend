package kr.co.mate.mate_api.domain.companyprofile

/**
 * 소속 신청 전에 회사를 구분할 수 있도록 대표자 이름의 처음과 끝만 남긴다.
 * 공백을 빼고 두 글자 이하면 처음과 끝만으로도 이름 전체가 드러나므로 모두 가린다.
 *
 * @param representativeName 회사에 등록된 대표자 이름
 * @return 가운데 글자를 별표로 가린 이름. 미등록이거나 공백뿐이면 null이다.
 */
internal fun maskCompanyRepresentativeName(representativeName: String?): String? {
    val name = representativeName?.filterNot(Char::isWhitespace) ?: return null
    val length = name.codePointCount(0, name.length)
    if (length == 0) return null
    if (length <= 2) return "*".repeat(length)
    return buildString {
        appendCodePoint(name.codePointAt(0))
        append("*".repeat(length - 2))
        appendCodePoint(name.codePointBefore(name.length))
    }
}
