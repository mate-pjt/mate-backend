package kr.co.mate.mate_api.adapter.out.mail.transport

import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.springframework.core.io.ClassPathResource
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.util.Date
import java.util.Properties

/** SMTP 연결 설정에 의존하지 않고 본문과 헤더를 UTF-8 MIME으로 한 번 확정한다. */
@Component
class MimeMailComposer(
    private val clock: Clock,
) {
    /**
     * @param from 기능 설정에 지정된 단일 발신 주소
     * @param recipient 이번 발송에 고정한 단일 수신 주소. 다중 주소와 그룹은 허용하지 않는다.
     * @param subject 기능별 adapter가 작성한 제목
     * @param text 일반 텍스트 본문
     * @param html HTML 대체 본문. null이면 일반 텍스트만, 값이 있으면 text와 HTML을 함께 인코딩한다.
     * @param inlinePng HTML에서 참조할 메일 내장 이미지. 생략하면 기존 본문만 인코딩한다.
     * @return 동일 발신·수신 정보와 크기 측정 가능한 전체 MIME bytes
     * @throws IllegalStateException 주소 또는 MIME 작성 실패. 입력값이나 라이브러리 오류 원문은 포함하지 않는다.
     */
    fun compose(
        from: String,
        recipient: String,
        subject: String,
        text: String,
        html: String? = null,
        inlinePng: InlinePng? = null,
    ): PreparedMail =
        try {
            // 한 주소만 파싱해 envelope와 MIME 헤더가 서로 다른 수신처를 가리키지 않게 한다.
            val fromAddress = singleAddress(from)
            val toAddress = singleAddress(recipient)
            val mime = MimeMessage(Session.getInstance(Properties()))
            require(inlinePng == null || html != null)
            val mode =
                when {
                    inlinePng != null -> MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED
                    html != null -> MimeMessageHelper.MULTIPART_MODE_MIXED
                    else -> MimeMessageHelper.MULTIPART_MODE_NO
                }
            val helper = MimeMessageHelper(mime, mode, "UTF-8")
            helper.setFrom(fromAddress)
            helper.setTo(toAddress)
            helper.setSubject(subject)
            if (html == null) helper.setText(text) else helper.setText(text, html)
            // 본문 뒤에 그림을 연결해야 수신 앱이 HTML의 cid 참조를 같은 메일에서 찾는다.
            if (inlinePng != null) helper.addInline(inlinePng.contentId, inlinePng.resource, "image/png")
            mime.sentDate = Date.from(clock.instant())
            // 경계 문자열과 헤더를 확정한 뒤 전송에 사용할 bytes 자체를 크기 검사 대상으로 넘긴다.
            mime.saveChanges()
            val bytes = ByteArrayOutputStream().also { mime.writeTo(it) }.toByteArray()
            PreparedMail(fromAddress.address, toAddress.address, bytes)
        } catch (_: Exception) {
            throw IllegalStateException("Mail composition failed")
        }

    /** 쉼표로 늘어난 수신처·그룹과 헤더 줄바꿈을 거절한다. 파싱 오류 원문은 compose 경계에서 제거한다. */
    private fun singleAddress(value: String): InternetAddress {
        require('\r' !in value && '\n' !in value)
        val address = InternetAddress.parse(value, true).single()
        require(!address.isGroup)
        address.validate()
        return address
    }
}

/** HTML의 cid와 서버에 포함된 배너를 연결한다. 수신 시 외부 이미지를 요청하지 않는다. */
class InlinePng(
    val contentId: String,
    val resource: ClassPathResource,
)
