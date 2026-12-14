package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxItemReadModel
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadModel
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxPageReadQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentBoxQueryPort
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository

/** 회사 귀속 문서마다 교체 후보 또는 현재 버전 하나를 선택해 안정적인 page로 읽는다. */
@Repository
class CompanyDocumentBoxQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentBoxQueryPort {
    private val displayedVersion = COMPANY_DOCUMENT_VERSIONS.`as`("displayed_version")
    private val displayedVersionId =
        DSL.coalesce(
            COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
            COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
        )
    private val contentType =
        DSL.coalesce(
            displayedVersion.CONFIRMED_CONTENT_TYPE,
            displayedVersion.DECLARED_CONTENT_TYPE,
        )
    private val sizeBytes =
        DSL.coalesce(
            displayedVersion.CONFIRMED_SIZE_BYTES,
            displayedVersion.DECLARED_SIZE_BYTES,
        )
    private val uploadedAt =
        DSL.coalesce(
            displayedVersion.UPLOAD_CONFIRMED_AT,
            displayedVersion.CREATED_AT,
        )
    private val isCurrent = COMPANY_DOCUMENTS.CURRENT_VERSION_ID.eq(displayedVersion.ID)
    private val verificationEvidence =
        DSL.exists(
            DSL
                .selectOne()
                .from(COMPANIES)
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID))
                .where(COMPANIES.ID.eq(COMPANY_DOCUMENTS.COMPANY_ID))
                .and(COMPANIES.DELETED_AT.isNull)
                .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(COMPANY_DOCUMENTS.ID)),
        )

    /** 회사에 연결된 활성 문서에서 화면에 표시할 한 버전씩을 골라 page로 반환한다. */
    override fun findPage(query: CompanyDocumentBoxPageReadQuery): CompanyDocumentBoxPageReadModel =
        try {
            val condition =
                COMPANY_DOCUMENTS.COMPANY_ID
                    .eq(query.companyId)
                    .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE))
                    .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                    .and(COMPANY_DOCUMENTS.PURGED_AT.isNull)

            // count와 content가 동일한 회사 귀속 문서 조건을 사용해 page metadata가 어긋나지 않게 한다.
            val totalElements =
                dsl
                    .selectCount()
                    .from(COMPANY_DOCUMENTS)
                    .where(condition)
                    .fetchOne(0, Long::class.java) ?: 0L

            // 교체 처리 중이면 후보 버전을, 아니면 현재 적용 버전을 한 행의 표시 대상으로 선택한다.
            val content =
                dsl
                    .select(
                        COMPANY_DOCUMENTS.ID,
                        COMPANY_DOCUMENTS.DOCUMENT_TYPE,
                        displayedVersion.ID,
                        displayedVersion.VERSION_NUMBER,
                        displayedVersion.STATUS,
                        displayedVersion.ORIGINAL_FILENAME,
                        contentType,
                        sizeBytes,
                        BUSINESS_REGISTRATION_OCR_RESULTS.PAGE_COUNT,
                        displayedVersion.UPLOADER_DISPLAY_NAME_SNAPSHOT,
                        uploadedAt,
                        displayedVersion.UPDATED_AT,
                        isCurrent,
                        verificationEvidence,
                    ).from(COMPANY_DOCUMENTS)
                    .join(displayedVersion)
                    .on(displayedVersion.ID.eq(displayedVersionId))
                    .leftJoin(BUSINESS_REGISTRATION_OCR_RESULTS)
                    .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(displayedVersion.ID))
                    .where(condition)
                    .orderBy(displayedVersion.UPDATED_AT.desc(), COMPANY_DOCUMENTS.ID.desc())
                    .limit(query.size)
                    .offset(query.offset)
                    .fetch(::toReadModel)

            CompanyDocumentBoxPageReadModel(content, totalElements)
        } catch (_: DataAccessException) {
            persistenceError()
        }

    /** DB 행을 저장 위치와 OCR 원문이 없는 목록 전용 값으로 변환한다. */
    private fun toReadModel(record: Record) =
        CompanyDocumentBoxItemReadModel(
            documentId = required(record[COMPANY_DOCUMENTS.ID]),
            documentType = enumValue(required(record[COMPANY_DOCUMENTS.DOCUMENT_TYPE])),
            versionId = required(record[displayedVersion.ID]),
            versionNumber = required(record[displayedVersion.VERSION_NUMBER]),
            status = status(required(record[displayedVersion.STATUS])),
            filename = required(record[displayedVersion.ORIGINAL_FILENAME]),
            contentType = required(record[contentType]),
            sizeBytes = required(record[sizeBytes]),
            pageCount = record[BUSINESS_REGISTRATION_OCR_RESULTS.PAGE_COUNT],
            uploaderDisplayName = record[displayedVersion.UPLOADER_DISPLAY_NAME_SNAPSHOT],
            uploadedAt = required(record[uploadedAt]),
            modifiedAt = required(record[displayedVersion.UPDATED_AT]),
            current = record[isCurrent] == true,
            verificationEvidence = record[verificationEvidence] == true,
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun enumValue(value: String): CompanyDocumentType =
        runCatching { CompanyDocumentType.valueOf(value) }.getOrElse { persistenceError() }

    private fun status(value: String): CompanyDocumentVersionStatus =
        runCatching { CompanyDocumentVersionStatus.valueOf(value) }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)

    private companion object {
        const val ACTIVE = "ACTIVE"
    }
}
