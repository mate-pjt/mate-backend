package kr.co.mate.mate_api.application.port.input.appversion

/**
 * 웹 화면이 버전 안내에 쓸 최신·최소 지원 웹 버전을 조회하고, 관리자가 그 값을 바꾼다.
 *
 * 버전 비교와 "업데이트 필요" 판단은 화면이 자기 빌드 버전으로 한다.
 */
interface WebAppVersionUseCase {
    /**
     * 저장된 웹 버전 정보를 반환한다.
     * @return 최신·최소 지원 버전. 관리자가 정하지 않은 값은 null이다.
     */
    fun getWebAppVersion(): WebAppVersionResult

    /**
     * 웹 버전 두 값을 요청 값으로 통째로 바꾼다. 같은 요청을 다시 보내도 결과는 같다.
     *
     * 형식이 틀리면 APV001, 최소가 최신보다 높으면 APV002 업무 오류로 거절하고 아무것도 저장하지 않는다.
     * @param command 새 최신·최소 지원 버전. null은 미설정으로 되돌린다.
     * @return 저장한 뒤의 버전 정보
     */
    fun updateWebAppVersion(command: UpdateWebAppVersionCommand): WebAppVersionResult
}

/** 관리자가 저장하려는 웹 버전 두 값이다. 각 값이 null이면 미설정으로 둔다. */
data class UpdateWebAppVersionCommand(
    val latestVersion: String?,
    val minimumVersion: String?,
)

/** 저장된 웹 버전 정보다. 각 값이 null이면 아직 정하지 않은 것이다. */
data class WebAppVersionResult(
    val latestVersion: String?,
    val minimumVersion: String?,
)
