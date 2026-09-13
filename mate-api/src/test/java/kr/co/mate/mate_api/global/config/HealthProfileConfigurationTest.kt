package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.config.runtime.SsmConfigDataTestSupport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.WebApplicationType
import org.springframework.boot.actuate.endpoint.ApiVersion
import org.springframework.boot.actuate.endpoint.SecurityContext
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
import org.springframework.boot.mail.health.MailHealthIndicator
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.event.ContextClosedEvent
import org.springframework.core.env.Environment
import org.springframework.mail.javamail.JavaMailSenderImpl

class HealthProfileConfigurationTest {
    @Test
    fun `local profile keeps generic SMTP binding without an external health contributor`() {
        runContext("local").use { context ->
            val mail = context.getBean(MailProperties::class.java)

            assertThat(mail.host).isEqualTo("localhost")
            assertThat(mail.port).isEqualTo(1025)
            assertThat(context.getBean(JavaMailSenderImpl::class.java).host).isEqualTo("localhost")
            assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).isEmpty()
            assertThat(context.getBean(HealthEndpointGroups::class.java).names)
                .containsExactlyInAnyOrder("liveness", "readiness")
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
    fun `prod binds internal token and protected generic SMTP health group`() {
        runContext(
            "prod",
            "MATE_INTERNAL_API_TOKEN_REQUIRED=true",
            "spring.mail.port=2465",
        ).use { context ->
            val properties =
                org.springframework.boot.context.properties.bind.Binder
                    .get(context.environment)
                    .bind("mate.internal-api", InternalApiProperties::class.java)
                    .get()

            assertThat(properties.ingestionToken).isEqualTo("operations-token")
            assertThat(properties.tokenRequired).isTrue()
            assertThat(context.getBean(MailProperties::class.java).host).isEqualTo("smtp.test.invalid")
            assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).hasSize(1)
            assertThat(context.getBean(HealthEndpointGroups::class.java).names)
                .containsExactlyInAnyOrder("liveness", "readiness", "mail")
        }
    }

    private fun assertHealth(
        context: ConfigurableApplicationContext,
        group: String,
        expectedHttpStatus: Int,
        expectedStatus: Status,
    ) {
        val response = healthExtension(context).health(ApiVersion.V3, null, SecurityContext.NONE, false, group)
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
    ): ConfigurableApplicationContext {
        if (profile == "prod" || profile == "dev") {
            val fixture = SsmConfigDataTestSupport(profile)
            try {
                return fixture.run(ProfileHealthTestConfiguration::class.java, properties.toList()).also { context ->
                    context.addApplicationListener { event -> if (event is ContextClosedEvent) fixture.close() }
                }
            } catch (failure: Throwable) {
                fixture.close()
                throw failure
            }
        }
        return SpringApplicationBuilder(ProfileHealthTestConfiguration::class.java)
            .web(WebApplicationType.NONE)
            .profiles(profile)
            .logStartupInfo(false)
            .run(*properties.map { "--$it" }.toTypedArray())
    }

    @Test
    fun `dev Mailpit retains protected SMTP health group without production credentials`() {
        runContext("dev").use { context ->
            assertThat(context.getBean(MailProperties::class.java).host).isEqualTo("mailpit.test.invalid")
            assertThat(context.getBean(MailProperties::class.java).username).isNullOrEmpty()
            assertThat(context.getBean(MailProperties::class.java).password).isNullOrEmpty()
            assertThat(context.getBeansOfType(MailHealthIndicator::class.java)).hasSize(1)
            assertThat(context.getBean(HealthEndpointGroups::class.java).names)
                .containsExactlyInAnyOrder("liveness", "readiness", "mail")
        }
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
