package kr.co.mate.mate_api.adapter.out.storage.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm
import software.amazon.awssdk.services.s3.model.ChecksumMode
import software.amazon.awssdk.services.s3.model.CopyObjectRequest
import software.amazon.awssdk.services.s3.model.CopyObjectResponse
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectResponse
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse
import software.amazon.awssdk.services.s3.model.ObjectVersion
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.model.ServerSideEncryption
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

class S3CompanyDocumentStorageAdapterTest {
    @Test
    @DisplayName("업로드 위치 adapter는 문서·버전·생성 시각을 그대로 전달하고 gateway 위치를 반환한다")
    fun resolveUploadLocation_validDocumentVersionAndTime_returnsGatewayLocation() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version")
        doReturn(location).`when`(gateway).resolveUploadLocation(DOCUMENT_ID, VERSION_ID, CREATED_AT)

        val result = S3CompanyDocumentStorageAdapter(gateway).resolveUploadLocation(DOCUMENT_ID, VERSION_ID, CREATED_AT)

        assertThat(result).isSameAs(location)
        verify(gateway).resolveUploadLocation(DOCUMENT_ID, VERSION_ID, CREATED_AT)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("업로드 티켓 adapter는 서명 입력을 그대로 전달하고 URL·헤더·만료 시각을 보존한다")
    fun createUploadTicket_validCommand_returnsGatewayTicket() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val command =
            CompanyDocumentPresignCommand(
                CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version"),
                "application/pdf",
                CHECKSUM_BASE64,
                Duration.ofMinutes(10),
                CREATED_AT.plusMinutes(10),
                1024L,
            )
        val ticket =
            CompanyDocumentUploadTicket(
                "PUT",
                "https://storage.example.invalid/company-documents/upload",
                mapOf("Content-Type" to "application/pdf", "x-amz-checksum-sha256" to CHECKSUM_BASE64),
                command.expiresAt,
            )
        doReturn(ticket).`when`(gateway).createUploadTicket(command)

        val result = S3CompanyDocumentStorageAdapter(gateway).createUploadTicket(command)

        assertThat(result).isSameAs(ticket)
        verify(gateway).createUploadTicket(command)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("업로드 조회 adapter는 정확한 위치를 전달하고 발견된 object metadata를 그대로 반환한다")
    fun inspectUploadedObject_found_returnsGatewayInspection() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version")
        val inspection =
            CompanyDocumentObjectInspection.Found(
                "application/pdf",
                1024L,
                CHECKSUM_BASE64,
                requireNotNull(CompanyDocumentStorageVersionId.from("exact-version")),
                CompanyDocumentStorageEncryption.AES256,
                CREATED_AT,
            )
        doReturn(inspection).`when`(gateway).inspectUploadedObject(location)

        val result = S3CompanyDocumentStorageAdapter(gateway).inspectUploadedObject(location)

        assertThat(result).isSameAs(inspection)
        verify(gateway).inspectUploadedObject(location)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("업로드 조회 adapter는 object가 없다는 결과를 오류나 발견 상태로 바꾸지 않는다")
    fun inspectUploadedObject_missing_returnsMissing() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/missing-version")
        doReturn(CompanyDocumentObjectInspection.Missing).`when`(gateway).inspectUploadedObject(location)

        val result = S3CompanyDocumentStorageAdapter(gateway).inspectUploadedObject(location)

        assertThat(result).isSameAs(CompanyDocumentObjectInspection.Missing)
        verify(gateway).inspectUploadedObject(location)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("거부된 업로드 삭제 adapter는 위치와 정확한 버전을 전달하고 삭제 성공을 반환한다")
    fun deleteRejectedObjectVersion_deleted_returnsTrue() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version")
        val versionId = requireNotNull(CompanyDocumentStorageVersionId.from("exact-rejected-version"))
        doReturn(true).`when`(gateway).deleteRejectedObjectVersion(location, versionId)

        val result = S3CompanyDocumentStorageAdapter(gateway).deleteRejectedObjectVersion(location, versionId)

        assertThat(result).isTrue()
        verify(gateway).deleteRejectedObjectVersion(location, versionId)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("거부된 업로드 삭제 adapter는 gateway의 삭제 실패를 성공으로 숨기지 않는다")
    fun deleteRejectedObjectVersion_notDeleted_returnsFalse() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version")
        val versionId = requireNotNull(CompanyDocumentStorageVersionId.from("exact-rejected-version"))
        doReturn(false).`when`(gateway).deleteRejectedObjectVersion(location, versionId)

        val result = S3CompanyDocumentStorageAdapter(gateway).deleteRejectedObjectVersion(location, versionId)

        assertThat(result).isFalse()
        verify(gateway).deleteRejectedObjectVersion(location, versionId)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    @DisplayName("업로드 조회 adapter는 저장소 장애를 object 없음으로 바꾸지 않고 원래 오류를 전달한다")
    fun inspectUploadedObject_gatewayFailure_propagatesFailure() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "quarantine/test-version")
        val failure = MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        doThrow(failure).`when`(gateway).inspectUploadedObject(location)

        assertThatThrownBy {
            S3CompanyDocumentStorageAdapter(gateway).inspectUploadedObject(location)
        }.isSameAs(failure)
        verify(gateway).inspectUploadedObject(location)
        verifyNoMoreInteractions(gateway)
    }

    @Test
    fun `Spring에는 저장소 책임별 포트 구현이 정확히 하나씩 등록된다`() {
        AnnotationConfigApplicationContext().use { context ->
            context.beanFactory.registerSingleton(
                "companyDocumentS3Gateway",
                mock(CompanyDocumentS3Gateway::class.java),
            )
            context.register(
                S3CompanyDocumentStorageAdapter::class.java,
                S3CompanyDocumentOcrStorageAdapter::class.java,
                S3CompanyDocumentAccessStorageAdapter::class.java,
                S3CompanyDocumentObjectCleanupStorageAdapter::class.java,
                S3CompanyDocumentPurgeStorageAdapter::class.java,
            )
            context.refresh()

            assertThat(context.getBeansOfType(CompanyDocumentStoragePort::class.java)).hasSize(1)
            assertThat(context.getBeansOfType(CompanyDocumentOcrStoragePort::class.java)).hasSize(1)
            assertThat(context.getBeansOfType(CompanyDocumentAccessStoragePort::class.java)).hasSize(1)
            assertThat(context.getBeansOfType(CompanyDocumentObjectCleanupStoragePort::class.java)).hasSize(1)
            assertThat(context.getBeansOfType(CompanyDocumentPurgeStoragePort::class.java)).hasSize(1)
        }
    }

    @Test
    fun `책임별 adapter는 허용된 exact-version 연산만 gateway에 위임한다`() {
        val gateway = mock(CompanyDocumentS3Gateway::class.java)
        val location = CompanyDocumentStorageLocation("private-company-documents", "managed/private-key")
        val source = CompanyDocumentStorageLocation("private-company-documents", "quarantine/private-key")
        val versionId = requireNotNull(CompanyDocumentStorageVersionId.from("exact-version"))
        val ocrCommand = CompanyDocumentOcrDownloadPresignCommand(location, versionId, Duration.ofMinutes(2))
        val accessCommand =
            CompanyDocumentUserAccessPresignCommand(
                location,
                versionId,
                "application/pdf",
                "사업자등록증.pdf",
                CompanyDocumentAccessPurpose.PREVIEW,
                Duration.ofMinutes(2),
            )
        val promotionCommand =
            PromoteCompanyDocumentObjectCommand(
                PROMOTION_ID,
                source,
                versionId,
                location,
                "application/pdf",
                1024,
                CHECKSUM_BASE64,
            )

        S3CompanyDocumentOcrStorageAdapter(gateway).run {
            createOcrDownloadTicket(ocrCommand)
            resolveManagedLocation(source, PROMOTION_ID)
            promoteToManaged(promotionCommand)
        }
        S3CompanyDocumentAccessStorageAdapter(gateway).createUserAccessTicket(accessCommand)
        S3CompanyDocumentObjectCleanupStorageAdapter(gateway).run {
            deleteObjectVersion(location, versionId)
            purgeAllObjectVersions(location)
        }
        S3CompanyDocumentPurgeStorageAdapter(gateway).purgeAllObjectVersions(location)

        verify(gateway).createOcrDownloadTicket(ocrCommand)
        verify(gateway).resolveManagedLocation(source, PROMOTION_ID)
        verify(gateway).promoteToManaged(promotionCommand)
        verify(gateway).createUserAccessTicket(accessCommand)
        verify(gateway).deleteObjectVersion(location, versionId)
        verify(gateway, times(2)).purgeAllObjectVersions(location)
    }

    @Test
    fun `managed 위치는 quarantine source와 promotion UUID 조합으로만 만든다`() {
        val properties = properties(sseRequired = true)
        presigner(properties).use { presigner ->
            val gateway = CompanyDocumentS3Gateway(presigner, mock(S3Client::class.java), properties)

            assertThatThrownBy {
                gateway.resolveManagedLocation(
                    CompanyDocumentStorageLocation(properties.bucket, "unexpected/private-key"),
                    PROMOTION_ID,
                )
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
                assertThat(it.message).doesNotContain("unexpected/private-key")
            }
        }
    }

    @Test
    fun `사용자 GET은 exact version과 2분 cache type disposition sanitized filename을 서명한다`() {
        val properties = properties(sseRequired = true)
        presigner(properties).use { presigner ->
            val clock = Clock.fixed(Instant.parse("2026-08-13T03:00:00Z"), java.time.ZoneOffset.UTC)
            val adapter = CompanyDocumentS3Gateway(presigner, mock(S3Client::class.java), properties, presigner, clock)
            val command =
                CompanyDocumentUserAccessPresignCommand(
                    CompanyDocumentStorageLocation(properties.bucket, "managed/company-documents/exact"),
                    CompanyDocumentStorageVersionId.from("exact-version")!!,
                    "application/pdf",
                    "한글\r\n/secret\";.pdf",
                    CompanyDocumentAccessPurpose.DOWNLOAD,
                    Duration.ofMinutes(2),
                )
            val ticket =
                adapter.createUserAccessTicket(command)

            val decoded = URLDecoder.decode(ticket.url, StandardCharsets.UTF_8)
            assertThat(decoded).contains(
                "versionId=exact-version",
                "response-cache-control=private,no-store",
                "response-content-type=application/pdf",
                "response-content-disposition=attachment",
                "filename*=UTF-8''",
            )
            assertThat(decoded).doesNotContain("\r", "\n", "/secret", "secret\";")
            assertThat(ticket.expiresAt).isEqualTo(OffsetDateTime.parse("2026-08-13T03:02:00Z"))
            assertThat(ticket.toString()).doesNotContain(ticket.url, "exact-version", properties.bucket)
            assertThat(command.toString()).doesNotContain("exact-version", properties.bucket, "secret")
        }
    }

    @Test
    fun `S3 PUT URL은 Content-Type checksum SSE AES256을 서명하고 정확한 headers를 반환한다`() {
        val properties = properties(sseRequired = true)
        presigner(properties).use { presigner ->
            val adapter = CompanyDocumentS3Gateway(presigner, mock(S3Client::class.java), properties)
            val location = adapter.resolveUploadLocation(DOCUMENT_ID, VERSION_ID, CREATED_AT)
            val ticket =
                adapter.createUploadTicket(
                    CompanyDocumentPresignCommand(
                        location,
                        "application/pdf",
                        CHECKSUM_BASE64,
                        Duration.ofMinutes(10),
                        CREATED_AT.plusMinutes(10),
                        1024L,
                    ),
                )

            val signedHeaders = queryParameter(ticket.url, "X-Amz-SignedHeaders")
            assertThat(location.key).isEqualTo("quarantine/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID")
            assertThat(signedHeaders).contains("content-type", "content-length", "x-amz-checksum-sha256", "x-amz-server-side-encryption")
            assertThat(ticket.headers).containsEntry("Content-Type", "application/pdf")
            assertThat(ticket.headers).containsEntry("x-amz-checksum-sha256", CHECKSUM_BASE64)
            assertThat(ticket.headers).containsEntry("x-amz-server-side-encryption", "AES256")
            assertThat(ticket.expiresAt).isEqualTo(CREATED_AT.plusMinutes(10))
            assertThat(ticket.toString()).doesNotContain(ticket.url, CHECKSUM_BASE64)
            assertThat(location.toString()).doesNotContain(properties.bucket, location.key)
        }
    }

    @Test
    fun `local MinIO 설정은 SSE header를 요구하지 않는다`() {
        val properties = properties(sseRequired = false)
        presigner(properties).use { presigner ->
            val adapter = CompanyDocumentS3Gateway(presigner, mock(S3Client::class.java), properties)
            val location = adapter.resolveUploadLocation(DOCUMENT_ID, VERSION_ID, CREATED_AT)
            val ticket =
                adapter.createUploadTicket(
                    CompanyDocumentPresignCommand(
                        location,
                        "image/png",
                        CHECKSUM_BASE64,
                        Duration.ofMinutes(10),
                        CREATED_AT.plusMinutes(10),
                        1024L,
                    ),
                )

            assertThat(queryParameter(ticket.url, "X-Amz-SignedHeaders")).doesNotContain("x-amz-server-side-encryption")
            assertThat(ticket.headers).doesNotContainKey("x-amz-server-side-encryption")
        }
    }

    @Test
    fun `HEAD는 checksum mode를 활성화하고 version ID와 SSE를 내부 metadata로 변환한다`() {
        val client = mock(S3Client::class.java)
        doAnswer {
            HeadObjectResponse
                .builder()
                .contentType("application/pdf")
                .contentLength(1024)
                .checksumSHA256(CHECKSUM_BASE64)
                .versionId("sensitive-version-id")
                .serverSideEncryption(ServerSideEncryption.AES256)
                .lastModified(Instant.parse("2026-08-12T12:00:00Z"))
                .build()
        }.`when`(client).headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest::class.java))
        val properties = properties(sseRequired = true)

        val inspection =
            presigner(properties).use { presigner ->
                CompanyDocumentS3Gateway(presigner, client, properties)
                    .inspectUploadedObject(CompanyDocumentStorageLocation("private-company-documents", "private-key"))
            }

        assertThat(inspection).isInstanceOf(CompanyDocumentObjectInspection.Found::class.java)
        val found = inspection as CompanyDocumentObjectInspection.Found
        assertThat(found.contentType).isEqualTo("application/pdf")
        assertThat(found.sizeBytes).isEqualTo(1024)
        assertThat(found.checksumSha256Base64).isEqualTo(CHECKSUM_BASE64)
        assertThat(found.encryption).isEqualTo(CompanyDocumentStorageEncryption.AES256)
        assertThat(found.versionId).isEqualTo(CompanyDocumentStorageVersionId.from("sensitive-version-id"))
        assertThat(found.toString()).doesNotContain(CHECKSUM_BASE64, "sensitive-version-id")
        val request = ArgumentCaptor.forClass(HeadObjectRequest::class.java)
        verify(client).headObject(request.capture())
        assertThat(request.value.checksumMode()).isEqualTo(ChecksumMode.ENABLED)
    }

    @Test
    fun `OCR GET URL은 OCR runtime endpoint와 정확한 object version을 2분 동안만 서명한다`() {
        val properties = properties(sseRequired = false)
        val location = CompanyDocumentStorageLocation("private-company-documents", "private-key")
        val versionId = requireNotNull(CompanyDocumentStorageVersionId.from("sensitive-version-id"))

        presigner(properties).use { uploadPresigner ->
            presigner(properties, URI.create("http://minio:9000")).use { ocrPresigner ->
                val ticket =
                    CompanyDocumentS3Gateway(
                        uploadPresigner,
                        mock(S3Client::class.java),
                        properties,
                        ocrPresigner,
                    ).createOcrDownloadTicket(
                        CompanyDocumentOcrDownloadPresignCommand(
                            location,
                            versionId,
                            Duration.ofMinutes(2),
                        ),
                    )

                assertThat(URI.create(ticket.url).host).isEqualTo("minio")
                assertThat(queryParameter(ticket.url, "versionId")).isEqualTo("sensitive-version-id")
                assertThat(queryParameter(ticket.url, "X-Amz-Expires")).isEqualTo("120")
                assertThat(ticket.toString()).doesNotContain(ticket.url, "private-key", "sensitive-version-id")
            }
        }
    }

    @Test
    fun `무결성 실패 삭제는 정확한 object version을 지정한다`() {
        val client = mock(S3Client::class.java)
        doAnswer { DeleteObjectResponse.builder().build() }
            .`when`(client)
            .deleteObject(org.mockito.ArgumentMatchers.any(DeleteObjectRequest::class.java))
        val properties = properties(sseRequired = true)
        val location = CompanyDocumentStorageLocation("private-company-documents", "private-key")
        val versionId = requireNotNull(CompanyDocumentStorageVersionId.from("sensitive-version-id"))

        val deleted =
            presigner(properties).use { presigner ->
                CompanyDocumentS3Gateway(presigner, client, properties)
                    .deleteRejectedObjectVersion(location, versionId)
            }

        assertThat(deleted).isTrue()
        val request = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
        verify(client).deleteObject(request.capture())
        assertThat(request.value.versionId()).isEqualTo("sensitive-version-id")
        assertThat(versionId.toString()).doesNotContain("sensitive-version-id")
    }

    @Test
    fun `purge는 exact key의 전 페이지 versions와 delete markers만 수집 후 삭제하고 재조회한다`() {
        val client = mock(S3Client::class.java)
        val exactKey = "managed/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID"
        val siblingKey = "$exactKey-sibling"
        val responses =
            ArrayDeque(
                listOf(
                    ListObjectVersionsResponse
                        .builder()
                        .versions(
                            objectVersion(exactKey, "exact-v1"),
                            objectVersion(siblingKey, "sibling-v1"),
                        ).deleteMarkers(deleteMarker(exactKey, "exact-delete-marker"))
                        .isTruncated(true)
                        .nextKeyMarker(exactKey)
                        .nextVersionIdMarker("exact-v1")
                        .build(),
                    ListObjectVersionsResponse
                        .builder()
                        .versions(objectVersion(exactKey, "exact-v2"))
                        .isTruncated(false)
                        .build(),
                    ListObjectVersionsResponse
                        .builder()
                        .versions(objectVersion(siblingKey, "sibling-v1"))
                        .isTruncated(false)
                        .build(),
                ),
            )
        doAnswer { responses.removeFirst() }
            .`when`(client)
            .listObjectVersions(org.mockito.ArgumentMatchers.any(ListObjectVersionsRequest::class.java))
        doAnswer { DeleteObjectResponse.builder().build() }
            .`when`(client)
            .deleteObject(org.mockito.ArgumentMatchers.any(DeleteObjectRequest::class.java))
        val properties = properties(sseRequired = true)

        val purged =
            presigner(properties).use { presigner ->
                CompanyDocumentS3Gateway(presigner, client, properties)
                    .purgeAllObjectVersions(CompanyDocumentStorageLocation(properties.bucket, exactKey))
            }

        assertThat(purged).isTrue()
        val listRequests = ArgumentCaptor.forClass(ListObjectVersionsRequest::class.java)
        verify(client, times(3)).listObjectVersions(listRequests.capture())
        assertThat(listRequests.allValues).allSatisfy { request ->
            assertThat(request.prefix()).isEqualTo(exactKey)
        }
        assertThat(listRequests.allValues[1].keyMarker()).isEqualTo(exactKey)
        assertThat(listRequests.allValues[1].versionIdMarker()).isEqualTo("exact-v1")

        val deleteRequests = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
        verify(client, times(3)).deleteObject(deleteRequests.capture())
        assertThat(deleteRequests.allValues.map { it.key() }).containsOnly(exactKey)
        assertThat(deleteRequests.allValues.map { it.versionId() })
            .containsExactlyInAnyOrder("exact-v1", "exact-v2", "exact-delete-marker")
        assertThat(deleteRequests.allValues.map { it.versionId() }).doesNotContain("sibling-v1")
    }

    @Test
    fun `purge pagination marker가 진전하지 않으면 삭제하지 않고 안전 실패한다`() {
        val client = mock(S3Client::class.java)
        doAnswer {
            ListObjectVersionsResponse
                .builder()
                .versions(objectVersion("private-key", "exact-v1"))
                .isTruncated(true)
                .build()
        }.`when`(client)
            .listObjectVersions(org.mockito.ArgumentMatchers.any(ListObjectVersionsRequest::class.java))
        val properties = properties(sseRequired = true)

        val purged =
            presigner(properties).use { presigner ->
                CompanyDocumentS3Gateway(presigner, client, properties)
                    .purgeAllObjectVersions(CompanyDocumentStorageLocation(properties.bucket, "private-key"))
            }

        assertThat(purged).isFalse()
        verify(client, times(0)).deleteObject(org.mockito.ArgumentMatchers.any(DeleteObjectRequest::class.java))
    }

    @Test
    fun `OCR 성공 승격은 exact source version을 managed key로 복사하고 결과 version과 checksum을 재검증한다`() {
        val client = mock(S3Client::class.java)
        doAnswer { CopyObjectResponse.builder().versionId("managed-version-id").build() }
            .`when`(client)
            .copyObject(org.mockito.ArgumentMatchers.any(CopyObjectRequest::class.java))
        doAnswer {
            HeadObjectResponse
                .builder()
                .contentType("application/pdf")
                .contentLength(1024)
                .checksumSHA256(CHECKSUM_BASE64)
                .versionId("managed-version-id")
                .serverSideEncryption(ServerSideEncryption.AES256)
                .lastModified(Instant.parse("2026-08-12T12:00:00Z"))
                .build()
        }.`when`(client).headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest::class.java))
        val properties = properties(sseRequired = true)
        val source =
            CompanyDocumentStorageLocation(
                "private-company-documents",
                "quarantine/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID",
            )

        val managed =
            presigner(properties).use { presigner ->
                CompanyDocumentS3Gateway(presigner, client, properties)
                    .promoteToManaged(
                        PromoteCompanyDocumentObjectCommand(
                            PROMOTION_ID,
                            source,
                            requireNotNull(CompanyDocumentStorageVersionId.from("source-version-id")),
                            CompanyDocumentStorageLocation(
                                source.bucket,
                                "${source.key.replaceFirst("quarantine/", "managed/")}/$PROMOTION_ID",
                            ),
                            "application/pdf",
                            1024,
                            CHECKSUM_BASE64,
                        ),
                    )
            }

        assertThat(managed.location.key)
            .isEqualTo("managed/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID/$PROMOTION_ID")
        assertThat(managed.toString()).doesNotContain("managed-version-id", managed.location.key)
        val copyRequest = ArgumentCaptor.forClass(CopyObjectRequest::class.java)
        verify(client).copyObject(copyRequest.capture())
        assertThat(copyRequest.value.sourceBucket()).isEqualTo("private-company-documents")
        assertThat(copyRequest.value.sourceKey()).isEqualTo(source.key)
        assertThat(copyRequest.value.sourceVersionId()).isEqualTo("source-version-id")
        assertThat(copyRequest.value.checksumAlgorithm()).isEqualTo(ChecksumAlgorithm.SHA256)
        assertThat(copyRequest.value.serverSideEncryption()).isEqualTo(ServerSideEncryption.AES256)
        val headRequest = ArgumentCaptor.forClass(HeadObjectRequest::class.java)
        verify(client).headObject(headRequest.capture())
        assertThat(headRequest.value.versionId()).isEqualTo("managed-version-id")
        assertThat(headRequest.value.checksumMode()).isEqualTo(ChecksumMode.ENABLED)
    }

    @Test
    fun `managed HEAD version이 copy 응답과 다르거나 없으면 해당 copy version을 지우고 실패한다`() {
        listOf("different-version", null).forEach { inspectedVersion ->
            val client = mock(S3Client::class.java)
            doAnswer { CopyObjectResponse.builder().versionId("managed-version-id").build() }
                .`when`(client)
                .copyObject(org.mockito.ArgumentMatchers.any(CopyObjectRequest::class.java))
            doAnswer {
                val builder =
                    HeadObjectResponse
                        .builder()
                        .contentType("application/pdf")
                        .contentLength(1024)
                        .checksumSHA256(CHECKSUM_BASE64)
                        .serverSideEncryption(ServerSideEncryption.AES256)
                        .lastModified(Instant.parse("2026-08-12T12:00:00Z"))
                inspectedVersion?.let(builder::versionId)
                builder.build()
            }.`when`(client).headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest::class.java))
            val properties = properties(sseRequired = true)
            val source =
                CompanyDocumentStorageLocation(
                    properties.bucket,
                    "quarantine/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID",
                )

            presigner(properties).use { presigner ->
                assertThatThrownBy {
                    CompanyDocumentS3Gateway(presigner, client, properties)
                        .promoteToManaged(
                            PromoteCompanyDocumentObjectCommand(
                                PROMOTION_ID,
                                source,
                                requireNotNull(CompanyDocumentStorageVersionId.from("source-version-id")),
                                CompanyDocumentStorageLocation(
                                    source.bucket,
                                    "managed/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID/$PROMOTION_ID",
                                ),
                                "application/pdf",
                                1024,
                                CHECKSUM_BASE64,
                            ),
                        )
                }.isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
                }
            }
            val deleteRequest = ArgumentCaptor.forClass(DeleteObjectRequest::class.java)
            verify(client).deleteObject(deleteRequest.capture())
            assertThat(deleteRequest.value.versionId()).isEqualTo("managed-version-id")
        }
    }

    @Test
    fun `HEAD 404는 미업로드로 구분하고 5xx는 안전한 저장소 503으로 변환한다`() {
        val properties = properties(sseRequired = true)
        val location = CompanyDocumentStorageLocation("private-company-documents", "private-key")
        val missingClient = mock(S3Client::class.java)
        doAnswer {
            throw S3Exception
                .builder()
                .statusCode(404)
                .message("not found")
                .build()
        }.`when`(missingClient)
            .headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest::class.java))
        val unavailableClient = mock(S3Client::class.java)
        doAnswer {
            throw S3Exception
                .builder()
                .statusCode(503)
                .message("upstream unavailable")
                .build()
        }.`when`(unavailableClient)
            .headObject(org.mockito.ArgumentMatchers.any(HeadObjectRequest::class.java))

        presigner(properties).use { presigner ->
            assertThat(CompanyDocumentS3Gateway(presigner, missingClient, properties).inspectUploadedObject(location))
                .isEqualTo(CompanyDocumentObjectInspection.Missing)
        }
        presigner(properties).use { presigner ->
            assertThatThrownBy {
                CompanyDocumentS3Gateway(presigner, unavailableClient, properties).inspectUploadedObject(location)
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
                assertThat(it.message).doesNotContain("private-key")
            }
        }
    }

    private fun properties(sseRequired: Boolean) =
        CompanyDocumentStorageProperties(
            endpoint = URI.create("http://localhost:9000"),
            region = "ap-northeast-2",
            bucket = "private-company-documents",
            pathStyleAccess = true,
            presignDuration = Duration.ofMinutes(10),
            sessionDuration = Duration.ofMinutes(30),
            sseRequired = sseRequired,
            accessKey = "test-access",
            secretKey = "test-secret",
        )

    private fun objectVersion(
        key: String,
        versionId: String,
    ): ObjectVersion =
        ObjectVersion
            .builder()
            .key(key)
            .versionId(versionId)
            .build()

    private fun deleteMarker(
        key: String,
        versionId: String,
    ): DeleteMarkerEntry =
        DeleteMarkerEntry
            .builder()
            .key(key)
            .versionId(versionId)
            .build()

    private fun presigner(
        properties: CompanyDocumentStorageProperties,
        endpoint: URI? = properties.endpoint,
    ): S3Presigner {
        val builder =
            S3Presigner
                .builder()
                .region(Region.of(properties.region))
                .credentialsProvider(
                    StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey, properties.secretKey)),
                ).serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
        endpoint?.let(builder::endpointOverride)
        return builder.build()
    }

    private fun queryParameter(
        url: String,
        name: String,
    ): String =
        URI
            .create(url)
            .rawQuery
            .split('&')
            .first { it.substringBefore('=') == name }
            .substringAfter('=')
            .let { URLDecoder.decode(it, StandardCharsets.UTF_8) }

    private companion object {
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val PROMOTION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000074")
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
    }
}
