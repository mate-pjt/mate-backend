package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.WebApplicationType
import org.springframework.boot.actuate.endpoint.ApiVersion
import org.springframework.boot.actuate.endpoint.SecurityContext
import org.springframework.boot.actuate.endpoint.Show
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups
import org.springframework.boot.health.actuate.endpoint.HealthEndpointWebExtension
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointProperties
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.health.registry.HealthContributorRegistry
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jooq.autoconfigure.JooqAutoConfiguration
import org.springframework.boot.mail.autoconfigure.MailProperties
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration
import org.springframework.boot.mail.health.MailHealthIndicator
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.env.Environment
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.mail.javamail.JavaMailSenderImpl

class HealthProfileConfigurationTest {
    @Test
    fun `local and test bind mail senders without registering an SMTP health contributor`() {
        runContext("local").use { context ->
            val mail = context.getBean(MailProperties::class.java)
            val sender = context.getBean(JavaMailSenderImpl::class.java)
            val registry = context.getBean(HealthContributorRegistry::class.java)

            assertThat(mail.host).isEqualTo("localhost")
            assertThat(mail.port).isEqualTo(1025)
            assertThat(mail.username).isEmpty()
            assertThat(mail.password).isEmpty()
            assertThat(mail.properties["mail.smtp.auth"]).isEqualTo("false")
            assertThat(mail.properties["mail.smtp.starttls.enable"]).isEqualTo("false")
            assertThat(sender.host).isEqualTo("localhost")
            assertThat(sender.port).isEqualTo(1025)
            assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).isEmpty()
            assertThat(registry.getContributor("mail")).isNull()
            assertThat(registry.getContributor("smtp")).isNull()
            assertGlobalGroups(context, expectedGroupNames = setOf("liveness", "readiness"))
        }

        runContext("test").use { context ->
            val mail = context.getBean(MailProperties::class.java)
            val registry = context.getBean(HealthContributorRegistry::class.java)

            assertThat(mail.host).isEqualTo("localhost")
            assertThat(mail.port).isEqualTo(2525)
            assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).isEmpty()
            assertThat(registry.getContributor("mail")).isNull()
            assertThat(registry.getContributor("smtp")).isNull()
            assertGlobalGroups(context, expectedGroupNames = setOf("liveness", "readiness"))
        }
    }

    @Test
    fun `dev and prod bind required SMTP settings and register only smtp in the mail group`() {
        listOf("dev", "prod").forEach { profile ->
            runContext(profile, *remoteProfileProperties()).use { context ->
                val mail = context.getBean(MailProperties::class.java)
                val registry = context.getBean(HealthContributorRegistry::class.java)
                val groups = context.getBean(HealthEndpointGroups::class.java)

                assertThat(mail.host).isEqualTo("smtp.test.invalid")
                assertThat(mail.port).isEqualTo(2465)
                assertThat(mail.username).isEqualTo("smtp-user")
                assertThat(mail.password).isEqualTo("smtp-password")
                assertThat(mail.properties["mail.smtp.auth"]).isEqualTo("true")
                assertThat(mail.properties["mail.smtp.starttls.enable"]).isEqualTo("true")
                assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).hasSize(1)
                assertThat(registry.getContributor("mail")).isNull()
                assertThat(registry.getContributor("smtp")).isInstanceOf(MailHealthIndicator::class.java)
                assertThat(groups.names).containsExactlyInAnyOrder("liveness", "readiness", "mail")
                val mailGroup = requireNotNull(groups.get("mail"))
                assertThat(mailGroup.isMember("smtp")).isTrue()
                assertThat(mailGroup.isMember("db")).isFalse()
                assertThat(mailGroup.isMember("livenessState")).isFalse()
                assertThat(mailGroup.showComponents(SecurityContext.NONE)).isFalse()
                assertThat(mailGroup.showDetails(SecurityContext.NONE)).isFalse()
            }
        }
    }

    @Test
    fun `mail health flag disables smtp contributor with combined local and dev profiles`() {
        val contextRunner =
            ApplicationContextRunner()
                .withInitializer(ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration::class.java))
                .withUserConfiguration(MailHealthConfiguration::class.java)
                .withPropertyValues(
                    "spring.profiles.active=local,dev",
                    "MAIL_HOST=smtp.test.invalid",
                    "MAIL_PORT=2465",
                    "MAIL_USERNAME=smtp-user",
                    "MAIL_PASSWORD=smtp-password",
                )

        contextRunner
            .withPropertyValues("management.health.mail.enabled=true")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(JavaMailSenderImpl::class.java)
                assertThat(context).hasSingleBean(MailHealthIndicator::class.java)
                assertThat(context).hasBean("smtpHealthIndicator")
            }

        contextRunner
            .withInitializer { context ->
                context.environment.propertySources.addFirst(
                    SystemEnvironmentPropertySource(
                        "mail-health-test-environment",
                        mapOf("MANAGEMENT_HEALTH_MAIL_ENABLED" to "false"),
                    ),
                )
            }.run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(JavaMailSenderImpl::class.java)
                assertThat(context).doesNotHaveBean("smtpHealthIndicator")
                assertThat(context).doesNotHaveBean(MailHealthIndicator::class.java)
            }
    }

    @Test
    fun `DB failure lowers readiness and root while liveness stays up without leaking details`() {
        runContext("local", "test.db-health=down").use { context ->
            assertHealth(context, "liveness", 200, Status.UP)
            assertStatusOnlyHealth(context, "readiness", 503, Status.DOWN)
            assertStatusOnlyHealth(context, null, 503, Status.DOWN)
        }
    }

    @Test
    fun `SMTP failure lowers mail and root while liveness and readiness stay up without leaking details`() {
        runContext(
            "dev",
            *remoteProfileProperties(
                "MAIL_HOST=127.0.0.1",
                "MAIL_PORT=1",
                "MAIL_CONNECTION_TIMEOUT=100",
                "MAIL_READ_TIMEOUT=100",
                "MAIL_WRITE_TIMEOUT=100",
            ),
        ).use { context ->
            assertHealth(context, "liveness", 200, Status.UP)
            assertHealth(context, "readiness", 200, Status.UP)
            assertStatusOnlyHealth(context, "mail", 503, Status.DOWN)
            assertStatusOnlyHealth(context, null, 503, Status.DOWN)
        }
    }

    @Test
    fun `prod internal token settings bind independently from the mail health group`() {
        runContext(
            "prod",
            *remoteProfileProperties(
                "MATE_BACKEND_INGESTION_TOKEN=operations-token",
                "MATE_INTERNAL_API_TOKEN_REQUIRED=true",
            ),
        ).use { context ->
            val properties =
                org.springframework.boot.context.properties.bind.Binder
                    .get(context.environment)
                    .bind("mate.internal-api", InternalApiProperties::class.java)
                    .get()

            assertThat(properties.ingestionToken).isEqualTo("operations-token")
            assertThat(properties.tokenRequired).isTrue()
            assertThat(context.getBean(HealthEndpointGroups::class.java).get("mail")).isNotNull
        }
    }

    private fun assertGlobalGroups(
        context: ConfigurableApplicationContext,
        expectedGroupNames: Set<String>,
    ) {
        val properties = context.getBean(HealthEndpointProperties::class.java)
        val groups = context.getBean(HealthEndpointGroups::class.java)

        assertThat(context.environment.getProperty("management.endpoint.health.probes.enabled", Boolean::class.java))
            .isTrue()
        assertThat(context.environment.getProperty("management.endpoint.health.validate-group-membership", Boolean::class.java))
            .isTrue()
        assertThat(properties.showComponents).isEqualTo(Show.NEVER)
        assertThat(properties.showDetails).isEqualTo(Show.NEVER)
        assertThat(properties.group.getValue("liveness").include).containsExactly("livenessState")
        assertThat(properties.group.getValue("readiness").include).containsExactlyInAnyOrder("readinessState", "db")
        assertThat(groups.names).containsExactlyInAnyOrderElementsOf(expectedGroupNames)
        assertThat(groups.get("liveness")!!.isMember("livenessState")).isTrue()
        assertThat(groups.get("liveness")!!.isMember("db")).isFalse()
        assertThat(groups.get("liveness")!!.isMember("smtp")).isFalse()
        assertThat(groups.get("readiness")!!.isMember("readinessState")).isTrue()
        assertThat(groups.get("readiness")!!.isMember("db")).isTrue()
        assertThat(groups.get("readiness")!!.isMember("smtp")).isFalse()
    }

    private fun assertHealth(
        context: ConfigurableApplicationContext,
        group: String,
        expectedHttpStatus: Int,
        expectedStatus: Status,
    ) {
        val response =
            healthExtension(context)
                .health(ApiVersion.V3, null, SecurityContext.NONE, false, group)

        assertThat(response.status).isEqualTo(expectedHttpStatus)
        assertThat(response.body!!.status).isEqualTo(expectedStatus)
    }

    private fun assertStatusOnlyHealth(
        context: ConfigurableApplicationContext,
        group: String?,
        expectedHttpStatus: Int,
        expectedStatus: Status,
    ) {
        val extension = healthExtension(context)
        val response =
            if (group == null) {
                extension.health(ApiVersion.V3, null, SecurityContext.NONE, false)
            } else {
                extension.health(ApiVersion.V3, null, SecurityContext.NONE, false, group)
            }

        assertThat(response.status).isEqualTo(expectedHttpStatus)
        assertThat(response.body!!.status).isEqualTo(expectedStatus)
        assertThat(response.body).isInstanceOfSatisfying(CompositeHealthDescriptor::class.java) {
            assertThat(it.components).isNull()
            assertThat(it.details).isNull()
        }
    }

    private fun healthExtension(context: ConfigurableApplicationContext): HealthEndpointWebExtension =
        HealthEndpointWebExtension(
            context.getBean(HealthContributorRegistry::class.java),
            null,
            context.getBean(HealthEndpointGroups::class.java),
            context.getBean(HealthEndpointProperties::class.java).logging.slowIndicatorThreshold,
        )

    private fun runContext(
        profile: String,
        vararg properties: String,
    ): ConfigurableApplicationContext =
        SpringApplicationBuilder(ProfileHealthTestConfiguration::class.java)
            .web(WebApplicationType.NONE)
            .profiles(profile)
            .logStartupInfo(false)
            .run(*properties.map { "--$it" }.toTypedArray())

    private fun remoteProfileProperties(vararg overrides: String): Array<String> {
        val properties =
            linkedMapOf(
                "MAIL_HOST" to "smtp.test.invalid",
                "MAIL_PORT" to "2465",
                "MAIL_USERNAME" to "smtp-user",
                "MAIL_PASSWORD" to "smtp-password",
            )
        overrides.forEach { override ->
            val (name, value) = override.split("=", limit = 2)
            properties[name] = value
        }
        return properties.map { (name, value) -> "$name=$value" }.toTypedArray()
    }
}

@TestConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration(
    exclude = [
        DataSourceAutoConfiguration::class,
        FlywayAutoConfiguration::class,
        JooqAutoConfiguration::class,
    ],
)
@Import(MailHealthConfiguration::class)
class ProfileHealthTestConfiguration {
    @Bean
    fun dbHealthIndicator(environment: Environment): HealthIndicator =
        HealthIndicator {
            if (environment.getProperty("test.db-health") == "down") {
                Health.down().withDetail("database", "jdbc:postgresql://secret-host/mate").build()
            } else {
                Health.up().build()
            }
        }
}
