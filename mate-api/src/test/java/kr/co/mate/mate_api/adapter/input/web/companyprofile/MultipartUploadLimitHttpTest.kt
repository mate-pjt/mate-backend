package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.global.exception.GlobalExceptionHandler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** 실제 Tomcat과 운영 multipart 설정으로 파일을 받는 경로와 받지 않는 경로를 확인한다. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MultipartUploadLimitHttpTest {
    private lateinit var context: ConfigurableApplicationContext

    @BeforeAll
    fun start() {
        context =
            SpringApplicationBuilder(TestApplication::class.java)
                .web(WebApplicationType.SERVLET)
                .run(
                    "--server.port=0",
                    "--spring.config.location=classpath:config/application-api.yml",
                    "--spring.servlet.multipart.max-file-size=1KB",
                    "--spring.servlet.multipart.max-request-size=2KB",
                )
    }

    @AfterAll
    fun stop() = context.close()

    @Test
    fun `매개변수를 읽는 다른 경로로 온 파일은 읽기 전에 415와 공통 오류 응답으로 거절한다`() {
        val response = postOversizedFile("/no-file?code=1")

        assertThat(response.statusCode()).isEqualTo(415)
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json")
        assertThat(response.body()).contains("\"isSuccess\":false", "\"code\":\"C008\"", "\"message\":\"지원하지 않는 요청 형식입니다.\"")
    }

    @Test
    fun `보고서 경로는 한도를 넘는 파일을 처리하지 않고 413으로 거절한다`() {
        val response =
            postOversizedFile("/api/v1/admin/procurement-company-report-snapshots?snapshotDate=2026-01-01&reportName=UI-ADOAAA-010R")

        assertThat(response.statusCode()).isEqualTo(413)
        assertThat(response.body()).contains("PROCUREMENT_REPORT_LIMIT_EXCEEDED")
        verifyNoInteractions(context.getBean(IngestProcurementCompanyReportUseCase::class.java))
    }

    private fun postOversizedFile(path: String): HttpResponse<String> {
        val port = context.environment.getRequiredProperty("local.server.port")
        val body =
            "--B\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.tsv\"\r\n\r\n${"x".repeat(4096)}\r\n--B--\r\n"
        val request =
            HttpRequest
                .newBuilder(URI("http://127.0.0.1:$port$path"))
                .header("Content-Type", "multipart/form-data; boundary=B")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        return HttpClient.newHttpClient().use { it.send(request, HttpResponse.BodyHandlers.ofString()) }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        TomcatServletWebServerAutoConfiguration::class,
        DispatcherServletAutoConfiguration::class,
        WebMvcAutoConfiguration::class,
        MultipartAutoConfiguration::class,
        HttpMessageConvertersAutoConfiguration::class,
        JacksonAutoConfiguration::class,
    )
    @Import(
        ProcurementCompanyReportSnapshotController::class,
        MultipartUploadPathFilter::class,
        GlobalExceptionHandler::class,
        NoFileController::class,
    )
    class TestApplication {
        @Bean
        fun useCase(): IngestProcurementCompanyReportUseCase = mock(IngestProcurementCompanyReportUseCase::class.java)
    }

    @RestController
    class NoFileController {
        @PostMapping("/no-file")
        fun accept(
            @RequestParam query: MultiValueMap<String, String>,
        ): Map<String, List<String>> = query
    }
}
