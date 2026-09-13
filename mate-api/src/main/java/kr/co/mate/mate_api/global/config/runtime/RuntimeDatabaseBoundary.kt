package kr.co.mate.mate_api.global.config.runtime

import java.net.URI

/** JDBC URL에 다른 계정·DB·드라이버 옵션을 숨겨 넣지 못하도록 단일 PostgreSQL 접속 형태를 제한한다. */
internal object RuntimeDatabaseBoundary {
    /**
     * dev/prod 논리 DB와 앱 계정을 검사한다. 물리 호스트 격리는 네트워크 및 DB 권한의 별도 책임이다.
     * @param profile 공유 개발 dev 또는 운영 prod
     * @param url 최종 우선순위가 적용된 JDBC URL이며 오류에 포함하지 않는다
     * @param username 최종 앱 접속 계정
     * @throws IllegalStateException 단일 호스트 URL·DB·계정·운영 TLS 계약을 위반하는 경우
     */
    fun validate(
        profile: String,
        url: String,
        username: String,
    ) {
        // DB명 검증 전 엄격한 URI 형태를 확인하여 드라이버의 multi-host·별도 user/password 해석을 막는다.
        val environment = if (profile == "prod") "prod" else "test"
        valid(username == "mate_${environment}_app", "spring.datasource.username")
        valid(url.startsWith("jdbc:postgresql://"), "spring.datasource.url")
        val uri = runCatching { URI(url.removePrefix("jdbc:")) }.getOrNull()
        valid(
            uri != null &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null &&
                uri.fragment == null &&
                (uri.port == -1 || uri.port in 1..65535) &&
                uri.rawPath == "/mate_$environment",
            "spring.datasource.url",
        )
        val options = linkedMapOf<String, String>()
        uri!!.rawQuery?.split('&')?.forEach { part ->
            val pieces = part.split('=', limit = 2)
            valid(pieces.size == 2 && pieces[0] in queryKeys && pieces[0] !in options, "spring.datasource.url")
            valid(pieces[1].isNotBlank() && '%' !in pieces[1] && '+' !in pieces[1], "spring.datasource.url")
            options[pieces[0]] = pieces[1]
        }
        if (profile == "prod") {
            valid(options["sslmode"] == "verify-full" && !options["sslrootcert"].isNullOrBlank(), "spring.datasource.url")
        }
    }

    private fun valid(
        condition: Boolean,
        key: String,
    ) {
        check(condition) { "런타임 DB 경계 위반: $key" }
    }

    private val queryKeys =
        setOf("sslmode", "sslrootcert", "connectTimeout", "socketTimeout", "ApplicationName", "tcpKeepAlive")
}
