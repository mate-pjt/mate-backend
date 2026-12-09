package kr.co.mate.mate_api.adapter.out.persistence.appversion

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.appversion.WebAppVersionPort
import kr.co.mate.mate_api.domain.appversion.WebAppVersions
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

@SpringBootTest(properties = ["mate.internal-api.ingestion-token=app-version-test", "mate.internal-api.token-required=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class WebAppVersionPersistenceAdapterTest {
    @Autowired private lateinit var port: WebAppVersionPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    private val first = OffsetDateTime.of(2026, 12, 4, 9, 0, 0, 0, ZoneOffset.UTC)

    @Test
    fun `저장을 반복해도 WEB 행 하나를 덮어쓴다`() {
        jdbc.execute("DELETE FROM app_versions")
        assertThat(port.find()).isNull()

        port.save(WebAppVersions.of("1.2.0", "1.0.0"), first)
        port.save(WebAppVersions.of("1.3.0", null), first.plusHours(1))

        val saved = port.find()!!
        assertThat(saved.latest?.value).isEqualTo("1.3.0")
        assertThat(saved.minimum).isNull()
        assertThat(jdbc.queryForList("SELECT platform FROM app_versions", String::class.java)).containsExactly("WEB")
        assertThat(jdbc.queryForObject("SELECT updated_at = ? FROM app_versions", Boolean::class.java, first.plusHours(1))).isTrue()
    }

    // 실패한 문장은 테스트 트랜잭션을 중단시키므로 CHECK 위반은 테스트마다 하나씩 확인한다.
    @Test
    fun `DB는 숫자 1~3마디가 아닌 버전을 거절한다`() {
        assertThatThrownBy {
            jdbc.update("INSERT INTO app_versions(platform, latest_version, updated_at) VALUES ('WEB', 'v1', now())")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `DB는 WEB 외 플랫폼을 거절한다`() {
        assertThatThrownBy {
            jdbc.update("INSERT INTO app_versions(platform, updated_at) VALUES ('IOS', now())")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
