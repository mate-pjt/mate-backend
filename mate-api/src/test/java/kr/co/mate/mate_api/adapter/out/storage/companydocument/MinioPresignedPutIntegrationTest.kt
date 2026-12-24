package kr.co.mate.mate_api.adapter.out.storage.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.core.sync.ResponseTransformer
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetBucketVersioningRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest
import software.amazon.awssdk.services.s3.model.PutBucketVersioningRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.VersioningConfiguration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID

@Disabled("MAT-236: MinIO 이미지 확보 문제 해결 후 통합 테스트 재활성화")
@Testcontainers(disabledWithoutDocker = true)
class MinioPresignedPutIntegrationTest {
    @Test
    fun `실제 MinIO는 checksum PUT과 versioned HEAD를 보장하고 이전 object version을 유지한다`() {
        val endpoint = URI.create("http://${minio.host}:${minio.getMappedPort(9000)}")
        val credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY))
        val serviceConfiguration = S3Configuration.builder().pathStyleAccessEnabled(true).build()
        S3Client
            .builder()
            .endpointOverride(endpoint)
            .region(Region.US_EAST_1)
            .credentialsProvider(credentials)
            .serviceConfiguration(serviceConfiguration)
            .build()
            .use { s3Client ->
                s3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build())
                s3Client.putBucketVersioning(
                    PutBucketVersioningRequest
                        .builder()
                        .bucket(BUCKET)
                        .versioningConfiguration(
                            VersioningConfiguration.builder().status(BucketVersioningStatus.ENABLED).build(),
                        ).build(),
                )
                assertThat(
                    s3Client
                        .getBucketVersioning(GetBucketVersioningRequest.builder().bucket(BUCKET).build())
                        .status(),
                ).isEqualTo(BucketVersioningStatus.ENABLED)
                val properties = properties(endpoint)
                S3Presigner
                    .builder()
                    .endpointOverride(endpoint)
                    .region(Region.US_EAST_1)
                    .credentialsProvider(credentials)
                    .serviceConfiguration(serviceConfiguration)
                    .build()
                    .use { presigner ->
                        val adapter = CompanyDocumentS3Gateway(presigner, s3Client, properties)
                        val createdAt = OffsetDateTime.now()
                        val location = adapter.resolveUploadLocation(UUID.randomUUID(), UUID.randomUUID(), createdAt)

                        val firstTicket = createTicket(adapter, location, createdAt, BODY)
                        assertThat(put(firstTicket.url, firstTicket.headers, BODY)).isEqualTo(200)
                        val first = adapter.inspectUploadedObject(location) as CompanyDocumentObjectInspection.Found

                        assertThat(first.contentType).isEqualTo("application/pdf")
                        assertThat(first.sizeBytes).isEqualTo(BODY.size.toLong())
                        assertThat(first.checksumSha256Base64).isEqualTo(checksum(BODY))
                        assertThat(first.versionId).isNotNull()
                        assertThat(first.encryption).isEqualTo(CompanyDocumentStorageEncryption.NONE)

                        val secondTicket = createTicket(adapter, location, createdAt, SECOND_BODY)
                        assertThat(put(secondTicket.url, secondTicket.headers, SECOND_BODY)).isEqualTo(200)
                        val second = adapter.inspectUploadedObject(location) as CompanyDocumentObjectInspection.Found

                        assertThat(second.versionId).isNotNull().isNotEqualTo(first.versionId)
                        val firstBytes =
                            s3Client.getObject(
                                GetObjectRequest
                                    .builder()
                                    .bucket(BUCKET)
                                    .key(location.key)
                                    .versionId(requireNotNull(first.versionId).value)
                                    .build(),
                                ResponseTransformer.toBytes(),
                            )
                        assertThat(firstBytes.asByteArray()).isEqualTo(BODY)

                        assertSignedChecksumRejections(adapter, createdAt)
                        assertExactVersionPurgePreservesSibling(adapter, s3Client, location)
                    }
            }
    }

    /** 실제 versioning bucket에서 exact key의 versions·delete marker만 지우고 같은 prefix sibling은 보존한다. */
    private fun assertExactVersionPurgePreservesSibling(
        adapter: CompanyDocumentS3Gateway,
        s3Client: S3Client,
        location: CompanyDocumentStorageLocation,
    ) {
        val siblingKey = "${location.key}-sibling"
        s3Client.putObject(
            PutObjectRequest
                .builder()
                .bucket(BUCKET)
                .key(siblingKey)
                .contentType("application/pdf")
                .build(),
            RequestBody.fromBytes(BODY),
        )
        s3Client.deleteObject(
            DeleteObjectRequest
                .builder()
                .bucket(BUCKET)
                .key(location.key)
                .build(),
        )

        assertThat(adapter.purgeAllObjectVersions(location)).isTrue()

        val remaining =
            s3Client.listObjectVersions(
                ListObjectVersionsRequest
                    .builder()
                    .bucket(BUCKET)
                    .prefix(location.key)
                    .build(),
            )
        assertThat(remaining.versions().filter { it.key() == location.key }).isEmpty()
        assertThat(remaining.deleteMarkers().filter { it.key() == location.key }).isEmpty()
        assertThat(remaining.versions().map { it.key() }).contains(siblingKey)
    }

    /** 잘못된 서명 checksum header, 실제 body checksum, 알린 것과 다른 크기를 MinIO가 각각 거부하는지 확인한다. */
    private fun assertSignedChecksumRejections(
        adapter: CompanyDocumentS3Gateway,
        createdAt: OffsetDateTime,
    ) {
        val wrongHeaderTicket = createTicket(adapter, randomLocation(adapter, createdAt), createdAt, BODY)
        val wrongHeaderRequest =
            HttpRequest
                .newBuilder(URI.create(wrongHeaderTicket.url))
                .header("Content-Type", "application/pdf")
                .header("x-amz-checksum-sha256", Base64.getEncoder().encodeToString(ByteArray(32)))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(BODY))
                .build()
        val wrongHeaderResponse = HttpClient.newHttpClient().send(wrongHeaderRequest, HttpResponse.BodyHandlers.ofString())
        assertThat(wrongHeaderResponse.statusCode()).isEqualTo(403)

        val wrongBodyTicket = createTicket(adapter, randomLocation(adapter, createdAt), createdAt, BODY)
        assertThat(put(wrongBodyTicket.url, wrongBodyTicket.headers, "%PDF-1.7\nother".toByteArray())).isEqualTo(400)

        // 요청 때 알린 크기와 다른 파일은 checksum을 계산하기 전에 서명 불일치로 거부한다.
        val wrongSizeTicket = createTicket(adapter, randomLocation(adapter, createdAt), createdAt, BODY)
        assertThat(put(wrongSizeTicket.url, wrongSizeTicket.headers, BODY + BODY)).isEqualTo(403)
    }

    /** 주어진 위치와 body checksum 계약을 가진 검증용 PUT 티켓을 만든다. */
    private fun createTicket(
        adapter: CompanyDocumentS3Gateway,
        location: CompanyDocumentStorageLocation,
        createdAt: OffsetDateTime,
        body: ByteArray,
    ) = adapter.createUploadTicket(
        CompanyDocumentPresignCommand(
            location,
            "application/pdf",
            checksum(body),
            Duration.ofMinutes(10),
            createdAt.plusMinutes(10),
            body.size.toLong(),
        ),
    )

    private fun randomLocation(
        adapter: CompanyDocumentS3Gateway,
        createdAt: OffsetDateTime,
    ): CompanyDocumentStorageLocation = adapter.resolveUploadLocation(UUID.randomUUID(), UUID.randomUUID(), createdAt)

    /** presigned URL에 필수 header와 body를 보내고 상태 코드만 반환한다. */
    private fun put(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): Int {
        val request = HttpRequest.newBuilder(URI.create(url)).PUT(HttpRequest.BodyPublishers.ofByteArray(body))
        headers.forEach(request::header)
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode()
    }

    private fun checksum(body: ByteArray): String = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(body))

    private fun properties(endpoint: URI) =
        CompanyDocumentStorageProperties(
            endpoint = endpoint,
            region = Region.US_EAST_1.id(),
            bucket = BUCKET,
            pathStyleAccess = true,
            presignDuration = Duration.ofMinutes(10),
            sessionDuration = Duration.ofMinutes(30),
            sseRequired = false,
            accessKey = ACCESS_KEY,
            secretKey = SECRET_KEY,
        )

    private companion object {
        const val ACCESS_KEY = "mate-test-access"
        const val SECRET_KEY = "mate-test-secret"
        const val BUCKET = "mate-test-company-documents"
        val BODY: ByteArray = "%PDF-1.7\nfirst".toByteArray()
        val SECOND_BODY: ByteArray = "%PDF-1.7\nsecond".toByteArray()

        @Container
        @JvmStatic
        val minio: GenericContainer<*> =
            GenericContainer(DockerImageName.parse("quay.io/minio/minio:RELEASE.2025-04-22T22-12-26Z"))
                .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
                .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
                .withCommand("server", "/data")
                .withExposedPorts(9000)
    }
}
