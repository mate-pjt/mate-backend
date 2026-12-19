package kr.co.mate.mate_api.adapter.out.storage.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUserAccessTicket
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm
import software.amazon.awssdk.services.s3.model.ChecksumMode
import software.amazon.awssdk.services.s3.model.CopyObjectRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectResponse
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.model.ServerSideEncryption
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** 발급·조회·삭제가 같은 경로를 사용한다. 회사 사진과 서류는 계정 번호가 같아도 제외한다. */
internal class AccountPhotoKeys(
    accountId: Long,
) {
    val uploadPrefix = "quarantine/company-documents/$accountId/account-profile-photo/"
    val managedPrefix = "managed/company-documents/$accountId/account-profile-photo/"

    /**
     * @param key 저장소가 돌려준 파일 경로
     * @return 해당 계정이 직접 올린 임시 사진 경로와 정확히 일치하면 참
     */
    fun isUpload(key: String): Boolean = key.startsWith(uploadPrefix) && UPLOAD_PHOTO.matches(key.substring(uploadPrefix.length))

    /**
     * @param key 조회하거나 삭제할 파일 경로
     * @return 해당 계정에서 확정한 사진 경로와 정확히 일치하면 참
     */
    fun isManaged(key: String): Boolean = key.startsWith(managedPrefix) && MANAGED_PHOTO.matches(key.substring(managedPrefix.length))
}

private const val PHOTO_UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val UPLOAD_PHOTO = Regex(PHOTO_UUID_PATTERN)
private val MANAGED_PHOTO = Regex("$PHOTO_UUID_PATTERN/$PHOTO_UUID_PATTERN")

/** S3 SDK와 presigner를 한 곳에 캡슐화하고 포트별 adapter가 재사용하는 exact-version gateway다. */
@Component
class CompanyDocumentS3Gateway(
    @param:Qualifier("companyDocumentS3Presigner")
    private val presigner: S3Presigner,
    private val s3Client: S3Client,
    private val properties: CompanyDocumentStorageProperties,
    @param:Qualifier("companyDocumentOcrS3Presigner")
    private val ocrPresigner: S3Presigner = presigner,
    private val clock: Clock = Clock.systemUTC(),
) {
    /** 저장 key에는 문서·version UUID와 생성 연월만 넣고 파일명·Account 식별자는 넣지 않는다. */
    fun resolveUploadLocation(
        documentId: UUID,
        versionId: UUID,
        createdAt: OffsetDateTime,
    ): CompanyDocumentStorageLocation {
        val year = createdAt.format(DateTimeFormatter.ofPattern("yyyy"))
        val month = createdAt.format(DateTimeFormatter.ofPattern("MM"))
        return CompanyDocumentStorageLocation(
            properties.bucket,
            "quarantine/company-documents/$year/$month/$documentId/$versionId",
        )
    }

    /** Content-Type·SHA-256 checksum과 설정된 SSE-S3를 PutObjectRequest에 넣어 함께 서명한다. */
    fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket {
        if (
            command.signatureDuration < CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION ||
            command.signatureDuration > properties.presignDuration
        ) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
        try {
            val putBuilder =
                PutObjectRequest
                    .builder()
                    .bucket(command.storageLocation.bucket)
                    .key(command.storageLocation.key)
                    .contentType(command.contentType)
                    .checksumSHA256(command.checksumSha256Base64)
            // 크기를 서명에 넣으면 선언한 크기와 다른 파일은 저장소가 받지 않는다. 브라우저가 Content-Length를 직접 붙인다.
            command.contentLength?.let { putBuilder.contentLength(it) }
            if (properties.sseRequired) {
                putBuilder.serverSideEncryption(ServerSideEncryption.AES256)
            }
            val presigned =
                presigner.presignPutObject(
                    PutObjectPresignRequest
                        .builder()
                        .signatureDuration(command.signatureDuration)
                        .putObjectRequest(putBuilder.build())
                        .build(),
                )
            val headers =
                linkedMapOf(
                    "Content-Type" to command.contentType,
                    "x-amz-checksum-sha256" to command.checksumSha256Base64,
                )
            if (properties.sseRequired) {
                headers["x-amz-server-side-encryption"] = ServerSideEncryption.AES256.toString()
            }
            return CompanyDocumentUploadTicket(
                method = "PUT",
                url = presigned.url().toExternalForm(),
                headers = headers,
                expiresAt = command.expiresAt,
            )
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    /** 현재 object를 checksum mode HEAD로 읽고 SDK 응답을 저장소 독립적인 metadata로 변환한다. */
    fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection {
        try {
            val response =
                s3Client.headObject(
                    HeadObjectRequest
                        .builder()
                        .bucket(location.bucket)
                        .key(location.key)
                        .checksumMode(ChecksumMode.ENABLED)
                        .build(),
                )
            return CompanyDocumentObjectInspection.Found(
                contentType = response.contentType(),
                sizeBytes = response.contentLength() ?: -1L,
                checksumSha256Base64 = response.checksumSHA256(),
                versionId = CompanyDocumentStorageVersionId.from(response.versionId()),
                encryption = response.toEncryption(),
                uploadedAt = response.lastModified()?.atOffset(ZoneOffset.UTC),
            )
        } catch (exception: S3Exception) {
            if (exception.statusCode() == 404) return CompanyDocumentObjectInspection.Missing
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    /** exact versionId까지 서명한 2분 GET URL을 OCR 내부 endpoint 기준으로 만든다. */
    fun createOcrDownloadTicket(command: CompanyDocumentOcrDownloadPresignCommand): CompanyDocumentOcrDownloadTicket {
        if (command.signatureDuration.compareTo(properties.ocrPresignDuration) != 0) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
        try {
            val getRequest =
                GetObjectRequest
                    .builder()
                    .bucket(command.storageLocation.bucket)
                    .key(command.storageLocation.key)
                    .versionId(command.storageVersionId.value)
                    .build()
            val presigned =
                ocrPresigner.presignGetObject(
                    GetObjectPresignRequest
                        .builder()
                        .signatureDuration(command.signatureDuration)
                        .getObjectRequest(getRequest)
                        .build(),
                )
            return CompanyDocumentOcrDownloadTicket(presigned.url().toExternalForm())
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    /** S3가 지원하는 response override만 사용한다. X-Content-Type-Options는 이 URL에서 보장하지 않는다. */
    fun createUserAccessTicket(command: CompanyDocumentUserAccessPresignCommand): CompanyDocumentUserAccessTicket {
        if (command.signatureDuration.compareTo(CompanyDocumentUploadPolicy.USER_DOWNLOAD_DURATION) != 0) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
        try {
            val disposition =
                if (command.purpose == CompanyDocumentAccessPurpose.PREVIEW) "inline" else "attachment"
            val safeFilename = sanitizeFilename(command.filename)
            val encodedFilename = encodeRfc5987(safeFilename)
            val request =
                GetObjectRequest
                    .builder()
                    .bucket(command.storageLocation.bucket)
                    .key(command.storageLocation.key)
                    .versionId(command.storageVersionId.value)
                    .responseCacheControl("private,no-store")
                    .responseContentType(command.contentType)
                    .responseContentDisposition(
                        "$disposition; filename=\"${asciiFilename(safeFilename)}\"; filename*=UTF-8''$encodedFilename",
                    ).build()
            val signed =
                presigner.presignGetObject(
                    GetObjectPresignRequest
                        .builder()
                        .signatureDuration(command.signatureDuration)
                        .getObjectRequest(request)
                        .build(),
                )
            return CompanyDocumentUserAccessTicket(
                signed.url().toExternalForm(),
                OffsetDateTime.now(clock).plus(command.signatureDuration),
            )
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    /**
     * 영구 보관 위치의 파일 하나를 화면에 바로 보여 줄 수 있도록 version 없이 GET URL을 서명한다.
     * key마다 복사 ID가 붙어 덮어쓰이지 않으므로 version을 지정하지 않아도 같은 파일을 가리킨다.
     *
     * @param location 영구 보관 위치(`managed/company-documents/`)의 bucket·key
     * @param signatureDuration URL 수명
     * @return 서명한 GET URL
     */
    fun createViewUrl(
        location: CompanyDocumentStorageLocation,
        signatureDuration: Duration,
    ): String {
        if (!location.key.startsWith(MANAGED_PREFIX)) throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        if (signatureDuration < CompanyDocumentUploadPolicy.MIN_PRESIGN_DURATION || signatureDuration > properties.presignDuration) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
        try {
            val request =
                GetObjectRequest
                    .builder()
                    .bucket(location.bucket)
                    .key(location.key)
                    .responseCacheControl("private,no-store")
                    .build()
            return presigner
                .presignGetObject(
                    GetObjectPresignRequest
                        .builder()
                        .signatureDuration(signatureDuration)
                        .getObjectRequest(request)
                        .build(),
                ).url()
                .toExternalForm()
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    private fun sanitizeFilename(filename: String): String {
        val normalized = filename.replace(Regex("[\\p{Cc}\\p{Cf}/\\\\\";]"), "_").trim().take(180)
        return normalized.ifBlank { "document" }
    }

    private fun asciiFilename(filename: String): String {
        val ascii = filename.map { if (it.code in 0x20..0x7e) it else '_' }.joinToString("").trim()
        return ascii.ifBlank { "document" }
    }

    private fun encodeRfc5987(filename: String): String =
        filename.toByteArray(StandardCharsets.UTF_8).joinToString("") { byte ->
            val value = byte.toInt() and 0xff
            if (
                value in 'a'.code..'z'.code ||
                value in 'A'.code..'Z'.code ||
                value in '0'.code..'9'.code ||
                value in RFC5987_ATTR_CHARS
            ) {
                value.toChar().toString()
            } else {
                "%${value.toString(16).uppercase().padStart(2, '0')}"
            }
        }

    /** exact source version을 promotion별 고유 managed key로 복사해 stale cleanup의 삭제 범위를 격리한다. */
    fun resolveManagedLocation(
        sourceLocation: CompanyDocumentStorageLocation,
        promotionId: UUID,
    ): CompanyDocumentStorageLocation {
        if (!sourceLocation.key.startsWith(QUARANTINE_PREFIX)) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
        val target =
            CompanyDocumentStorageLocation(
                sourceLocation.bucket,
                "${sourceLocation.key.replaceFirst(QUARANTINE_PREFIX, MANAGED_PREFIX)}/$promotionId",
            )
        return target
    }

    fun promoteToManaged(command: PromoteCompanyDocumentObjectCommand): ManagedCompanyDocumentObject {
        val target = resolveManagedLocation(command.sourceLocation, command.promotionId)
        if (target != command.targetLocation) throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        try {
            val copyBuilder =
                CopyObjectRequest
                    .builder()
                    .sourceBucket(command.sourceLocation.bucket)
                    .sourceKey(command.sourceLocation.key)
                    .sourceVersionId(command.sourceVersionId.value)
                    .destinationBucket(target.bucket)
                    .destinationKey(target.key)
                    .checksumAlgorithm(ChecksumAlgorithm.SHA256)
            if (properties.sseRequired) copyBuilder.serverSideEncryption(ServerSideEncryption.AES256)
            val copied = s3Client.copyObject(copyBuilder.build())
            val targetVersionId =
                CompanyDocumentStorageVersionId.from(copied.versionId())
                    ?: throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
            val inspected = inspectExactObject(target, targetVersionId)
            if (
                inspected.contentType != command.expectedContentType ||
                inspected.sizeBytes != command.expectedSizeBytes ||
                !checksumsEqual(inspected.checksumSha256Base64, command.expectedChecksumSha256Base64) ||
                inspected.versionId != targetVersionId ||
                inspected.encryption == null ||
                inspected.uploadedAt == null
            ) {
                deleteRejectedObjectVersion(target, targetVersionId)
                throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
            }
            return ManagedCompanyDocumentObject(target, targetVersionId, inspected.encryption, inspected.uploadedAt)
        } catch (exception: MateException) {
            throw exception
        } catch (exception: SdkException) {
            throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE)
        }
    }

    /** 검증 실패 object는 version ID까지 지정해 다른 세대를 삭제하지 않도록 한다. */
    fun deleteRejectedObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean =
        try {
            s3Client.deleteObject(
                DeleteObjectRequest
                    .builder()
                    .bucket(location.bucket)
                    .key(location.key)
                    .versionId(versionId.value)
                    .build(),
            )
            true
        } catch (exception: SdkException) {
            false
        }

    fun deleteObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean = deleteRejectedObjectVersion(location, versionId)

    /** exact key의 전체 version과 delete marker를 전 페이지 수집한 뒤 삭제하고 다시 조회해 확인한다. */
    fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean = purgeVersions(location) { it == location.key }

    /**
     * @param accountId 탈퇴가 확정된 계정 번호
     * @return 개인 사진과 임시 업로드의 모든 버전 및 삭제 표시가 사라졌으면 참, 재시도가 필요하면 거짓
     */
    fun purgeAccountPhotoVersions(accountId: Long): Boolean {
        val keys = AccountPhotoKeys(accountId)
        val managed = purgeVersions(CompanyDocumentStorageLocation(properties.bucket, keys.managedPrefix), keys::isManaged)
        val uploads = purgeVersions(CompanyDocumentStorageLocation(properties.bucket, keys.uploadPrefix), keys::isUpload)
        return managed && uploads
    }

    // 목록 조회의 접두사만으로 삭제를 결정하지 않고 각 키가 삭제 대상과 일치하는지 확인한다.
    private fun purgeVersions(
        location: CompanyDocumentStorageLocation,
        matches: (String) -> Boolean,
    ): Boolean =
        try {
            val storedObjects = collectVersions(location, matches) ?: return false
            storedObjects.forEach { storedObject ->
                s3Client.deleteObject(
                    DeleteObjectRequest
                        .builder()
                        .bucket(location.bucket)
                        .key(storedObject.key)
                        .versionId(storedObject.versionId)
                        .build(),
                )
            }
            collectVersions(location, matches)?.isEmpty() == true
        } catch (_: SdkException) {
            false
        }

    /** marker가 반복되거나 다음 marker가 없으면 무한 pagination 대신 안전 실패한다. */
    private fun collectVersions(
        location: CompanyDocumentStorageLocation,
        matches: (String) -> Boolean,
    ): Set<StoredObjectVersion>? {
        val collected = linkedSetOf<StoredObjectVersion>()
        val visitedMarkers = mutableSetOf<PaginationMarker>()
        var marker = PaginationMarker(null, null)
        while (true) {
            if (!visitedMarkers.add(marker)) return null
            val builder =
                ListObjectVersionsRequest
                    .builder()
                    .bucket(location.bucket)
                    .prefix(location.key)
            marker.keyMarker?.let(builder::keyMarker)
            marker.versionIdMarker?.let(builder::versionIdMarker)
            val response = s3Client.listObjectVersions(builder.build())
            response.versions().forEach { version ->
                val key = version.key() ?: return null
                if (matches(key)) {
                    val versionId = version.versionId()?.takeIf { it.isNotBlank() } ?: return null
                    collected += StoredObjectVersion(key, versionId)
                }
            }
            response.deleteMarkers().forEach { markerEntry ->
                val key = markerEntry.key() ?: return null
                if (matches(key)) {
                    val versionId = markerEntry.versionId()?.takeIf { it.isNotBlank() } ?: return null
                    collected += StoredObjectVersion(key, versionId)
                }
            }
            when (response.isTruncated()) {
                false -> return collected
                true -> Unit
                null -> return null
            }

            val next = PaginationMarker(response.nextKeyMarker(), response.nextVersionIdMarker())
            if (next == marker || (next.keyMarker == null && next.versionIdMarker == null)) return null
            marker = next
        }
    }

    private fun inspectExactObject(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): CompanyDocumentObjectInspection.Found {
        val response =
            s3Client.headObject(
                HeadObjectRequest
                    .builder()
                    .bucket(location.bucket)
                    .key(location.key)
                    .versionId(versionId.value)
                    .checksumMode(ChecksumMode.ENABLED)
                    .build(),
            )
        return CompanyDocumentObjectInspection.Found(
            response.contentType(),
            response.contentLength() ?: -1L,
            response.checksumSHA256(),
            CompanyDocumentStorageVersionId.from(response.versionId()),
            response.toEncryption(),
            response.lastModified()?.atOffset(ZoneOffset.UTC),
        )
    }

    private fun checksumsEqual(
        actual: String?,
        expected: String,
    ): Boolean =
        actual != null &&
            MessageDigest.isEqual(
                actual.toByteArray(StandardCharsets.US_ASCII),
                expected.toByteArray(StandardCharsets.US_ASCII),
            )

    /** 환경의 SSE 요구와 실제 HEAD 값을 비교해 일치하는 내부 암호화 값만 반환한다. */
    private fun HeadObjectResponse.toEncryption(): CompanyDocumentStorageEncryption? =
        when {
            properties.sseRequired && serverSideEncryption() == ServerSideEncryption.AES256 ->
                CompanyDocumentStorageEncryption.AES256
            !properties.sseRequired && serverSideEncryption() == null -> CompanyDocumentStorageEncryption.NONE
            else -> null
        }

    private companion object {
        const val QUARANTINE_PREFIX = "quarantine/company-documents/"
        const val MANAGED_PREFIX = "managed/company-documents/"
        val RFC5987_ATTR_CHARS = setOf('!', '#', '$', '&', '+', '-', '.', '^', '_', '`', '|', '~').map(Char::code).toSet()
    }

    private data class StoredObjectVersion(
        val key: String,
        val versionId: String,
    ) {
        override fun toString(): String = "StoredObjectVersion([REDACTED])"
    }

    private data class PaginationMarker(
        val keyMarker: String?,
        val versionIdMarker: String?,
    ) {
        override fun toString(): String = "PaginationMarker([REDACTED])"
    }
}

/** 업로드 위치·PUT 서명·HEAD 검증만 노출하는 adapter다. */
@Component
class S3CompanyDocumentStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
) : CompanyDocumentStoragePort {
    override fun resolveUploadLocation(
        documentId: UUID,
        versionId: UUID,
        createdAt: OffsetDateTime,
    ): CompanyDocumentStorageLocation = gateway.resolveUploadLocation(documentId, versionId, createdAt)

    override fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket =
        gateway.createUploadTicket(command)

    override fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection =
        gateway.inspectUploadedObject(location)

    override fun deleteRejectedObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean = gateway.deleteRejectedObjectVersion(location, versionId)
}

/** OCR 내부 GET과 managed copy 권한만 노출하는 adapter다. */
@Component
class S3CompanyDocumentOcrStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
) : CompanyDocumentOcrStoragePort {
    override fun createOcrDownloadTicket(command: CompanyDocumentOcrDownloadPresignCommand): CompanyDocumentOcrDownloadTicket =
        gateway.createOcrDownloadTicket(command)

    override fun resolveManagedLocation(
        sourceLocation: CompanyDocumentStorageLocation,
        promotionId: UUID,
    ): CompanyDocumentStorageLocation = gateway.resolveManagedLocation(sourceLocation, promotionId)

    override fun promoteToManaged(command: PromoteCompanyDocumentObjectCommand): ManagedCompanyDocumentObject =
        gateway.promoteToManaged(command)
}

/** 사용자 preview/download presign만 노출하는 adapter다. */
@Component
class S3CompanyDocumentAccessStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
) : CompanyDocumentAccessStoragePort {
    override fun createUserAccessTicket(command: CompanyDocumentUserAccessPresignCommand): CompanyDocumentUserAccessTicket =
        gateway.createUserAccessTicket(command)
}

/** exact version과 승격 target cleanup만 노출하는 adapter다. */
@Component
class S3CompanyDocumentObjectCleanupStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
) : CompanyDocumentObjectCleanupStoragePort {
    override fun deleteObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean = gateway.deleteObjectVersion(location, versionId)

    override fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean = gateway.purgeAllObjectVersions(location)
}

/** 보존기간이 끝난 문서 key 전체 purge만 노출하는 adapter다. */
@Component
class S3CompanyDocumentPurgeStorageAdapter(
    private val gateway: CompanyDocumentS3Gateway,
) : CompanyDocumentPurgeStoragePort {
    override fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean = gateway.purgeAllObjectVersions(location)
}
