package kr.co.mate.mate_api.domain.notificationemail

/** 공고 알림을 가입 당시 이메일과 인증된 대체 이메일 중 어디로 보낼지 나타낸다. */
enum class NotificationEmailRecipientType {
    SIGNUP_EMAIL,
    ALTERNATE_EMAIL,
}
