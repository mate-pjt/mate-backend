package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfilePrimaryIndustryReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime

class CompanyBasicProfileQueryServiceTest {
    @Test
    fun `VIEW 권한 뒤 저장 profile을 읽고 일부 주소와 current 주 업종을 공개 결과로 만든다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingReadPort(profile(baseAddress = "서울시 중구"))
        val result = service(authorization, port).get(command())

        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_VIEW)
        assertThat(port.companyIds).containsExactly(COMPANY_ID)
        assertThat(result.address?.zipCode).isNull()
        assertThat(result.address?.baseAddress).isEqualTo("서울시 중구")
        assertThat(result.primaryIndustry?.code).isEqualTo("4989")
        assertThat(result.primaryIndustries.map { it.code }).containsExactly("4989", "4991")
        assertThat(result.verificationStatus).isEqualTo(CompanyVerificationStatus.UNVERIFIED)
        assertThat(result.representativeName).isNull()
        assertThat(result.establishedYear).isNull()
        assertThat(result.profilePhotoUrl).isNull()
    }

    @Test
    fun `저장된 사진 key는 화면용 URL로 바꾸고 key 원문은 내보내지 않는다`() {
        val requestedKeys = mutableListOf<String>()
        val viewUrls =
            CompanyProfilePhotoViewUrlPort { companyId, key ->
                assertThat(companyId).isEqualTo(COMPANY_ID)
                requestedKeys += key
                "https://storage.example.invalid/photo?signature=synthetic"
            }

        val result =
            service(RecordingCompanyAuthorization(COMPANY_ID), RecordingReadPort(profile().copy(profilePhotoKey = PHOTO_KEY)), viewUrls)
                .get(command())

        assertThat(requestedKeys).containsExactly(PHOTO_KEY)
        assertThat(result.profilePhotoUrl).isEqualTo("https://storage.example.invalid/photo?signature=synthetic")
    }

    @Test
    fun `사진 URL 서명이 실패해도 기본 정보는 돌려주고 사진만 비운다`() {
        val failing = CompanyProfilePhotoViewUrlPort { _, _ -> throw MateException(CompanyDocumentErrorCode.STORAGE_UNAVAILABLE) }

        val result =
            service(RecordingCompanyAuthorization(COMPANY_ID), RecordingReadPort(profile().copy(profilePhotoKey = PHOTO_KEY)), failing)
                .get(command())

        assertThat(result.companyId).isEqualTo(COMPANY_ID)
        assertThat(result.profilePhotoUrl).isNull()
    }

    @Test
    fun `주소 세 값과 current 주 업종이 없으면 nullable 객체로 보존한다`() {
        val result = service(RecordingCompanyAuthorization(COMPANY_ID), RecordingReadPort(profile())).get(command())

        assertThat(result.address).isNull()
        assertThat(result.primaryIndustry).isNotNull()

        val withoutIndustry = profile().copy(primaryIndustry = null)
        val nullableResult =
            service(RecordingCompanyAuthorization(COMPANY_ID), RecordingReadPort(withoutIndustry)).get(command())
        assertThat(nullableResult.primaryIndustry).isNull()
    }

    @Test
    fun `권한이 없으면 profile 존재를 조회하지 않고 membership forbidden이다`() {
        val port = RecordingReadPort(profile())
        val queryService = service(RecordingCompanyAuthorization(COMPANY_ID + 1), port)

        val error = assertThrows<MateException> { queryService.get(command()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.companyIds).isEmpty()
    }

    @Test
    fun `권한 확인 뒤 active 회사가 없으면 기존 company not found를 반환한다`() {
        val queryService = service(RecordingCompanyAuthorization(COMPANY_ID), RecordingReadPort(null))

        val error = assertThrows<MateException> { queryService.get(command()) }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
    }

    private fun command() = GetCompanyBasicProfileCommand(ACCOUNT_ID, COMPANY_ID)

    private fun service(
        authorization: RecordingCompanyAuthorization,
        port: RecordingReadPort,
        viewUrls: CompanyProfilePhotoViewUrlPort = CompanyProfilePhotoViewUrlPort { _, _ -> error("사진이 없으면 URL을 만들지 않는다") },
    ) = CompanyBasicProfileQueryService(authorization, port, viewUrls)

    private fun profile(baseAddress: String? = null) =
        CompanyBasicProfileReadModel(
            companyId = COMPANY_ID,
            companyName = "메이트건설",
            businessNumber = "1234567890",
            representativeName = null,
            verificationStatus = CompanyVerificationStatus.UNVERIFIED,
            zipCode = null,
            baseAddress = baseAddress,
            detailAddress = null,
            telephoneNumber = null,
            establishedYear = null,
            openingDate = null,
            profilePhotoKey = null,
            primaryIndustry = CompanyBasicProfilePrimaryIndustryReadModel("4989", "지반조성ㆍ포장공사업"),
            primaryIndustries =
                listOf(
                    CompanyBasicProfilePrimaryIndustryReadModel("4989", "지반조성ㆍ포장공사업"),
                    CompanyBasicProfilePrimaryIndustryReadModel("4991", "금속창호ㆍ지붕건축물조립공사업"),
                ),
            updatedAt = UPDATED_AT,
        )

    private class RecordingReadPort(
        private val profile: CompanyBasicProfileReadModel?,
    ) : CompanyBasicProfileReadPort {
        val companyIds = mutableListOf<Long>()

        override fun findActive(companyId: Long): CompanyBasicProfileReadModel? {
            companyIds += companyId
            return profile
        }
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        const val PHOTO_KEY = "managed/company-documents/9/profile-photo/upload/promotion"
        val UPDATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-28T10:00:00+09:00")
    }
}
