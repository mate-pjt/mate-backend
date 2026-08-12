package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.FileSystemResource
import java.nio.file.Files
import java.nio.file.Path

class LocalDatabaseConfigurationTest {
    @DisplayName("local DB profile은 mate_app을 바라보고 Flyway를 사용하며 JPA 설정이 없다")
    @Test
    fun applicationDbLocalProfile_targetsMateAppWithFlywayValidation() {
        val localProperties =
            YamlPropertySourceLoader()
                .load("application-db", FileSystemResource("src/main/resources/config/application-db.yml"))
                .first { it.getProperty("spring.config.activate.on-profile") == "local" }

        assertThat(localProperties.getProperty("spring.datasource.url"))
            .isEqualTo("jdbc:postgresql://localhost:5432/mate_app")
        assertThat(localProperties.getProperty("spring.datasource.username")).isEqualTo("mate")
        assertThat(localProperties.getProperty("spring.flyway.enabled")).isEqualTo(true)
        assertThat(localProperties.containsProperty("spring.jpa.hibernate.ddl-auto")).isFalse()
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
