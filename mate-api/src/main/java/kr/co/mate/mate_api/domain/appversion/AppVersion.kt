package kr.co.mate.mate_api.domain.appversion

import kr.co.mate.mate_api.global.exception.AppVersionErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/**
 * 숫자 1~3마디로 된 버전 문자열이다(예: `1`, `1.2`, `1.2.0`).
 *
 * 크기 비교는 마디별 숫자로 하고 빠진 마디는 0으로 본다. 그래서 `1.10`은 `1.9`보다 높고 `1.2`와 `1.2.0`은 같은 높이다.
 * 마디당 9자리까지만 받아 Int 범위를 넘지 않는다. 같은 형식을 DB CHECK도 검사한다.
 */
class AppVersion private constructor(
    /** 관리자가 입력한 원래 문자열이다. 화면에도 그대로 내려간다. */
    val value: String,
) : Comparable<AppVersion> {
    private val segments: List<Int> = value.split('.').map(String::toInt)

    /**
     * 두 버전의 높이를 마디별 숫자로 비교한다.
     * @param other 비교할 버전
     * @return 이 버전이 낮으면 음수, 같은 높이면 0, 높으면 양수
     */
    override fun compareTo(other: AppVersion): Int =
        (0 until MAX_SEGMENTS)
            .map { segments.getOrElse(it) { 0 }.compareTo(other.segments.getOrElse(it) { 0 }) }
            .firstOrNull { it != 0 } ?: 0

    companion object {
        private const val MAX_SEGMENTS = 3
        private val FORMAT = Regex("^[0-9]{1,9}(\\.[0-9]{1,9}){0,2}$")

        /**
         * 입력 문자열이 버전 형식인지 확인한다. 앞뒤 공백도 형식 오류로 본다.
         * @param value 관리자 요청 또는 DB에 저장된 버전 문자열
         * @return 비교할 수 있는 버전
         * @throws MateException 형식이 맞지 않으면 APV001
         */
        fun parse(value: String): AppVersion {
            if (!FORMAT.matches(value)) throw MateException(AppVersionErrorCode.INVALID_VERSION_FORMAT)
            return AppVersion(value)
        }
    }
}

/**
 * 웹의 최신 버전과 최소 지원 버전 한 쌍이다. 각 값이 null이면 아직 정하지 않은 것이다.
 *
 * 둘 다 있으면 최소 지원 버전이 최신 버전보다 높을 수 없다. 높으면 어떤 배포 버전도 지원 범위에 들지 않기 때문이다.
 */
class WebAppVersions private constructor(
    val latest: AppVersion?,
    val minimum: AppVersion?,
) {
    companion object {
        /** 아무 값도 정하지 않은 상태다. 저장된 행이 없을 때 쓴다. */
        val NONE = WebAppVersions(null, null)

        /**
         * 두 문자열을 버전으로 바꾸고 최소·최신 순서를 확인한다.
         * @param latest 최신 버전 문자열. null이면 미설정
         * @param minimum 최소 지원 버전 문자열. null이면 미설정
         * @return 규칙을 만족하는 버전 쌍
         * @throws MateException 형식이 맞지 않으면 APV001, 최소가 최신보다 높으면 APV002
         */
        fun of(
            latest: String?,
            minimum: String?,
        ): WebAppVersions {
            val latestVersion = latest?.let(AppVersion::parse)
            val minimumVersion = minimum?.let(AppVersion::parse)
            if (latestVersion != null && minimumVersion != null && minimumVersion > latestVersion) {
                throw MateException(AppVersionErrorCode.MINIMUM_ABOVE_LATEST)
            }
            return WebAppVersions(latestVersion, minimumVersion)
        }
    }
}
