package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeOverviewReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** verified 회사가 실제로 참조하는 문서 version의 구조화된 심사 근거만 읽는다. */
@Component
internal class CompanyRegistrationDisputeVerificationEvidenceReader(
    private val dsl: DSLContext,
) {
    fun find(overview: CompanyRegistrationDisputeOverviewReadModel): CompanyRegistrationDisputeVerificationEvidenceReadModel {
        if (overview.verifiedCompany.verificationStatus == "LEGACY") {
            return CompanyRegistrationDisputeVerificationEvidenceReadModel(CompanyRegistrationDisputeEvidenceType.LEGACY)
        }
        val versionId = overview.verifiedDocumentVersionId
        if (versionId == null && overview.verifiedCompanyEvidencePurgedAt != null) {
            return CompanyRegistrationDisputeVerificationEvidenceReadModel(CompanyRegistrationDisputeEvidenceType.PURGED)
        }
        if (versionId == null) return consistencyError("인증 회사의 문서 근거가 없습니다.")
        val record =
            dsl
                .select(
                    COMPANY_DOCUMENTS.DOCUMENT_TYPE,
                    COMPANY_DOCUMENT_VERSIONS.STATUS,
                    BUSINESS_REGISTRATION_OCR_RESULTS.DETECTED_DOCUMENT_KIND,
                    BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE,
                    BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.REJECTION_REASON,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CHECKED_AT,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CHECKED_AT,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_CHECKED_AT,
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFIED_AT,
                ).from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .leftJoin(BUSINESS_REGISTRATION_OCR_RESULTS)
                .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                .leftJoin(
                    BUSINESS_REGISTRATION_VERIFICATION_RESULTS,
                ).on(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(COMPANY_DOCUMENTS.COMPANY_ID.eq(overview.verifiedCompany.id))
                .fetchOne() ?: consistencyError("인증 회사의 문서 근거가 연결되지 않았습니다.")
        return CompanyRegistrationDisputeVerificationEvidenceReadModel(
            evidenceType = CompanyRegistrationDisputeEvidenceType.DOCUMENT,
            documentType = record[COMPANY_DOCUMENTS.DOCUMENT_TYPE],
            versionStatus = record[COMPANY_DOCUMENT_VERSIONS.STATUS],
            detectedDocumentKind = record[BUSINESS_REGISTRATION_OCR_RESULTS.DETECTED_DOCUMENT_KIND],
            issueDate = record[BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE],
            businessNumberNormalized = record[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED]?.trim(),
            openingDate = record[BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED]?.let(::parseBasicDate),
            outcome = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME],
            rejectionReason = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.REJECTION_REASON],
            ntsAuthenticityStatus = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS],
            ntsAuthenticityCheckedAt = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CHECKED_AT],
            ntsBusinessStatus = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS],
            ntsBusinessStatusCheckedAt = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CHECKED_AT],
            naraLookupStatus = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS],
            naraCheckedAt = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_CHECKED_AT],
            verifiedAt = record[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFIED_AT],
        )
    }

    private fun parseBasicDate(value: String): LocalDate = LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
