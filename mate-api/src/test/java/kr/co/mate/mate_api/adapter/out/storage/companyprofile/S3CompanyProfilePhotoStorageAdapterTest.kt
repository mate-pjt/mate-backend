package kr.co.mate.mate_api.adapter.out.storage.companyprofile

import kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUploadTicketCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.PromoteCompanyProfilePhotoCommand
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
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
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** 실제 SDK presigner와 가짜 S3 client로 사진이 IAM이 허용한 문서 bucket prefix 안에서만 오가는지 확인한다. */
class S3CompanyProfilePhotoStorageAdapterTest {
    private val properties =
        CompanyDocumentStorageProperties(
            endpoint = URI.create("http://localhost:9000"),
            bucket = BUCKET,
            pathStyleAccess = true,
            accessKey = "test-access",
            secretKey = "test-secret",
        )
    private val client = mock(S3Client::class.java)

    @Test
    fun `PUT URL은 회사별 임시 보관 key에 형식·checksum·SSE·크기를 서명한다`() {
        val ticket =
            withAdapter {
                createUploadTicket(
                    CompanyProfilePhotoUploadTicketCommand(
                        COMPANY_ID,
                        UPLOAD_ID,
                        "image/png",
                        CHECKSUM_BASE64,
                        Duration.ofMinutes(10),
                        EXPIRES_AT,
                        4_096L,
                    ),
                )
            }

        assertThat(URI.create(ticket.url).path).isEqualTo("/$BUCKET/$QUARANTINE_KEY")
        val signedHeaders =
            URLDecoder.decode(ticket.url, StandardCharsets.UTF_8).substringAfter("X-Amz-SignedHeaders=").substringBefore("&")
        assertThat(signedHeaders).contains("content-length", "content-type", "x-amz-checksum-sha256", "x-amz-server-side-encryption")
        assertThat(ticket.headers).containsEntry("Content-Type", "image/png")
        assertThat(ticket.headers).containsEntry("x-amz-checksum-sha256", CHECKSUM_BASE64)
        assertThat(ticket.headers).containsEntry("x-amz-server-side-encryption", "AES256")
        assertThat(ticket.expiresAt).isEqualTo(EXPIRES_AT)
    }

    @Test
    fun `확정은 임시 보관 version을 영구 보관 사진 영역으로 복사하고 임시 version을 지운다`() {
        doAnswer {
            CopyObjectResponse
                .builder()
                .versionId(
                    "managed-version",
                ).build()
        }.`when`(client).copyObject(any(CopyObjectRequest::class.java))
        doAnswer {
            HeadObjectResponse
                .builder()
                .contentType("image/png")
                .contentLength(1024)
                .checksumSHA256(CHECKSUM_BASE64)
                .versionId("managed-version")
                .serverSideEncryption(ServerSideEncryption.AES256)
                .lastModified(Instant.parse("2026-12-05T01:00:00Z"))
                .build()
        }.`when`(client).headObject(any(HeadObjectRequest::class.java))

        val promoted =
            withAdapter {
                promoteUpload(PromoteCompanyProfilePhotoCommand(COMPANY_ID, UPLOAD_ID, VERSION_ID, "image/png", 1024, CHECKSUM_BASE64))
            }
        val key = promoted.storageKey

        assertThat(key).matches("managed/company-documents/$COMPANY_ID/profile-photo/$UPLOAD_ID/[0-9a-f-]{36}")
        val copy = ArgumentCaptor.forClass(CopyObjectRequest::class.java)
        verify(client).copyObject(copy.capture())
        assertThat(copy.value.sourceKey()).isEqualTo(QUARANTINE_KEY)
        assertThat(copy.value.sourceVersionId()).isEqualTo("upload-version")
        assertThat(copy.value.destinationKey()).isEqualTo(key)
        // 임시 보관 version은 DB 저장 뒤 서비스가 지우므로 복사 단계에서는 지우지 않는다.
        verify(client, never()).deleteObject(any(DeleteObjectRequest::class.java))

        withAdapter { discardPromoted(promoted) }

        val delete = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
        verify(client).deleteObject(delete.capture())
        assertThat(delete.value.key()).isEqualTo(key)
        assertThat(delete.value.versionId()).isEqualTo("managed-version")
    }

    @Test
    fun `확인은 임시 보관 key를 HEAD하고 거절은 그 version만 지운다`() {
        doAnswer {
            HeadObjectResponse
                .builder()
                .contentType("image/png")
                .contentLength(10)
                .build()
        }.`when`(client)
            .headObject(any(HeadObjectRequest::class.java))

        withAdapter {
            inspectUpload(COMPANY_ID, UPLOAD_ID)
            discardUpload(COMPANY_ID, UPLOAD_ID, VERSION_ID)
        }

        val head = ArgumentCaptor.forClass(HeadObjectRequest::class.java)
        verify(client).headObject(head.capture())
        assertThat(head.value.key()).isEqualTo(QUARANTINE_KEY)
        val delete = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
        verify(client).deleteObject(delete.capture())
        assertThat(delete.value.key()).isEqualTo(QUARANTINE_KEY)
        assertThat(delete.value.versionId()).isEqualTo("upload-version")
    }

    @Test
    fun `조회하는 회사의 사진 영구 보관 key만 10분 GET URL로 바꾸고 다른 값은 null이다`() {
        val managedKey = "managed/company-documents/$COMPANY_ID/profile-photo/$UPLOAD_ID/$UPLOAD_ID"

        val url = withAdapter { createViewUrl(COMPANY_ID, managedKey) }
        val others =
            withAdapter {
                listOf(
                    "https://legacy.example.invalid/logo.png",
                    QUARANTINE_KEY,
                    "managed/company-documents/2026/12/$UPLOAD_ID/$UPLOAD_ID/$UPLOAD_ID",
                    "managed/company-documents/${COMPANY_ID + 1}/profile-photo/$UPLOAD_ID/$UPLOAD_ID",
                ).map { createViewUrl(COMPANY_ID, it) }
            }

        assertThat(URI.create(requireNotNull(url)).path).isEqualTo("/$BUCKET/$managedKey")
        assertThat(URLDecoder.decode(url, StandardCharsets.UTF_8)).contains("X-Amz-Expires=600", "response-cache-control=private,no-store")
        assertThat(others).containsOnlyNulls()
    }

    private fun <T> withAdapter(action: S3CompanyProfilePhotoStorageAdapter.() -> T): T =
        presigner().use { presigner ->
            S3CompanyProfilePhotoStorageAdapter(CompanyDocumentS3Gateway(presigner, client, properties), properties).action()
        }

    private fun presigner(): S3Presigner =
        S3Presigner
            .builder()
            .region(Region.of(properties.region))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test-access", "test-secret")))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .endpointOverride(properties.endpoint)
            .build()

    private companion object {
        const val BUCKET = "private-company-documents"
        const val COMPANY_ID = 9L
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
        val UPLOAD_ID: UUID = UUID.fromString("40000000-0000-0000-0000-000000000281")
        val QUARANTINE_KEY = "quarantine/company-documents/$COMPANY_ID/profile-photo/$UPLOAD_ID"
        val VERSION_ID: CompanyDocumentStorageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("upload-version"))
        val EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-05T10:10:00+09:00")
    }
}
