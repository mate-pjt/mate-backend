package kr.co.mate.mate_api.adapter.out.mail.auth

import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kr.co.mate.mate_api.application.port.out.auth.VerificationMailPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.AppConfig
import kr.co.mate.mate_api.global.config.AuthenticationMailTemplateConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Import
import org.springframework.mail.javamail.JavaMailSenderImpl
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class LocalMailCaptureIntegrationTest {
    @Test
    fun `local sender delivers existing verification mail to unauthenticated SMTP capture`() {
        SmtpCaptureServer().use { smtp ->
            ApplicationContextRunner()
                .withInitializer(ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))
                .withUserConfiguration(LocalMailAdapterTestConfiguration::class.java)
                .withPropertyValues(
                    "spring.profiles.active=local",
                    "MAIL_HOST=127.0.0.1",
                    "MAIL_PORT=${smtp.port}",
                    "MAIL_USERNAME=",
                    "MAIL_PASSWORD=",
                    "MAIL_SMTP_AUTH=false",
                    "MAIL_STARTTLS_ENABLE=false",
                ).run { context ->
                    assertThat(context).hasNotFailed()
                    val sender = context.getBean(JavaMailSenderImpl::class.java)
                    assertThat(sender.host).isEqualTo("127.0.0.1")
                    assertThat(sender.port).isEqualTo(smtp.port)
                    assertThat(sender.username).isEmpty()
                    assertThat(sender.password).isEmpty()
                    assertThat(sender.javaMailProperties.getProperty("mail.smtp.auth")).isEqualTo("false")
                    assertThat(sender.javaMailProperties.getProperty("mail.smtp.starttls.enable")).isEqualTo("false")

                    context
                        .getBean(VerificationMailPort::class.java)
                        .sendVerificationCode(Email.of("local-capture@example.com"), GeneratedVerificationCode("4821", "digest"))
                }

            val captured = smtp.awaitMessage()
            val message =
                MimeMessage(
                    Session.getInstance(Properties()),
                    ByteArrayInputStream(captured.data.toByteArray(StandardCharsets.US_ASCII)),
                )
            assertThat(captured.mailFrom).isEqualTo("MAIL FROM:<no-reply@mate.local>")
            assertThat(captured.recipient).isEqualTo("RCPT TO:<local-capture@example.com>")
            assertThat(messageText(message.content as MimeMultipart)).contains("4821")
            assertThat(captured.data).contains("Content-Type: multipart/related")
        }
    }

    private fun messageText(multipart: MimeMultipart): String =
        (0 until multipart.count).joinToString("\n") { index ->
            when (val content = multipart.getBodyPart(index).content) {
                is MimeMultipart -> messageText(content)
                is String -> content
                else -> ""
            }
        }
}

@TestConfiguration(proxyBeanMethods = false)
@Import(
    AppConfig::class,
    AuthenticationMailTemplateConfiguration::class,
    SignupVerificationMailTemplateRenderer::class,
    SpringVerificationMailAdapter::class,
)
class LocalMailAdapterTestConfiguration

private data class CapturedMail(
    val mailFrom: String,
    val recipient: String,
    val data: String,
)

private class SmtpCaptureServer : AutoCloseable {
    private val serverSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply { soTimeout = SOCKET_TIMEOUT_MILLIS }
    private val executor = Executors.newSingleThreadExecutor()
    private val captured: Future<CapturedMail> = executor.submit<CapturedMail> { captureOneMessage() }

    val port: Int = serverSocket.localPort

    fun awaitMessage(): CapturedMail = captured.get(10, TimeUnit.SECONDS)

    override fun close() {
        serverSocket.close()
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }

    private fun captureOneMessage(): CapturedMail {
        serverSocket.accept().use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MILLIS
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.US_ASCII))
            var mailFrom = ""
            var recipient = ""
            val data = StringBuilder()

            writer.reply("220 localhost ESMTP")
            while (true) {
                val line = reader.readLine() ?: break
                when {
                    line.startsWith("EHLO ") || line.startsWith("HELO ") ->
                        writer.reply("250-localhost", "250-8BITMIME", "250 SMTPUTF8")

                    line.startsWith("MAIL FROM:") -> {
                        mailFrom = line
                        writer.reply("250 OK")
                    }

                    line.startsWith("RCPT TO:") -> {
                        recipient = line
                        writer.reply("250 OK")
                    }

                    line == "DATA" -> {
                        writer.reply("354 End data with <CR><LF>.<CR><LF>")
                        while (true) {
                            val dataLine = reader.readLine() ?: break
                            if (dataLine == ".") break
                            data.appendLine(dataLine.removePrefix(".."))
                        }
                        writer.reply("250 Accepted")
                    }

                    line == "QUIT" -> {
                        writer.reply("221 Bye")
                        break
                    }

                    else -> writer.reply("250 OK")
                }
            }
            return CapturedMail(mailFrom, recipient, data.toString())
        }
    }

    private fun BufferedWriter.reply(vararg lines: String) {
        lines.forEach {
            write(it)
            write("\r\n")
        }
        flush()
    }

    private companion object {
        const val SOCKET_TIMEOUT_MILLIS = 10_000
    }
}
