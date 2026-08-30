package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationCertificate
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationValuePolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 승인하려는 회사정보가 현재 검증된 증명서에서 읽은 값인지 확인한다. */
@Component
class CompanyProfileBasicInformationProposalSourceVerifier(
    private val dsl: DSLContext,
) {
    /** 회사, 최신 문서, 문서에서 읽은 결과가 모두 이어질 때만 증명서 값을 반환한다. */
    fun verify(proposal: LockedCompanyProfileProposal): CompanyProfileBasicInformationCertificate {
        if (proposal.sourceType != CERTIFICATE_SOURCE) persistenceError()
        val documentId = proposal.sourceDocumentId ?: persistenceError()
        val versionId = proposal.sourceDocumentVersionId ?: persistenceError()
        val ocrResultId = proposal.sourceOcrResultId ?: persistenceError()
        val record =
            dsl
                .select(
                    BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED,
                ).from(COMPANIES)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.COMPANY_ID.eq(COMPANIES.ID))
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(COMPANY_DOCUMENTS.ID))
                .join(BUSINESS_REGISTRATION_OCR_RESULTS)
                .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                .where(COMPANIES.ID.eq(proposal.companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .and(COMPANIES.VERIFICATION_STATUS.eq(COMPANY_VERIFIED))
                .and(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID.eq(versionId))
                .and(COMPANY_DOCUMENTS.ID.eq(documentId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
                .and(COMPANY_DOCUMENTS.CURRENT_VERSION_ID.eq(versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFIED))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(ocrResultId))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED.eq(COMPANIES.BUSINESS_NUMBER))
                .fetchOne()
                ?: persistenceError()
        return CompanyProfileBasicInformationCertificate(
            companyName = requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED]),
            representativeName = requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED]),
            openingDate = parseOpeningDate(record[BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED]),
            fullAddress =
                CompanyProfileBasicInformationValuePolicy.normalizeAddress(
                    requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED]),
                ) ?: persistenceError(),
        )
    }

    private fun parseOpeningDate(value: String?): LocalDate =
        runCatching { LocalDate.parse(requiredText(value), DateTimeFormatter.BASIC_ISO_DATE) }
            .getOrElse { persistenceError() }

    private fun requiredText(value: String?): String = value?.takeIf(String::isNotBlank) ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "회사 기본정보 proposal source가 현재 verified 증명서와 일치하지 않습니다.")

    private companion object {
        const val CERTIFICATE_SOURCE = "BUSINESS_REGISTRATION_CERTIFICATE"
        const val COMPANY_VERIFIED = "VERIFIED"
        const val DOCUMENT_ACTIVE = "ACTIVE"
        const val VERSION_VERIFIED = "VERIFIED"
    }
}
