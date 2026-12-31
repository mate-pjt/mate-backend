package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.ClassPathResource
import org.springframework.util.unit.DataSize

class ProcurementCompanyReportPropertiesTest {
    @Test
    fun `기본 한도는 조달업체 전체 보고서를 받고 multipart 한도가 parser 한도보다 크다`() {
        // 실행하는 컴퓨터의 환경변수가 아니라 YAML 기본값만 본다.
        val environment = StandardEnvironment()
        environment.propertySources.map { it.name }.forEach { environment.propertySources.remove(it) }
        YamlPropertySourceLoader()
            .load("application-api", ClassPathResource("config/application-api.yml"))
            .forEach(environment.propertySources::addLast)
        val binder = Binder.get(environment)

        val properties =
            binder.bind("mate.company-profile.report-ingestion", ProcurementCompanyReportProperties::class.java).get()
        val multipartFile = binder.bind("spring.servlet.multipart.max-file-size", DataSize::class.java).get()
        val multipartRequest = binder.bind("spring.servlet.multipart.max-request-size", DataSize::class.java).get()

        assertThat(properties.maxRows).isGreaterThanOrEqualTo(FULL_REPORT_ROWS)
        assertThat(properties.maxFileBytes).isGreaterThanOrEqualTo(FULL_REPORT_BYTES)
        assertThat(multipartFile.toBytes()).isGreaterThan(properties.maxFileBytes)
        assertThat(multipartRequest).isGreaterThan(multipartFile)
    }

    private companion object {
        // 2026-12-29 기준 전체 보고서를 업로드 형식으로 바꾼 파일의 크기다.
        const val FULL_REPORT_ROWS = 904_284
        const val FULL_REPORT_BYTES = 89_782_166L
    }
}
