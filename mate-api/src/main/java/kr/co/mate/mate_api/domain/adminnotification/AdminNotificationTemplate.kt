package kr.co.mate.mate_api.domain.adminnotification

/**
 * 템플릿에 저장할 이름과 내용이다. 비활성·revision·출처 이력은 저장 경계가 별도로 관리한다.
 * @param name 목록에 표시할 이름으로 정규화 뒤 1~100 코드포인트다.
 * @param content 이후 발송에서 복사하거나 수정해 사용할 문구
 * @throws kr.co.mate.mate_api.global.exception.MateException 이름이 길이·Unicode 규칙을 위반하는 경우
 */
class AdminNotificationTemplate(
    name: String,
    val content: AdminNotificationContent,
) {
    val name: String = AdminNotificationTextPolicy.normalizeName(name, 100)
}
