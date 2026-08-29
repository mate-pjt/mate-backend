package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalIdentity
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalPrimaryIndustry
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalPublicInformation
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadSnapshot
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository

/** 검증 결과에서 owner 문서까지 한 행으로 조회하고 current 관계만 stale로 분류하는 jOOQ adapter다. */
@Repository
class CompanyRegistrationProposalQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyRegistrationProposalQueryPort {
    /** 전체 업종 후보나 row lock 없이 owner의 proposal ID 한 건만 MVCC snapshot으로 조회한다. */
    override fun findOwned(query: FindOwnedCompanyRegistrationProposalQuery): CompanyRegistrationProposalReadSnapshot? =
        try {
            val record =
                dsl
                    .select(
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFICATION_JOB_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.RESULT_DIGEST,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSAL_REVISION,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_COMPANY_NAME,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_BASE_ADDRESS,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_DETAIL_ADDRESS,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_PHONE_NUMBER,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_INDUSTRY_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_NARA_INDUSTRY_CODE,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS,
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.RESULT_DIGEST,
                        BUSINESS_REGISTRATION_OCR_RESULTS.ID,
                        BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID,
                        BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED,
                        BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED,
                        BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_PROVENANCE,
                        BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED,
                        BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED,
                        BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED,
                        BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_PROVENANCE,
                        COMPANY_DOCUMENT_VERSIONS.ID,
                        COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID,
                        COMPANY_DOCUMENT_VERSIONS.STATUS,
                        COMPANY_DOCUMENTS.ID,
                        COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                        INDUSTRIES.ID,
                        INDUSTRIES.CODE,
                        INDUSTRIES.NAME,
                    ).from(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
                    .join(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                    .on(
                        BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(
                            BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFICATION_JOB_ID,
                        ),
                    ).join(BUSINESS_REGISTRATION_OCR_RESULTS)
                    .on(
                        BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(
                            BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID,
                        ),
                    ).join(COMPANY_DOCUMENT_VERSIONS)
                    .on(
                        COMPANY_DOCUMENT_VERSIONS.ID.eq(
                            BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID,
                        ),
                    ).join(COMPANY_DOCUMENTS)
                    .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                    .leftJoin(INDUSTRIES)
                    .on(INDUSTRIES.ID.eq(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_INDUSTRY_ID))
                    .and(INDUSTRIES.IS_ACTIVE.isTrue)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.CODE.eq(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_NARA_INDUSTRY_CODE))
                    .where(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID.eq(query.proposalId))
                    .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(query.accountId))
                    .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                    .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                    .fetchOne()
                    ?: return null
            record.toSnapshot()
        } catch (_: DataAccessException) {
            persistenceError("회사 등록 제안을 조회할 수 없습니다.")
        }

    /** 현재 version·job·OCR·revision 관계는 stale로, master 업종 무효화는 nullable 업종으로 분리한다. */
    private fun Record.toSnapshot(): CompanyRegistrationProposalReadSnapshot {
        val proposalId = required(this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID], "회사 등록 제안 ID가 없습니다.")
        val resultVersionId =
            required(this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID], "회사 등록 제안 version ID가 없습니다.")
        val resultOcrId =
            required(this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID], "회사 등록 제안 OCR ID가 없습니다.")
        val resultJobId =
            required(
                this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFICATION_JOB_ID],
                "회사 등록 제안 검증 job ID가 없습니다.",
            )
        val resultDigest =
            required(this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.RESULT_DIGEST], "회사 등록 제안 digest가 없습니다.")
        val documentId = required(this[COMPANY_DOCUMENTS.ID], "회사 문서 ID가 없습니다.")
        val currentVersionId = required(this[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "현재 회사 문서 version ID가 없습니다.")
        val versionId = required(this[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다.")
        val ocrId = required(this[BUSINESS_REGISTRATION_OCR_RESULTS.ID], "사업자등록증 OCR 결과 ID가 없습니다.")
        val ocrVersionId =
            required(this[BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID], "사업자등록증 OCR version ID가 없습니다.")
        val jobId = required(this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID], "사업자 검증 job ID가 없습니다.")
        val jobVersionId =
            required(this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID], "사업자 검증 job version ID가 없습니다.")
        val jobOcrId =
            required(this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID], "사업자 검증 job OCR ID가 없습니다.")
        val jobDigest = this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.RESULT_DIGEST]
        val revisionValue = this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSAL_REVISION]
        val certificateCompanyName = this[BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED]
        val certificateBusinessAddress = this[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED]
        val certificateProfileReady =
            !certificateCompanyName.isNullOrBlank() &&
                !certificateBusinessAddress.isNullOrBlank() &&
                this[BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_PROVENANCE] == CERTIFICATE_OCR_PROVENANCE &&
                this[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_PROVENANCE] == CERTIFICATE_OCR_PROVENANCE
        val isCurrent =
            currentVersionId == resultVersionId &&
                versionId == resultVersionId &&
                this[COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID] == documentId &&
                this[COMPANY_DOCUMENT_VERSIONS.STATUS] == CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED.name &&
                jobId == resultJobId &&
                jobVersionId == resultVersionId &&
                jobOcrId == resultOcrId &&
                this[BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS] == SUCCEEDED_JOB_STATUS &&
                jobDigest == resultDigest &&
                ocrId == resultOcrId &&
                ocrVersionId == resultVersionId &&
                this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME] == ACCEPTED_OUTCOME &&
                this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS] == MATCHED_AUTHENTICITY &&
                this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS] == ACTIVE_BUSINESS_STATUS &&
                this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS] in CURRENT_NARA_STATUSES &&
                revisionValue == CURRENT_PROPOSAL_REVISION &&
                certificateProfileReady
        val revision = revisionValue?.takeIf { it >= 1 }?.let(::CompanyRegistrationProposalRevision)
        val primaryIndustry =
            this[INDUSTRIES.ID]?.let {
                CompanyRegistrationProposalPrimaryIndustry(
                    required(this[INDUSTRIES.CODE], "주력 업종 코드가 없습니다."),
                    required(this[INDUSTRIES.NAME], "주력 업종명이 없습니다."),
                )
            }
        return CompanyRegistrationProposalReadSnapshot(
            proposalId = CompanyRegistrationProposalId(proposalId),
            revision = revision,
            documentId = documentId,
            versionId = resultVersionId,
            state =
                if (isCurrent) {
                    CompanyRegistrationProposalReadState.CURRENT
                } else {
                    CompanyRegistrationProposalReadState.STALE
                },
            identity =
                CompanyRegistrationProposalIdentity(
                    BusinessNumber(
                        required(
                            this[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED],
                            "사업자등록번호 OCR 결과가 없습니다.",
                        ),
                    ),
                    required(
                        this[BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED],
                        "대표자명 OCR 결과가 없습니다.",
                    ),
                    required(
                        this[BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED],
                        "개업일 OCR 결과가 없습니다.",
                    ),
                ),
            profile =
                CompanyRegistrationProposalProfile(
                    certificateCompanyName,
                    certificateBusinessAddress,
                    null,
                    this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_PHONE_NUMBER],
                ),
            primaryIndustry = primaryIndustry,
            publicInformation =
                publicInformation(
                    companyName = this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_COMPANY_NAME],
                    baseAddress = this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_BASE_ADDRESS],
                    detailAddress = this[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_DETAIL_ADDRESS],
                ),
        )
    }

    /** 나라장터 주소 조각은 비교용으로만 합치며 둘 다 없으면 공개정보 snapshot을 만들지 않는다. */
    private fun publicInformation(
        companyName: String?,
        baseAddress: String?,
        detailAddress: String?,
    ): CompanyRegistrationProposalPublicInformation? {
        val normalizedCompanyName = companyName?.trim()?.takeIf(String::isNotEmpty)
        val businessAddress =
            listOfNotNull(
                baseAddress?.trim()?.takeIf(String::isNotEmpty),
                detailAddress?.trim()?.takeIf(String::isNotEmpty),
            ).joinToString(" ").takeIf(String::isNotEmpty)
        if (normalizedCompanyName == null && businessAddress == null) return null
        return CompanyRegistrationProposalPublicInformation(normalizedCompanyName, businessAddress)
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val ACTIVE_DOCUMENT_STATUS = "ACTIVE"
        const val SUCCEEDED_JOB_STATUS = "SUCCEEDED"
        const val ACCEPTED_OUTCOME = "ACCEPTED"
        const val MATCHED_AUTHENTICITY = "MATCHED"
        const val ACTIVE_BUSINESS_STATUS = "ACTIVE"
        const val CURRENT_PROPOSAL_REVISION = 1
        const val CERTIFICATE_OCR_PROVENANCE = "BUSINESS_REGISTRATION_CERTIFICATE_OCR"
        val CURRENT_NARA_STATUSES = setOf("REGISTERED", "NOT_REGISTERED")
    }
}
