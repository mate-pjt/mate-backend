package kr.co.mate.mate_api.domain.adminnotification

/**
 * 발송마다 확정해 보관할 평문 내용이다. 템플릿의 원본 내용과 독립된 값이다.
 * @param title 정규화 후 1~300 코드포인트의 한 줄 제목
 * @param body 정규화 후 1~5000 코드포인트의 평문 본문으로 LF와 탭을 허용한다.
 * @param actionPath 최대 1000 코드포인트의 앱 내부 절대 경로. null이면 이동 링크가 없다.
 * @throws kr.co.mate.mate_api.global.exception.MateException 길이·문자·경로 규칙을 위반하는 경우
 */
class AdminNotificationContent(
    title: String,
    body: String,
    actionPath: String? = null,
) {
    val title: String = AdminNotificationTextPolicy.normalize(title, 300, multiline = false)
    val body: String = AdminNotificationTextPolicy.normalize(body, 5000, multiline = true)
    val actionPath: String? = actionPath?.let(AdminNotificationTextPolicy::normalizePath)
}
