package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companymerge.CompanyMergeProposalWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyActiveAdminRefreshCancellationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyAutomaticG2bProfileInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyAutomaticIndustryInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProcurementPerformanceDetachmentWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileProposalInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CompanyIndustryPrimaryConfirmationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CompanyRegistrationProfilePromotionCoordinator
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CorrectionSelectedIndustryMembershipWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CorrectionTargetProfileReconciliationCoordinator
import kr.co.mate.mate_api.generated.jooq.tables.records.BusinessRegistrationVerificationResultsRecord
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.postgresql.util.PSQLException
import org.postgresql.util.ServerErrorMessage
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.DataIntegrityViolationException
import java.lang.reflect.InvocationTargetException
import java.util.UUID

class CompanyRegistrationPersistenceAdapterSecurityTest {
    private val adapter =
        CompanyRegistrationPersistenceAdapter(
            mock(DSLContext::class.java),
            mock(CompanyRegistrationProfilePromotionCoordinator::class.java),
            mock(InitialCompanyAdminMembershipWriter::class.java),
            mock(UnverifiedCompanyVerificationWriter::class.java),
            mock(CompanyMergeProposalWriter::class.java),
            mock(CompanyRegistrationConflictWriter::class.java),
            mock(CompanyRegistrationConflictFactReader::class.java),
            mock(CompanyIndustryPrimaryConfirmationWriter::class.java),
            CompanyRegionAddressCandidateReader(),
            mock(CompanyBusinessNumberCorrectionWriter::class.java),
            mock(CompanyAutomaticIndustryInvalidationWriter::class.java),
            mock(CompanyAutomaticG2bProfileInvalidationWriter::class.java),
            mock(CompanyProcurementPerformanceDetachmentWriter::class.java),
            mock(CompanyProfileProposalInvalidationWriter::class.java),
            mock(CompanyActiveAdminRefreshCancellationWriter::class.java),
            mock(CorrectionTargetProfileReconciliationCoordinator::class.java),
            mock(CorrectionSelectedIndustryMembershipWriter::class.java),
        )

    @Test
    fun `unknown 또는 constraint 없는 DataAccessException은 SQL 원인 체인을 MateException에 연결하지 않는다`() {
        val sensitiveDetail = "duplicate key business_number=(1234567891)"
        val unknownConstraint =
            PSQLException(
                ServerErrorMessage(
                    "SERROR\u0000C23505\u0000Mduplicate key\u0000D$sensitiveDetail\u0000nunknown_sensitive_constraint\u0000\u0000",
                ),
            )
        assertThat(unknownConstraint.serverErrorMessage?.constraint).isEqualTo("unknown_sensitive_constraint")
        val cases =
            listOf(
                DataAccessResourceFailureException(sensitiveDetail, IllegalStateException(sensitiveDetail)) to
                    "회사 등록 transaction을 완료할 수 없습니다.",
                DataIntegrityViolationException(sensitiveDetail, unknownConstraint) to
                    "회사 등록 DB 제약을 만족할 수 없습니다.",
            )
        val method =
            CompanyRegistrationPersistenceAdapter::class.java
                .getDeclaredMethod(
                    "mapConstraintViolation",
                    DataAccessException::class.java,
                ).apply { isAccessible = true }

        cases.forEach { (exception, safeMessage) ->
            val invocationFailure = catchThrowable { method.invoke(adapter, exception) }

            assertThat(invocationFailure).isInstanceOf(InvocationTargetException::class.java)
            val mapped = (invocationFailure as InvocationTargetException).targetException
            assertThat(mapped).isInstanceOf(MateException::class.java)
            mapped as MateException
            assertThat(mapped.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            assertThat(mapped.message).isEqualTo(safeMessage)
            assertThat(mapped.cause).isNull()
            assertThat(mapped.toString()).doesNotContain(sensitiveDetail)
        }
    }

    @Test
    fun `LockedProposal 진단 문자열은 verification result 원문을 노출하지 않는다`() {
        val result =
            BusinessRegistrationVerificationResultsRecord().apply {
                proposedCompanyName = "노출금지회사"
                proposedRepresentativeName = "노출금지대표"
                proposedPhoneNumber = "010-1234-5678"
                proposedBaseAddress = "노출금지주소"
                proposedDetailAddress = "노출금지상세주소"
            }
        val nestedClass =
            CompanyRegistrationPersistenceAdapter::class.java.declaredClasses.single {
                it.simpleName == "LockedProposal"
            }
        val constructor = nestedClass.declaredConstructors.single { it.parameterCount == 7 }.apply { isAccessible = true }
        val versionId = UUID.randomUUID()
        val documentId = UUID.randomUUID()

        val lockedProposal =
            constructor.newInstance(
                result,
                versionId,
                documentId,
                "COMPANY_CONFIRMATION_REQUIRED",
                documentId,
                null,
                versionId,
            )
        val diagnostic = lockedProposal.toString()

        assertThat(diagnostic).contains("values=[REDACTED]")
        assertThat(diagnostic)
            .doesNotContain(
                "노출금지회사",
                "노출금지대표",
                "010-1234-5678",
                "노출금지주소",
                "노출금지상세주소",
            )
    }
}
