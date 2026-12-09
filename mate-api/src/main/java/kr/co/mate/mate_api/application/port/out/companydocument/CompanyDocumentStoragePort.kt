package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 비공개 object 위치·서명 발급과 업로드된 object 검증을 제공하는 저장소 경계다. */
interface CompanyDocumentStoragePort {
    /** 원본 파일명이나 Account 식별자 없이 UUID 기반 quarantine 위치를 결정한다. */
    fun resolveUploadLocation(
        documentId: UUID,
        versionId: UUID,
        createdAt: OffsetDateTime,
    ): CompanyDocumentStorageLocation

    /** Content-Type과 SHA-256 checksum, 환경별 SSE header가 서명된 PUT 티켓을 만든다. */
    fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket

    /** checksum 응답을 활성화한 HEAD로 현재 object의 검증 metadata와 불변 version을 읽는다. */
    fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection

    /** 무결성에 실패한 정확한 object version을 best-effort로 삭제하고 성공 여부만 반환한다. */
    fun deleteRejectedObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean
}

/** 권한 확인이 끝난 managed exact version의 사용자 GET 티켓만 발급하는 저장소 경계다. */
fun interface CompanyDocumentAccessStoragePort {
    fun createUserAccessTicket(command: CompanyDocumentUserAccessPresignCommand): CompanyDocumentUserAccessTicket
}

class CompanyDocumentUserAccessPresignCommand(
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
    val contentType: String,
    val filename: String,
    val purpose: CompanyDocumentAccessPurpose,
    val signatureDuration: Duration,
) {
    override fun toString(): String =
        "CompanyDocumentUserAccessPresignCommand(contentType=$contentType, purpose=$purpose, " +
            "signatureDuration=$signatureDuration, storageIdentity=[REDACTED])"
}

class CompanyDocumentUserAccessTicket(
    val url: String,
    val expiresAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyDocumentUserAccessTicket([REDACTED])"
}

/** OCR worker만 사용하는 exact-version 다운로드와 managed 승격 저장소 경계다. */
interface CompanyDocumentOcrStoragePort {
    /** OCR 서비스가 정확한 object version 하나만 2분 동안 읽을 수 있는 GET 티켓을 만든다. */
    fun createOcrDownloadTicket(command: CompanyDocumentOcrDownloadPresignCommand): CompanyDocumentOcrDownloadTicket

    /** promotion마다 고유한 UUID suffix를 붙여 stale cleanup과 다음 copy가 같은 key를 공유하지 않게 한다. */
    fun resolveManagedLocation(
        sourceLocation: CompanyDocumentStorageLocation,
        promotionId: UUID,
    ): CompanyDocumentStorageLocation

    /** OCR 성공 object의 정확한 source version을 deterministic managed key로 복사하고 다시 검증한다. */
    fun promoteToManaged(command: PromoteCompanyDocumentObjectCommand): ManagedCompanyDocumentObject
}

/** application과 persistence 사이에서만 전달하는 비공개 bucket·key다. */
data class CompanyDocumentStorageLocation(
    val bucket: String,
    val key: String,
) {
    /** bucket과 key는 어떤 로그·예외에도 원문으로 출력하지 않는다. */
    override fun toString(): String = "CompanyDocumentStorageLocation([REDACTED])"
}

/** presigner에 전달할 저장 위치, 서명 필수 header 값과 응답 만료 시각이다. */
class CompanyDocumentPresignCommand(
    val storageLocation: CompanyDocumentStorageLocation,
    val contentType: String,
    val checksumSha256Base64: String,
    val signatureDuration: Duration,
    val expiresAt: OffsetDateTime,
    /** 값이 있으면 PUT 서명에 넣어 이 크기의 파일만 받는다. */
    val contentLength: Long? = null,
) {
    /** 저장 위치와 전체 checksum을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "CompanyDocumentPresignCommand(contentType=$contentType, expiresAt=$expiresAt, signing=[REDACTED])"
}

/** OCR 전용 endpoint로 정확한 격리 object version을 서명할 때 필요한 비공개 입력이다. */
class CompanyDocumentOcrDownloadPresignCommand(
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
    val signatureDuration: Duration,
) {
    override fun toString(): String =
        "CompanyDocumentOcrDownloadPresignCommand(signatureDuration=$signatureDuration, storageIdentity=[REDACTED])"
}

/** FastAPI 요청 body에만 전달하고 로그·예외 문자열에서는 URL을 숨기는 단일 object GET 티켓이다. */
class CompanyDocumentOcrDownloadTicket(
    val url: String,
) {
    override fun toString(): String = "CompanyDocumentOcrDownloadTicket([REDACTED])"
}

/** 격리 object를 관리 영역에 승격할 때 원본 bytes와 metadata가 같은지 검증하는 입력이다. */
class PromoteCompanyDocumentObjectCommand(
    val promotionId: UUID,
    val sourceLocation: CompanyDocumentStorageLocation,
    val sourceVersionId: CompanyDocumentStorageVersionId,
    val targetLocation: CompanyDocumentStorageLocation,
    val expectedContentType: String,
    val expectedSizeBytes: Long,
    val expectedChecksumSha256Base64: String,
) {
    override fun toString(): String =
        "PromoteCompanyDocumentObjectCommand(promotionId=$promotionId, expectedContentType=$expectedContentType, " +
            "expectedSizeBytes=$expectedSizeBytes, storageIdentity=[REDACTED])"
}

/** 재검증된 managed object의 exact version이며 모든 저장 위치 식별자는 문자열 출력에서 숨긴다. */
class ManagedCompanyDocumentObject(
    val location: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
    val encryption: CompanyDocumentStorageEncryption,
    val uploadedAt: OffsetDateTime,
) {
    override fun toString(): String = "ManagedCompanyDocumentObject([REDACTED])"
}

/** HEAD 결과는 존재하지 않음과 검증할 수 있는 object metadata를 명시적으로 구분한다. */
sealed interface CompanyDocumentObjectInspection {
    data object Missing : CompanyDocumentObjectInspection

    /** object의 검증 metadata이며 checksum과 version ID는 문자열 출력에서 숨긴다. */
    class Found(
        val contentType: String?,
        val sizeBytes: Long,
        val checksumSha256Base64: String?,
        val versionId: CompanyDocumentStorageVersionId?,
        val encryption: CompanyDocumentStorageEncryption?,
        val uploadedAt: OffsetDateTime?,
    ) : CompanyDocumentObjectInspection {
        override fun toString(): String =
            "CompanyDocumentObjectInspection.Found(contentType=$contentType, sizeBytes=$sizeBytes, " +
                "encryption=$encryption, uploadedAt=$uploadedAt, storageIdentity=[REDACTED])"
    }
}

/** versioning이 켜진 private bucket에서 object 한 세대를 불변으로 가리키는 내부 식별자다. */
class CompanyDocumentStorageVersionId private constructor(
    val value: String,
) {
    companion object {
        /** S3 호환 저장소의 빈 값·null version은 versioning 미보장으로 간주한다. */
        fun from(value: String?): CompanyDocumentStorageVersionId? =
            value
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.let(::CompanyDocumentStorageVersionId)
    }

    /** object version 원문은 로그·예외 문자열에 노출하지 않는다. */
    override fun toString(): String = "CompanyDocumentStorageVersionId([REDACTED])"

    override fun equals(other: Any?): Boolean = other is CompanyDocumentStorageVersionId && value == other.value

    override fun hashCode(): Int = value.hashCode()
}
