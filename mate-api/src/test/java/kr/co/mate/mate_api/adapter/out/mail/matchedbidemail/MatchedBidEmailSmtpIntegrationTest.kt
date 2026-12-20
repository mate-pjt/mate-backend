package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpMailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpOutcomeClassifier
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@Timeout(15)
class MatchedBidEmailSmtpIntegrationTest {
    @Test
    fun send_finalData250_recordsActualSubmissionAsAccepted() {
        SmtpFixture("ACCEPT", 250).use { server ->
            assertThat(send(server)).isEqualTo(MatchedBidEmailSendOutcome.ACCEPTED)
            val observed = server.result()
            assertThat(observed.dataCompleted).isTrue()
            assertThat(observed.commands).contains("MAIL FROM:<sender@example.com>", "RCPT TO:<receiver@example.com>", "DATA")
            assertThat(observed.mime)
                .contains("MIME-Version: 1.0", "multipart/mixed", "multipart/related")
                .contains("multipart/alternative", "Content-ID: <mate-bid-banner>")
        }
    }

    @ParameterizedTest
    @CsvSource("MAIL,451", "MAIL,550", "RCPT,451", "RCPT,550", "DATA,451", "DATA,550", "FINAL,451", "FINAL,550")
    fun send_explicitRejection_classifiesActualAngusFailure(
        stage: String,
        code: Int,
    ) {
        SmtpFixture(stage, code).use { server ->
            assertThat(send(server)).isEqualTo(
                if (code == 451) MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED else MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED,
            )
            val observed = server.result()
            assertThat(observed.rejected).isTrue()
            assertThat(observed.dataCompleted).isEqualTo(stage == "FINAL")
        }
    }

    @Test
    fun send_finalDataResponseLost_preservesUnknownDespiteBodyReceived() {
        SmtpFixture("LOST", 0).use { server ->
            assertThat(send(server)).isEqualTo(MatchedBidEmailSendOutcome.UNKNOWN)
            assertThat(server.result().dataCompleted).isTrue()
        }
    }

    private fun send(server: SmtpFixture): MatchedBidEmailSendOutcome {
        val sender = JavaMailSenderImpl()
        sender.host = "127.0.0.1"
        sender.port = server.port
        sender.javaMailProperties.apply {
            setProperty("mail.smtp.connectiontimeout", "2000")
            setProperty("mail.smtp.timeout", "2000")
            setProperty("mail.smtp.writetimeout", "2000")
            setProperty("mail.smtp.localhost", "localhost")
            setProperty("mail.smtp.auth", "false")
            setProperty("mail.smtp.starttls.enable", "false")
        }
        return MatchedBidEmailMailAdapter(
            SmtpMailTransport(sender, SmtpOutcomeClassifier()),
            MatchedBidEmailRenderer(),
            MimeMailComposer(Clock.fixed(Instant.parse("2026-09-06T00:00:00Z"), ZoneOffset.UTC)),
        ).send(
            MatchedBidEmailPayload(
                Email.of("receiver@example.com"),
                Email.of("sender@example.com"),
                MatchedBidEmailOrigin("https://example.com"),
                listOf(
                    MatchedBidEmailCard(
                        178,
                        "격리 공고",
                        BidType.GOODS,
                        null,
                        null,
                        null,
                        listOf(MatchedBidEmailClassification("1", 100.toBigDecimal())),
                    ),
                ),
                LocalDate.of(2026, 9, 6),
            ),
            5242880,
        ).outcome
    }

    private data class Observed(
        val commands: List<String>,
        val mime: String,
        val dataCompleted: Boolean,
        val rejected: Boolean,
    )

    /** 메일 릴레이 없이 단 한 연결의 프로토콜만 재현한다. 최종 응답 유실은 본문 수신 후 socket 종료다. */
    private class SmtpFixture(
        private val stage: String,
        private val code: Int,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 3000 }
        private val active = AtomicReference<Socket?>()
        private val executor = Executors.newSingleThreadExecutor()
        val port: Int = server.localPort
        private val future = executor.submit<Observed> { serve() }

        fun result(): Observed = future.get(5, TimeUnit.SECONDS)

        private fun serve(): Observed =
            server.accept().use { socket ->
                active.set(socket)
                socket.soTimeout = 3000
                val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                val writer = socket.getOutputStream().bufferedWriter(Charsets.US_ASCII)

                fun reply(value: String) {
                    writer.write("$value\r\n")
                    writer.flush()
                }
                val commands = mutableListOf<String>()
                val body = StringBuilder()
                var receiving = false
                var completed = false
                var rejected = false
                reply("220 localhost isolated SMTP")
                while (true) {
                    val line = reader.readLine() ?: break
                    if (receiving) {
                        if (line != ".") {
                            check(body.length < 1024 * 1024)
                            body.append(line).append('\n')
                            continue
                        }
                        receiving = false
                        completed = true
                        if (stage == "LOST") break
                        if (stage == "FINAL") {
                            rejected = true
                            reply("$code isolated final rejection")
                        } else {
                            reply("250 isolated accepted")
                        }
                        continue
                    }
                    commands.add(line)
                    check(commands.size < 30)
                    when {
                        line.startsWith("EHLO ") || line.startsWith("HELO ") -> reply("250 localhost")
                        (stage == "MAIL" && line.startsWith("MAIL FROM:")) ||
                            (stage == "RCPT" && line.startsWith("RCPT TO:")) ||
                            (stage == "DATA" && line == "DATA") -> {
                            rejected = true
                            reply("$code isolated rejection")
                        }
                        line.startsWith("MAIL FROM:") || line.startsWith("RCPT TO:") || line == "RSET" -> reply("250 ok")
                        line == "DATA" -> {
                            receiving = true
                            reply("354 end with dot")
                        }
                        line == "QUIT" -> {
                            reply("221 bye")
                            break
                        }
                        else -> error("Unexpected fixture SMTP command")
                    }
                }
                Observed(commands, body.toString(), completed, rejected)
            }

        override fun close() {
            try {
                active.get()?.close()
            } finally {
                server.close()
                executor.shutdownNow()
                check(executor.awaitTermination(5, TimeUnit.SECONDS))
            }
        }
    }
}
