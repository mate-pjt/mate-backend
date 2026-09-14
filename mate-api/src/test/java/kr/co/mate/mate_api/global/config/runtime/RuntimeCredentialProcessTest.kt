package kr.co.mate.mate_api.global.config.runtime

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.profiles.ProfileFile
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

@ExtendWith(OutputCaptureExtension::class)
class RuntimeCredentialProcessTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun `explicit synthetic profile credential process authenticates ConfigData requests without AWS login`(output: CapturedOutput) {
        val credentialJson =
            """{"Version":1,"AccessKeyId":"SYNTHETIC-ACCESS","SecretAccessKey":"SECRET-PROCESS-KEY","SessionToken":"SECRET-PROCESS-TOKEN","Expiration":"${Instant.now().plusSeconds(
                3600,
            )}"}"""
        val helper = temporaryDirectory.resolve("success.sh")
        Files.writeString(helper, "#!/bin/sh\nprintf '%s' '$credentialJson'\n")
        profile(helper).use { provider ->
            SsmConfigDataTestSupport(credentials = provider).use { fixture ->
                fixture.run().use { context ->
                    assertThat(context.environment.getProperty("spring.datasource.username")).isEqualTo("mate_test_app")
                }
                assertThat(fixture.requests).isNotEmpty()
            }
        }
        assertThat(output.all).doesNotContain("SECRET-PROCESS-KEY", "SECRET-PROCESS-TOKEN")
    }

    @Test
    fun `failed credential process stdout and stderr never appear in startup errors`(output: CapturedOutput) {
        val helper = temporaryDirectory.resolve("failure.sh")
        Files.writeString(helper, "#!/bin/sh\nprintf '%s' 'SECRET-PROCESS-STDOUT'\nprintf '%s' 'SECRET-PROCESS-STDERR' >&2\nexit 1\n")
        profile(helper).use { provider ->
            SsmConfigDataTestSupport(credentials = provider).use { fixture ->
                assertThatThrownBy { fixture.run().close() }
                    .isInstanceOfSatisfying(Throwable::class.java) {
                        assertThat(it.stackTraceToString()).doesNotContain("SECRET-PROCESS-STDOUT", "SECRET-PROCESS-STDERR")
                    }
                assertThat(fixture.requests).isEmpty()
            }
        }
        assertThat(output.all).doesNotContain("SECRET-PROCESS-STDOUT", "SECRET-PROCESS-STDERR")
    }

    @Test
    fun `provider failure message and cause are not exposed`(output: CapturedOutput) {
        val provider =
            AwsCredentialsProvider {
                throw SdkClientException.create("SECRET-PROVIDER-MESSAGE", IllegalStateException("SECRET-PROVIDER-CAUSE"))
            }
        SsmConfigDataTestSupport(credentials = provider).use { fixture ->
            assertThatThrownBy { fixture.run().close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-PROVIDER-MESSAGE", "SECRET-PROVIDER-CAUSE")
                }
            assertThat(fixture.requests).isEmpty()
        }
        assertThat(output.all).doesNotContain("SECRET-PROVIDER-MESSAGE", "SECRET-PROVIDER-CAUSE")
    }

    private fun profile(helper: Path): ProfileCredentialsProvider {
        // 지정한 합성 파일 하나만 읽는다. 기본 ~/.aws 파일이나 default provider chain은 사용하지 않는다.
        val configuration = "[profile synthetic]\ncredential_process = /bin/sh $helper\n"
        val file =
            ProfileFile
                .builder()
                .type(ProfileFile.Type.CONFIGURATION)
                .content(configuration.byteInputStream())
                .build()
        return ProfileCredentialsProvider
            .builder()
            .profileFile(file)
            .profileName("synthetic")
            .build()
    }
}
