package kr.co.mate.mate_api.adapter.out.storage.account

import kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.OffsetDateTime
import java.util.UUID

class S3AccountProfilePhotoStorageAdapterTest {
    private val properties = CompanyDocumentStorageProperties(bucket = "private-bucket")
    private val upload = AccountPhotoUpload(9L, UUID.randomUUID())
    private val personal = "managed/company-documents/9/account-profile-photo/${upload.uploadId}/${UUID.randomUUID()}"

    @Test
    fun `사진 전송과 조회는 계정 전용 경로에만 서명한다`() {
        withAdapter {
            val ticket =
                createTicket(
                    AccountPhotoTicketCommand(
                        upload,
                        "image/png",
                        42L,
                        "A".repeat(43) + "=",
                        OffsetDateTime.parse("2026-12-13T12:00:00Z"),
                    ),
                )
            assertThat(URI(ticket.url).path)
                .isEqualTo("/private-bucket/quarantine/company-documents/9/account-profile-photo/${upload.uploadId}")
            assertThat(URLDecoder.decode(ticket.url, StandardCharsets.UTF_8))
                .contains("content-length", "content-type", "x-amz-checksum-sha256", "x-amz-server-side-encryption")
            val url = requireNotNull(resolve(9L, personal))
            assertThat(URI(url).path).isEqualTo("/private-bucket/$personal")
            assertThat(URLDecoder.decode(url, StandardCharsets.UTF_8))
                .contains("X-Amz-Expires=600", "response-cache-control=private,no-store")
        }
    }

    @Test
    fun `소셜 사진을 유지하고 타 계정과 회사 문서 및 임시 파일에는 조회 주소를 발급하지 않는다`() {
        withAdapter {
            val social = "https://example.com/social.jpg"
            assertThat(resolve(9L, social)).isEqualTo(social)
            assertThat(resolve(10L, personal)).isNull()
            assertThat(resolve(9L, personal.replace("account-profile-photo", "profile-photo"))).isNull()
            assertThat(resolve(9L, personal.replace("managed", "quarantine"))).isNull()
            assertThat(resolve(9L, "managed/company-documents/2026/12/${upload.uploadId}/${upload.uploadId}/${upload.uploadId}")).isNull()
            assertThat(resolve(9L, "$personal/extra")).isNull()
        }
    }

    private fun withAdapter(action: S3AccountProfilePhotoStorageAdapter.() -> Unit) {
        val presigner =
            S3Presigner
                .builder()
                .region(Region.of(properties.region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test-access", "test-secret")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .endpointOverride(URI.create("http://localhost:9000"))
                .build()
        presigner.use {
            val gateway = CompanyDocumentS3Gateway(it, mock(S3Client::class.java), properties)
            S3AccountProfilePhotoStorageAdapter(gateway, properties).action()
        }
    }
}
