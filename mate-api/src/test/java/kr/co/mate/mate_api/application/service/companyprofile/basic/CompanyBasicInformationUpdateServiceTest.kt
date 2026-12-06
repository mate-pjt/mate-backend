package kr.co.mate.mate_api.application.service.companyprofile.basic

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationCommand
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdateOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfilePrimaryIndustryReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyBasicInformationPersistenceCommand
import kr.co.mate.mate_api.application.service.companyregistration.CompanyAddressRegionResolver
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationAddress
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class CompanyBasicInformationUpdateServiceTest {
    @Test
    fun `EDIT 권한 뒤 정리한 값과 주소 지역을 저장하고 다시 읽은 정보를 돌려준다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingUpdatePort()
        val lookupAddresses = mutableListOf<String>()

        val result = service(authorization, port, lookupAddresses).update(command())

        assertThat(authorization.calls.map { it.permission }).containsOnly(CompanyPermission.COMPANY_INFORMATION_EDIT)
        val saved = port.commands.single()
        assertThat(saved.companyId).isEqualTo(COMPANY_ID)
        assertThat(saved.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(saved.edit.industryCodes).containsExactly("4989", "4991")
        assertThat(saved.edit.primaryIndustryCode).isEqualTo("4991")
        assertThat(saved.edit.address?.baseAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(saved.regionId).isEqualTo(REGION_ID)
        assertThat(saved.changedAt).isEqualTo(OffsetDateTime.now(CLOCK))
        assertThat(lookupAddresses).containsExactly("서울특별시 중구 세종대로 110")
        assertThat(result.companyId).isEqualTo(COMPANY_ID)
        assertThat(result.openingDate).isEqualTo(LocalDate.of(2009, 2, 15))
        assertThat(result.primaryIndustry?.code).isEqualTo("4991")
    }

    @Test
    fun `주소를 비우면 지역도 비우고 지역 조회를 하지 않는다`() {
        val port = RecordingUpdatePort()
        val lookupAddresses = mutableListOf<String>()

        service(RecordingCompanyAuthorization(COMPANY_ID), port, lookupAddresses).update(command(address = null))

        val saved = port.commands.single()
        assertThat(saved.edit.address).isNull()
        assertThat(saved.regionId).isNull()
        assertThat(lookupAddresses).isEmpty()
    }

    @Test
    fun `업종 0개·대표 누락·미래 개업일은 400이고 저장하지 않는다`() {
        val invalid =
            listOf(
                command(codes = emptyList()),
                command(codes = listOf("4989"), primary = "4991"),
                command(openingDate = LocalDate.of(2026, 12, 5)),
            )

        invalid.forEach { command ->
            val port = RecordingUpdatePort()
            val error = assertThrows<MateException> { service(RecordingCompanyAuthorization(COMPANY_ID), port).update(command) }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            assertThat(port.commands).isEmpty()
        }
    }

    @Test
    fun `인증 상태가 개업일 값을 허용하지 않으면 400이고 다시 읽지 않는다`() {
        mapOf(
            CompanyBasicInformationUpdateOutcome.OpeningDateRequired to "인증된 회사는 개업일을 비울 수 없습니다.",
            CompanyBasicInformationUpdateOutcome.OpeningDateNotAllowed to "인증 전 회사는 개업일을 저장할 수 없습니다. 사업자 인증 뒤 입력해 주세요.",
        ).forEach { (outcome, message) ->
            val reads = mutableListOf<Long>()
            val port = RecordingUpdatePort(outcome = outcome)

            val error =
                assertThrows<MateException> {
                    service(RecordingCompanyAuthorization(COMPANY_ID), port, reads = reads).update(command())
                }

            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            assertThat(error.message).isEqualTo(message)
            assertThat(reads).isEmpty()
        }
    }

    @Test
    fun `모르는 업종이 있으면 400이고 다시 읽지 않는다`() {
        val port = RecordingUpdatePort(outcome = CompanyBasicInformationUpdateOutcome.UnknownIndustryCode)
        val reads = mutableListOf<Long>()

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID), port, reads = reads).update(command())
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(reads).isEmpty()
    }

    @Test
    fun `다른 회사는 잘못된 입력보다 먼저 403이고 저장하지 않는다`() {
        val port = RecordingUpdatePort()

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID + 1), port).update(command(codes = emptyList()))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.commands).isEmpty()
    }

    @Test
    fun `잠그기 전과 잠근 뒤에 권한을 확인한다`() {
        val events = mutableListOf<String>()
        val authorization =
            object : CompanyAuthorizationUseCase by RecordingCompanyAuthorization(COMPANY_ID) {
                override fun requirePermission(
                    accountId: Long,
                    companyId: Long,
                    permission: CompanyPermission,
                ): CompanyAuthorizationContext {
                    events += "permission"
                    return CompanyAuthorizationContext(1L, accountId, companyId)
                }
            }
        val locks =
            CompanyMutationLockPort { companyId ->
                events += "lock:$companyId"
                true
            }

        service(authorization, RecordingUpdatePort(), locks = locks).update(command())

        assertThat(events).containsExactly("permission", "lock:$COMPANY_ID", "permission")
    }

    @Test
    fun `잠글 회사가 없으면 첫 권한 확인 뒤 저장 없이 404다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingUpdatePort()

        val error =
            assertThrows<MateException> {
                service(authorization, port, locks = { false }).update(command())
            }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(authorization.calls).hasSize(1)
        assertThat(port.commands).isEmpty()
    }

    @Test
    fun `권한 없는 사용자는 회사 행을 잠그지 못하고 403이다`() {
        val locked = mutableListOf<Long>()
        val locks =
            CompanyMutationLockPort { companyId ->
                locked += companyId
                true
            }

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID + 1), RecordingUpdatePort(), locks = locks).update(command())
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(locked).isEmpty()
    }

    @Test
    fun `권한 확인 뒤 회사가 없으면 404다`() {
        val port = RecordingUpdatePort(outcome = CompanyBasicInformationUpdateOutcome.CompanyNotFound)

        val error = assertThrows<MateException> { service(RecordingCompanyAuthorization(COMPANY_ID), port).update(command()) }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
    }

    private fun service(
        authorization: CompanyAuthorizationUseCase,
        port: RecordingUpdatePort,
        lookupAddresses: MutableList<String> = mutableListOf(),
        reads: MutableList<Long> = mutableListOf(),
        locks: CompanyMutationLockPort = CompanyMutationLockPort { true },
    ) = CompanyBasicInformationUpdateService(
        authorization = authorization,
        companyLocks = locks,
        updatePort = port,
        readPort =
            CompanyBasicProfileReadPort { companyId ->
                reads += companyId
                STORED
            },
        viewUrls = { _, _ -> null },
        regionResolver =
            CompanyAddressRegionResolver(
                { address, _ ->
                    lookupAddresses += address
                    listOf(CompanyAddressRegionCandidate(REGION_ID, 2, "서울특별시 중구"))
                },
                CLOCK,
            ),
        clock = CLOCK,
    )

    private fun command(
        codes: List<String> = listOf(" 4989", "4991 "),
        primary: String = "4991",
        address: CompanyBasicInformationAddress? = CompanyBasicInformationAddress("04524", " 서울특별시 중구 세종대로 110 ", null),
        openingDate: LocalDate? = LocalDate.of(2009, 2, 15),
    ) = UpdateCompanyBasicInformationCommand(ACCOUNT_ID, COMPANY_ID, codes, primary, address, openingDate)

    private class RecordingUpdatePort(
        private val outcome: CompanyBasicInformationUpdateOutcome = CompanyBasicInformationUpdateOutcome.Updated,
    ) : CompanyBasicInformationUpdatePort {
        val commands = mutableListOf<UpdateCompanyBasicInformationPersistenceCommand>()

        override fun update(command: UpdateCompanyBasicInformationPersistenceCommand): CompanyBasicInformationUpdateOutcome {
            commands += command
            return outcome
        }
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        const val REGION_ID = 11L
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneId.of("Asia/Seoul"))
        val STORED =
            CompanyBasicProfileReadModel(
                companyId = COMPANY_ID,
                companyName = "메이트건설",
                businessNumber = "1234567890",
                representativeName = "김대표",
                verificationStatus = CompanyVerificationStatus.VERIFIED,
                zipCode = "04524",
                baseAddress = "서울특별시 중구 세종대로 110",
                detailAddress = null,
                telephoneNumber = null,
                establishedYear = null,
                openingDate = LocalDate.of(2009, 2, 15),
                profilePhotoKey = null,
                primaryIndustry = CompanyBasicProfilePrimaryIndustryReadModel("4991", "금속창호ㆍ지붕건축물조립공사업"),
                primaryIndustries =
                    listOf(
                        CompanyBasicProfilePrimaryIndustryReadModel("4989", "지반조성ㆍ포장공사업"),
                        CompanyBasicProfilePrimaryIndustryReadModel("4991", "금속창호ㆍ지붕건축물조립공사업"),
                    ),
                updatedAt = OffsetDateTime.parse("2026-12-04T12:00:00+09:00"),
            )
    }
}
