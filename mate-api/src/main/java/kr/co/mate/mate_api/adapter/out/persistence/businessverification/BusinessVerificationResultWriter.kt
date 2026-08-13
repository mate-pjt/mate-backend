package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyLookupStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_RESULTS
import org.jooq.DSLContext
import java.time.OffsetDateTime
import java.util.UUID

/** 공식 검증 accepted/rejected 결과와 업종 match snapshot을 저장한다. */
internal class BusinessVerificationResultWriter(
    private val industryResolver: BusinessVerificationIndustryResolver,
) {
    fun writeAccepted(
        tx: DSLContext,
        command: CompleteAcceptedBusinessVerificationCommand,
        completedAt: OffsetDateTime,
    ) {
        val resolution = industryResolver.resolve(tx, command.naraProposal.industries)
        val primary = resolution.primary
        tx
            .insertInto(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID, command.resultId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFICATION_JOB_ID, command.identity.jobId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID, command.identity.versionId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID, command.identity.ocrResultId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME, RESULT_ACCEPTED)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.RESULT_DIGEST, command.resultDigest.value)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS, command.ntsValidation.status.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CODE, command.ntsValidation.validCode)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CHECKED_AT, command.ntsValidation.checkedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS, command.ntsBusinessStatus.status.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CODE, command.ntsBusinessStatus.statusCode)
            .set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CHECKED_AT,
                command.ntsBusinessStatus.checkedAt,
            ).set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS, command.naraProposal.lookupStatus.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_CHECKED_AT, command.naraProposal.checkedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_COMPANY_NAME, command.naraProposal.companyName)
            .set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_REPRESENTATIVE_NAME,
                command.naraProposal.representativeName,
            ).set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_PHONE_NUMBER, command.naraProposal.telephoneNumber)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_BASE_ADDRESS, command.naraProposal.baseAddress)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSED_DETAIL_ADDRESS, command.naraProposal.detailAddress)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_INDUSTRY_ID, primary?.industryId)
            .set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_NARA_INDUSTRY_CODE,
                primary?.candidate?.industryCode,
            ).set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_SOURCE_INDUSTRY_NAME,
                primary?.candidate?.industryName,
            ).set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PRIMARY_RESOLVED_INDUSTRY_NAME,
                primary?.resolvedName,
            ).set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSAL_SOURCE,
                if (command.naraProposal.lookupStatus == NaraCompanyLookupStatus.REGISTERED) SOURCE_NARA else SOURCE_USER_REQUIRED,
            ).set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.PROPOSAL_REVISION, 1)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFIED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.CREATED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.UPDATED_AT, completedAt)
            .execute()
        resolution.mappings.forEach { mapping ->
            tx
                .insertInto(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES)
                .set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.ID, UUID.randomUUID())
                .set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.VERIFICATION_RESULT_ID, command.resultId)
                .set(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.REGISTRATION_ORDER,
                    mapping.candidate.registrationOrder,
                ).set(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.NARA_INDUSTRY_CODE,
                    mapping.candidate.industryCode,
                ).set(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.NARA_SOURCE_INDUSTRY_NAME,
                    mapping.candidate.industryName,
                ).set(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.RESOLVED_INDUSTRY_NAME,
                    mapping.resolvedName,
                ).set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.INDUSTRY_ID, mapping.industryId)
                .set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.MAPPING_STATUS, mapping.status)
                .set(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.NARA_REPRESENTATIVE,
                    mapping.candidate.representative,
                ).set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.IS_PRIMARY, mapping === primary)
                .set(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.CREATED_AT, completedAt)
                .execute()
        }
    }

    fun writeRejected(
        tx: DSLContext,
        command: CompleteRejectedBusinessVerificationCommand,
        completedAt: OffsetDateTime,
    ) {
        tx
            .insertInto(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID, command.resultId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFICATION_JOB_ID, command.identity.jobId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID, command.identity.versionId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID, command.identity.ocrResultId)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OUTCOME, RESULT_REJECTED)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.RESULT_DIGEST, command.resultDigest.value)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_STATUS, command.ntsValidation.status.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CODE, command.ntsValidation.validCode)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_AUTHENTICITY_CHECKED_AT, command.ntsValidation.checkedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS, command.ntsBusinessStatus?.status?.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CODE, command.ntsBusinessStatus?.statusCode)
            .set(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NTS_BUSINESS_STATUS_CHECKED_AT,
                command.ntsBusinessStatus?.checkedAt,
            ).set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.REJECTION_REASON, command.rejectionReason.name)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.NARA_LOOKUP_STATUS, NARA_SKIPPED)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERIFIED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.CREATED_AT, completedAt)
            .set(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.UPDATED_AT, completedAt)
            .execute()
    }
}
