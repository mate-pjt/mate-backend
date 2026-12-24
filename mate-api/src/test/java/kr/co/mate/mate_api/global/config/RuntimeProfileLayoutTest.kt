package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.FileSystemResource
import java.nio.file.Files
import java.nio.file.Path

class RuntimeProfileLayoutTest {
    @DisplayName("개발 DB 설정은 필수 Parameter Store import와 연결 풀 정책만 소유한다")
    @Test
    fun devProfile_requiresRemoteDatabaseWithoutLocalCredentials() {
        val devProperties =
            YamlPropertySourceLoader()
                .load("application-dev", FileSystemResource("src/main/resources/application-dev.yml"))
                .single()

        assertThat(devProperties.getProperty("spring.config.import")).isEqualTo("aws-parameterstore:/mate/test/backend/")
        assertThat(devProperties.getProperty("spring.datasource.hikari.maximum-pool-size")).isEqualTo(5)
        assertThat(devProperties.getProperty("spring.datasource.hikari.minimum-idle")).isEqualTo(1)
        assertThat(devProperties.getProperty("spring.flyway.enabled")).isEqualTo(false)
        assertThat(devProperties.containsProperty("spring.datasource.url")).isFalse()
        assertThat(devProperties.containsProperty("spring.datasource.password")).isFalse()
        assertThat(devProperties.containsProperty("spring.jpa.hibernate.ddl-auto")).isFalse()
    }

    @DisplayName("운영은 관리자·내부 API까지 담긴 자동 생성 API 문서를 공개하지 않는다")
    @Test
    fun prodProfile_disablesGeneratedApiDocuments() {
        val prodProperties =
            YamlPropertySourceLoader()
                .load("application-prod", FileSystemResource("src/main/resources/application-prod.yml"))
                .single()

        assertThat(prodProperties.getProperty("springdoc.api-docs.enabled")).isEqualTo(false)
        assertThat(prodProperties.getProperty("springdoc.swagger-ui.enabled")).isEqualTo(false)
    }

    @Test
    fun commonApiYaml_hasNoProfileDocumentsAndObsoleteFilesAreRemoved() {
        val common =
            YamlPropertySourceLoader()
                .load("application-api", FileSystemResource("src/main/resources/config/application-api.yml"))
                .single()
        assertThat(common.containsProperty("spring.config.activate.on-profile")).isFalse()
        listOf("application-local.yml", "config/application-db.yml", "config/application-mail.yml").forEach {
            assertThat(Files.exists(Path.of("src/main/resources", it))).isFalse()
        }
    }

    @Test
    fun testProfile_isOnlyAvailableFromTestResources() {
        assertThat(Files.exists(Path.of("src/main/resources/application-test.yml"))).isFalse()
        assertThat(Files.exists(Path.of("src/test/resources/application-test.yml"))).isTrue()
        val testProperties =
            YamlPropertySourceLoader()
                .load("test", FileSystemResource("src/test/resources/application-test.yml"))
                .single()
        assertThat(testProperties.containsProperty("spring.config.import")).isFalse()
        assertThat(testProperties.getProperty("mate.runtime.scheduling-enabled")).isEqualTo(false)
    }

    @Test
    fun requiredRemoteValues_haveNoMainYamlFallbacks() {
        val remoteKeys =
            listOf(
                "spring.datasource.url",
                "spring.datasource.username",
                "spring.datasource.password",
                "spring.mail.host",
                "spring.mail.port",
                "spring.mail.username",
                "spring.mail.password",
                "mate.notification-email.from",
                "mate.notification-email.verification-key",
                "mate.company-membership.invitation-mail.from",
                "mate.company-document.storage.bucket",
                "mate.company-document.ocr.base-url",
                "mate.company-document.ocr.internal-token",
                "mate.auth.http.frontend-origin",
                "mate.auth.google.client-id",
                "mate.auth.google.client-secret",
                "mate.auth.google.redirect-uri",
                "mate.auth.oauth-security.encryption-key",
                "mate.business-verification.nts.service-key",
                "mate.business-verification.nara.service-key",
                "mate.api.nara-market.service-key",
                "mate.jwt.current-key.id",
                "mate.jwt.current-key.base64-key",
                "mate.internal-api.ingestion-token",
            )
        listOf("application.yml", "config/application-api.yml", "application-dev.yml", "application-prod.yml").forEach { file ->
            val properties = YamlPropertySourceLoader().load(file, FileSystemResource("src/main/resources/$file")).single()
            remoteKeys.forEach { key ->
                assertThat(properties.containsProperty(key))
                    .describedAs("필수 원격 설정 %s의 대체값을 %s에 두지 않는다", key, file)
                    .isFalse()
            }
        }
    }

    @Test
    fun testProfile_overridesCommonDefaultsAndRetainsUnchangedPolicies() {
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=test")
            .run { context ->
                assertThat(context).hasNotFailed()
                val environment = context.environment
                val common = environment.propertySources.single { it.name.contains("config/application-api.yml") }
                assertThat(common.getProperty("mate.company-document.cleanup.scheduler-enabled")).isEqualTo(true)
                assertThat(environment.getProperty("mate.company-document.cleanup.scheduler-enabled", Boolean::class.java)).isFalse()
                assertThat(common.getProperty("mate.auth.http.refresh-cookie-secure")).isEqualTo(true)
                assertThat(environment.getProperty("mate.auth.http.refresh-cookie-secure", Boolean::class.java)).isFalse()
                assertThat(environment.getProperty("mate.company-document.storage.sse-required", Boolean::class.java)).isTrue()
                assertThat(environment.getProperty("spring.cloud.aws.parameterstore.enabled", Boolean::class.java)).isFalse()
            }
    }

    @DisplayName("docker-compose의 기본 PostgreSQL DB는 mate_app이다")
    @Test
    fun dockerComposePostgres_defaultDatabase_isMateApp() {
        val dockerComposeProperties =
            YamlPropertySourceLoader()
                .load("docker-compose", FileSystemResource("docker-compose.yml"))
                .first()

        assertThat(dockerComposeProperties.getProperty("services.postgres.environment.POSTGRES_DB"))
            .isEqualTo("mate_app")
        assertThat(dockerComposeProperties.getProperty("services.postgres.environment.POSTGRES_USER"))
            .isEqualTo("mate")
        assertThat(dockerComposeProperties.getProperty("services.postgres.environment.POSTGRES_PASSWORD"))
            .isEqualTo("mate1234")
        assertThat(dockerComposeProperties.getProperty("services.postgres.volumes[1]"))
            .isEqualTo("./docker/postgres/init:/docker-entrypoint-initdb.d:ro")
    }

    @DisplayName("docker-compose의 Mailpit SMTP/UI는 loopback에만 노출되고 PostgreSQL과 독립적이다")
    @Test
    fun dockerComposeMailpit_usesPinnedImageAndIndependentPorts() {
        val dockerComposeProperties =
            YamlPropertySourceLoader()
                .load("docker-compose", FileSystemResource("docker-compose.yml"))
                .first()

        assertThat(dockerComposeProperties.getProperty("services.mailpit.image"))
            .isEqualTo("axllent/mailpit:v1.30.6")
        assertThat(dockerComposeProperties.getProperty("services.mailpit.container_name"))
            .isEqualTo("mate-mailpit")
        assertThat(dockerComposeProperties.getProperty("services.mailpit.ports[0]"))
            .isEqualTo("127.0.0.1:1025:1025")
        assertThat(dockerComposeProperties.getProperty("services.mailpit.ports[1]"))
            .isEqualTo("127.0.0.1:8025:8025")
        assertThat(dockerComposeProperties.containsProperty("services.mailpit.depends_on"))
            .isFalse()
        assertThat(dockerComposeProperties.containsProperty("services.mailpit.volumes"))
            .isFalse()
    }

    @DisplayName("PostgreSQL init SQL은 Airflow metadata용 mate_airflow DB를 생성한다")
    @Test
    fun postgresInitSql_createsMateAirflowDatabase() {
        val initSql = Files.readString(Path.of("docker/postgres/init/01-create-databases.sql"))

        assertThat(initSql.lines().map { it.trim() })
            .contains("CREATE DATABASE mate_airflow;")
    }
}
