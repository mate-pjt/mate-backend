package kr.co.mate.mate_api.adapter.out.storage.account

import kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoTicketCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.VerifiedAccountPhoto
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.CopyObjectRequest
import software.amazon.awssdk.services.s3.model.CopyObjectResponse
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectResponse
import software.amazon.awssdk.services.s3.model.ServerSideEncryption
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

class S3AccountProfilePhotoStorageAdapterTest {
    private val properties = CompanyDocumentStorageProperties(bucket = "private-bucket")
    private val client = mock(S3Client::class.java)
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

    @Test
    @DisplayName("검사한 사진 버전의 복사를 요청하고 원본과 복사본을 각각 지정한 버전으로 삭제 요청한다")
    fun promoteAndDiscard_requestsCopyOfInspectedVersionAndIndividualVersionDeletes() {
        val sourceKey = "quarantine/company-documents/9/account-profile-photo/${upload.uploadId}"
        val checksum = "A".repeat(43) + "="
        doAnswer {
            val head = it.getArgument<HeadObjectRequest>(0)
            HeadObjectResponse
                .builder()
                .contentType("image/png")
                .contentLength(42L)
                .checksumSHA256(checksum)
                .versionId(if (head.key() == sourceKey) "source" else "copy")
                .serverSideEncryption(ServerSideEncryption.AES256)
                .lastModified(Instant.parse("2026-12-13T12:00:00Z"))
                .build()
        }.`when`(client).headObject(any(HeadObjectRequest::class.java))
        doAnswer { CopyObjectResponse.builder().versionId("copy").build() }
            .`when`(client)
            .copyObject(any(CopyObjectRequest::class.java))

        withAdapter {
            val inspected = inspect(upload) as CompanyDocumentObjectInspection.Found
            val version = requireNotNull(inspected.versionId)
            assertThat(version.value).isEqualTo("source")
            val managed = promote(VerifiedAccountPhoto(upload, version, "image/png", 42L, checksum))
            val copy = ArgumentCaptor.forClass(CopyObjectRequest::class.java)
            verify(client).copyObject(copy.capture())
            assertThat(copy.value.sourceKey()).isEqualTo(sourceKey)
            assertThat(copy.value.sourceVersionId()).isEqualTo("source")
            assertThat(copy.value.destinationKey()).isEqualTo(managed.location.key)
            assertThat(managed.location.key).startsWith("managed/company-documents/9/account-profile-photo/${upload.uploadId}/")
            assertThat(resolve(9L, managed.location.key)).isNotNull()

            assertThat(discardUpload(upload, version)).isTrue()
            assertThat(discardCopy(managed)).isTrue()
            val deleted = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
            verify(client, times(2)).deleteObject(deleted.capture())
            assertThat(deleted.allValues.map { it.key() to it.versionId() })
                .containsExactly(sourceKey to "source", managed.location.key to "copy")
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
            val gateway = CompanyDocumentS3Gateway(it, client, properties)
            S3AccountProfilePhotoStorageAdapter(gateway, properties).action()
        }
    }
}
