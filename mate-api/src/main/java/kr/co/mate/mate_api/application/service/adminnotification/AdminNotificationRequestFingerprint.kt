package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.RetryAdminNotificationCommand
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** 정규화된 업무 필드만 고정 순서로 구분해 해시한다. 요청 키는 UUID 저장 키이며 주체와 시각은 재전송 비교에서 제외한다. */
internal object AdminNotificationRequestFingerprint {
    /**
     * 대상·최종 문구·출처를 구분한다. null과 빈 문자열, 다른 필드의 연결이 같은 바이트가 되지 않는다.
     * @param command 도메인 정규화를 마친 이번 확정 입력. UUID 키·인증 주체는 비교 필드에서 제외한다.
     * @return 재전송 비교에 쓰는 소문자 SHA-256 64자리
     */
    fun confirm(command: ConfirmAdminNotificationCommand): String =
        digest {
            field("admin-notification-confirm-v1")
            field(command.target.type.name)
            number(command.target.companyId)
            number(command.target.accountId)
            field(command.content.title)
            field(command.content.body)
            field(command.content.actionPath)
            number(command.templateReference?.templateId)
            number(command.templateReference?.expectedRevision)
        }

    /**
     * 재처리 요청은 발송 ID와 기대 버전만 비교하며, 후속 처리 결과는 해시에 포함하지 않는다.
     * @param command 양수 발송 ID와 기대 버전을 포함한 재처리 입력. 키·주체는 제외한다.
     * @return 재처리 입력 비교에 쓰는 소문자 SHA-256 64자리
     */
    fun retry(command: RetryAdminNotificationCommand): String =
        digest {
            field("admin-notification-retry-v1")
            number(command.dispatchId)
            number(command.expectedRevision)
        }

    /** 문자열은 UTF-8 바이트 길이 뒤에 쓰고 null은 -1로 구분한다. */
    private fun DataOutputStream.field(value: String?) {
        if (value == null) {
            writeInt(-1)
        } else {
            val bytes = value.toByteArray(Charsets.UTF_8)
            writeInt(bytes.size)
            write(bytes)
        }
    }

    /** 선택 ID의 부재와 숫자 0을 다른 바이트로 기록한다. */
    private fun DataOutputStream.number(value: Long?) {
        writeBoolean(value != null)
        if (value != null) writeLong(value)
    }

    /** 메모리 스트림을 닫은 뒤 SHA-256의 소문자 64자리만 돌려주며 입력을 로그에 쓰지 않는다. */
    private fun digest(writeFields: DataOutputStream.() -> Unit): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.writeFields() }
        return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
