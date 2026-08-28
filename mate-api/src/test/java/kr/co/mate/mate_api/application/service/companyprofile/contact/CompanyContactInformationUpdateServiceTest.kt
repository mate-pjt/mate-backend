package kr.co.mate.mate_api.application.service.companyprofile.contact

import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyContactInformationStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyContactInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyContactInformationPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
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
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyContactInformationUpdateServiceTest {
    @Test
    fun `EDIT 권한 뒤 전화번호를 trim하고 injected 시각으로 저장한다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val port = RecordingUpdatePort()
        val result = service(authorization, port).update(command(" 02-1234-5678 "))

        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_EDIT)
        val stored = port.commands.single()
        assertThat(stored.companyId).isEqualTo(COMPANY_ID)
        assertThat(stored.telephoneNumber).isEqualTo("02-1234-5678")
        assertThat(stored.changedAt).isEqualTo(CHANGED_AT)
        assertThat(result.telephoneNumber).isEqualTo("02-1234-5678")
        assertThat(result.updatedAt).isEqualTo(CHANGED_AT)
        assertThat(result.toString()).contains("[REDACTED]").doesNotContain("02-1234-5678")
    }

    @Test
    fun `null과 공백은 비우기로 정규화한다`() {
        listOf<String?>(null, "   \t ").forEach { rawValue ->
            val port = RecordingUpdatePort()
            service(RecordingCompanyAuthorization(COMPANY_ID), port).update(command(rawValue))
            assertThat(port.commands.single().telephoneNumber).isNull()
        }
    }

    @Test
    fun `trim 뒤 30자는 허용하고 31자는 400이며 저장하지 않는다`() {
        val acceptedPort = RecordingUpdatePort()
        service(RecordingCompanyAuthorization(COMPANY_ID), acceptedPort).update(command(" ${"1".repeat(30)} "))
        assertThat(acceptedPort.commands.single().telephoneNumber).hasSize(30)

        val rejectedPort = RecordingUpdatePort()
        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID), rejectedPort).update(command("1".repeat(31)))
            }
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(error.message).doesNotContain("1".repeat(31))
        assertThat(rejectedPort.commands).isEmpty()
    }

    @Test
    fun `cross-company는 잘못된 전화번호보다 먼저 forbidden이고 저장하지 않는다`() {
        val port = RecordingUpdatePort()
        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID + 1), port).update(command("1".repeat(31)))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.commands).isEmpty()
    }

    @Test
    fun `권한 확인 뒤 active 회사가 없으면 기존 company not found다`() {
        val port = RecordingUpdatePort(result = null)

        val error =
            assertThrows<MateException> {
                service(RecordingCompanyAuthorization(COMPANY_ID), port).update(command(null))
            }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(port.commands).hasSize(1)
    }

    private fun service(
        authorization: RecordingCompanyAuthorization,
        port: RecordingUpdatePort,
    ) = CompanyContactInformationUpdateService(authorization, port, CLOCK)

    private fun command(rawValue: String?) = UpdateCompanyContactInformationCommand(ACCOUNT_ID, COMPANY_ID, rawValue)

    private class RecordingUpdatePort(
        private val result: CompanyContactInformationStoredValue? = CompanyContactInformationStoredValue("02-1234-5678", CHANGED_AT),
    ) : CompanyContactInformationUpdatePort {
        val commands = mutableListOf<UpdateCompanyContactInformationPersistenceCommand>()

        override fun update(command: UpdateCompanyContactInformationPersistenceCommand): CompanyContactInformationStoredValue? {
            commands += command
            return result?.copy(telephoneNumber = command.telephoneNumber, updatedAt = command.changedAt)
        }
    }

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        val CHANGED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-28T02:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-28T02:00:00Z"), ZoneOffset.UTC)
    }
}
