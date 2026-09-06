package kr.co.mate.mate_api.domain.matchedbidemail

import java.net.URI

/** 메일의 내부 상세 링크를 만들 수 있는 서비스 원점이다. 임의 경로와 인증정보는 허용하지 않는다. */
class MatchedBidEmailOrigin(
    val value: String,
) {
    init {
        val uri = URI(value)
        require(uri.isAbsolute && uri.scheme.lowercase() in setOf("http", "https"))
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null)
        require(uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
    }
}
