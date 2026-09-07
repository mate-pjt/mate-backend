package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import jakarta.mail.MessagingException
import jakarta.mail.SendFailedException
import jakarta.mail.internet.InternetAddress
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException
import org.eclipse.angus.mail.smtp.SMTPSendFailedException
import org.springframework.mail.MailSendException
import org.springframework.stereotype.Component
import java.util.Collections
import java.util.IdentityHashMap

/** Angus의 실제 명령·응답과 수신자 근거를 해석한다. 예외 문구는 개인정보와 공급자 표현이 섞이므로 사용하지 않는다. */
@Component
class MatchedBidEmailSmtpOutcomeClassifier {
    /**
     * @param error 한 수신자에게 제출한 JavaMail 호출의 오류. 원문을 로그로 전달하지 않는다.
     * @param recipient 이번 시도에 고정한 유일한 수신처
     * @return 최종 DATA 접수 확인은 ACCEPTED, 명확한 4xx/5xx 거절은 미접수, 그 외는 UNKNOWN
     */
    fun classify(
        error: Exception,
        recipient: Email,
    ): MatchedBidEmailSendOutcome {
        val failures = chain(error)
        val smtp = failures.filterIsInstance<SMTPSendFailedException>()
        // Angus reportSuccess/부분 성공 예외는 DATA 종료 성공 뒤에도 발생한다. 배열만으로는 RCPT 성공과 구분되지 않는다.
        if (smtp.any { it.command == "." && it.returnCode == 250 && it.validSentAddresses?.any { a -> matches(a, recipient) } == true }) {
            return MatchedBidEmailSendOutcome.ACCEPTED
        }
        if (failures.filterIsInstance<SendFailedException>().any { !it.validSentAddresses.isNullOrEmpty() }) {
            return MatchedBidEmailSendOutcome.UNKNOWN
        }
        val codes =
            smtp
                .filter {
                    it.command == "." || it.command == "DATA" || it.command.startsWith("MAIL FROM:") || it.command.startsWith("RCPT TO:")
                }.map { it.returnCode }
        if (codes.isNotEmpty()) return rejected(codes)
        // RCPT 전체 실패는 일반 SendFailedException에 주소별 코드가 연결된다. 해당 수신자의 미전송 배열도 함께 확인한다.
        val unsent =
            failures.filterIsInstance<SendFailedException>().any {
                (it.validUnsentAddresses.orEmpty().toList() + it.invalidAddresses.orEmpty().toList()).any { a -> matches(a, recipient) }
            }
        val addressCodes =
            failures
                .filterIsInstance<SMTPAddressFailedException>()
                .filter {
                    it.command.startsWith("RCPT TO:") && matches(it.address, recipient)
                }.map { it.returnCode }
        return if (unsent && addressCodes.isNotEmpty()) rejected(addressCodes) else MatchedBidEmailSendOutcome.UNKNOWN
    }

    /** 서로 모순된 응답이나 응답 유실은 미접수로 추측하지 않는다. 확정된 같은 응답 범위만 재시도 판단에 넘긴다. */
    private fun rejected(codes: List<Int>): MatchedBidEmailSendOutcome =
        when {
            codes.all { it in 400..499 } -> MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED
            codes.all { it in 500..599 } -> MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED
            else -> MatchedBidEmailSendOutcome.UNKNOWN
        }

    /** 표시 이름이 아니라 실제 주소가 유일한 발송 수신처인지 확인한다. 다른 주소의 성공 근거는 사용하지 않는다. */
    private fun matches(
        address: jakarta.mail.Address,
        recipient: Email,
    ): Boolean = address is InternetAddress && address.address.equals(recipient.value, ignoreCase = true)

    /** 중첩·다음 예외와 Spring 실패 맵을 순환 없이 제한 탐색한다. 예외를 문자열로 바꾸거나 메일 객체를 반환하지 않는다. */
    private fun chain(error: Throwable): List<Throwable> {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val pending = ArrayDeque<Throwable>()
        pending.add(error)
        while (pending.isNotEmpty() && seen.size < 32) {
            val next = pending.removeFirst()
            if (!seen.add(next)) continue
            next.cause?.let(pending::add)
            if (next is MessagingException) next.nextException?.let(pending::add)
            if (next is MailSendException) next.failedMessages.values.forEach(pending::add)
        }
        return seen.toList()
    }
}
