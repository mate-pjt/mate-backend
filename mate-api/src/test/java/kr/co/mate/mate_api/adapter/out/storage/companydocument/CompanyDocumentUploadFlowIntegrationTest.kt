package kr.co.mate.mate_api.adapter.out.storage.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.service.companydocument.CompleteCompanyDocumentUploadService
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest
import software.amazon.awssdk.services.s3.model.PutBucketVersioningRequest
import software.amazon.awssdk.services.s3.model.VersioningConfiguration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

@Disabled("MAT-236: MinIO 이미지 확보 문제 해결 후 통합 테스트 재활성화")
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Testcontainers
class CompanyDocumentUploadFlowIntegrationTest {
    @Autowired
    private lateinit var uploadPort: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var completionPort: CompanyDocumentCompletionPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var s3Client: S3Client
    private lateinit var presigner: S3Presigner
    private lateinit var storageAdapter: S3CompanyDocumentStorageAdapter
    private lateinit var service: CompleteCompanyDocumentUploadService
    private lateinit var bucket: String
    private var accountId: Long = 0

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        accountId = insertAccount()

        val endpoint = URI.create("http://${minio.host}:${minio.getMappedPort(9000)}")
        val credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY))
        val s3Configuration = S3Configuration.builder().pathStyleAccessEnabled(true).build()
        s3Client =
            S3Client
                .builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Configuration)
                .build()
        presigner =
            S3Presigner
                .builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Configuration)
                .build()
        bucket = "mate-upload-flow-${UUID.randomUUID().toString().replace("-", "")}"
        s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build())
        s3Client.putBucketVersioning(
            PutBucketVersioningRequest
                .builder()
                .bucket(bucket)
                .versioningConfiguration(
                    VersioningConfiguration.builder().status(BucketVersioningStatus.ENABLED).build(),
                ).build(),
        )
        val properties =
            CompanyDocumentStorageProperties(
                endpoint = endpoint,
                region = Region.US_EAST_1.id(),
                bucket = bucket,
                pathStyleAccess = true,
                sseRequired = false,
                accessKey = ACCESS_KEY,
                secretKey = SECRET_KEY,
            )
        storageAdapter =
            S3CompanyDocumentStorageAdapter(
                CompanyDocumentS3Gateway(presigner, s3Client, properties, clock = FIXED_CLOCK),
            )
        service = CompleteCompanyDocumentUploadService(completionPort, storageAdapter, FIXED_CLOCK)
    }

    @AfterEach
    fun tearDown() {
        presigner.close()
        s3Client.close()
    }

    @Test
    fun `실제 MinIO PUT HEAD 결과는 DB 완료 metadata와 OCR job 한 건으로 수렴한다`() {
        val fixture = createUpload(EXPECTED_BODY)
        put(fixture.location, EXPECTED_BODY)
        val inspected = storageAdapter.inspectUploadedObject(fixture.location) as CompanyDocumentObjectInspection.Found
        val command = CompleteCompanyDocumentUploadCommand(accountId, fixture.record.documentId, fixture.record.versionId)

        val first = service.complete(command)
        val duplicate = service.complete(command)

        assertThat(first.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
        assertThat(duplicate.documentId).isEqualTo(first.documentId)
        assertThat(duplicate.versionId).isEqualTo(first.versionId)
        assertThat(duplicate.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
        assertThat(inspected.checksumSha256Base64).isEqualTo(checksumBase64(EXPECTED_BODY))
        val version =
            jdbcTemplate.queryForMap(
                """
                SELECT status, sha256, confirmed_content_type, confirmed_size_bytes,
                       storage_version_id, storage_encryption
                FROM company_document_versions
                WHERE id = ?
                """.trimIndent(),
                fixture.record.versionId,
            )
        assertThat(version["status"]).isEqualTo("OCR_PENDING")
        assertThat(version["sha256"]).isEqualTo(checksumHex(EXPECTED_BODY))
        assertThat(version["confirmed_content_type"]).isEqualTo(CONTENT_TYPE)
        assertThat(version["confirmed_size_bytes"]).isEqualTo(EXPECTED_BODY.size.toLong())
        assertThat(version["storage_version_id"]).isEqualTo(requireNotNull(inspected.versionId).value)
        assertThat(version["storage_encryption"]).isEqualTo("NONE")
        assertThat(jobCount(fixture.record.versionId)).isEqualTo(1L)
        assertThat(jobChecksum(fixture.record.versionId)).isEqualTo(checksumHex(EXPECTED_BODY))
    }

    @Test
    fun `checksum 불일치 object는 job 없이 재업로드 상태가 되고 exact version만 삭제된다`() {
        val fixture = createUpload(EXPECTED_BODY)
        put(fixture.location, TAMPERED_BODY)
        val inspected = storageAdapter.inspectUploadedObject(fixture.location) as CompanyDocumentObjectInspection.Found
        val uploadedVersionId = requireNotNull(inspected.versionId).value

        assertThatThrownBy {
            service.complete(
                CompleteCompanyDocumentUploadCommand(accountId, fixture.record.documentId, fixture.record.versionId),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_INTEGRITY_FAILED)
        }

        val rejected =
            jdbcTemplate.queryForMap(
                "SELECT status, failure_code FROM company_document_versions WHERE id = ?",
                fixture.record.versionId,
            )
        assertThat(rejected["status"]).isEqualTo("REUPLOAD_REQUIRED")
        assertThat(rejected["failure_code"]).isEqualTo("UPLOAD_INTEGRITY_MISMATCH")
        assertThat(jobCount(fixture.record.versionId)).isZero()
        val remaining =
            s3Client.listObjectVersions(
                ListObjectVersionsRequest
                    .builder()
                    .bucket(bucket)
                    .prefix(fixture.location.key)
                    .build(),
            )
        assertThat(
            remaining
                .versions()
                .filter { it.key() == fixture.location.key }
                .map { it.versionId() },
        ).doesNotContain(uploadedVersionId)
    }

    private fun createUpload(expectedBody: ByteArray): UploadFixture {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val location = storageAdapter.resolveUploadLocation(documentId, versionId, NOW)
        val upload =
            CompanyDocumentUpload.of(
                "BUSINESS_REGISTRATION",
                "document.pdf",
                CONTENT_TYPE,
                expectedBody.size.toLong(),
                checksumHex(expectedBody),
            )
        val record =
            uploadPort.createOrFind(
                InitialCompanyDocumentSaveCommand(
                    documentId = documentId,
                    versionId = versionId,
                    uploaderAccountId = accountId,
                    idempotencyKey = UUID.randomUUID(),
                    upload = upload,
                    storageLocation = location,
                    uploadUrlIssuedAt = NOW,
                    uploadUrlExpiresAt = NOW.plusMinutes(10),
                    uploadSessionExpiresAt = NOW.plusMinutes(30),
                    createdAt = NOW,
                ),
            )
        return UploadFixture(record, location)
    }

    private fun put(
        location: CompanyDocumentStorageLocation,
        body: ByteArray,
    ) {
        val ticket =
            storageAdapter.createUploadTicket(
                CompanyDocumentPresignCommand(
                    location,
                    CONTENT_TYPE,
                    checksumBase64(body),
                    Duration.ofMinutes(10),
                    NOW.plusMinutes(10),
                    body.size.toLong(),
                ),
            )
        val request = HttpRequest.newBuilder(URI.create(ticket.url)).PUT(HttpRequest.BodyPublishers.ofByteArray(body))
        ticket.headers.forEach(request::header)
        val response = HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
    }

    private fun jobCount(versionId: UUID): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_document_ocr_jobs WHERE version_id = ?",
                Long::class.java,
                versionId,
            ),
        )

    private fun jobChecksum(versionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT sha256 FROM company_document_ocr_jobs WHERE version_id = ?",
                String::class.java,
                versionId,
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "upload-flow-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun checksumHex(body: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body))

    private fun checksumBase64(body: ByteArray): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(body))

    private data class UploadFixture(
        val record: CompanyDocumentUploadRecord,
        val location: CompanyDocumentStorageLocation,
    )

    private companion object {
        const val ACCESS_KEY = "mate-test-access"
        const val SECRET_KEY = "mate-test-secret"
        const val CONTENT_TYPE = "application/pdf"
        val EXPECTED_BODY: ByteArray = "%PDF-1.7\nexpected".toByteArray()
        val TAMPERED_BODY: ByteArray = "%PDF-1.7\ntampered".toByteArray()
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
        val FIXED_CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC)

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
