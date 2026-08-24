package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionCommand
import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyPositionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyPositionServicesTest {
    private lateinit var transactions: CompanyMembershipTransactionPort
    private lateinit var positions: CompanyPositionPort
    private lateinit var authorization: CompanyAuthorizationUseCase
    private lateinit var queryService: CompanyPositionQueryService
    private lateinit var commandService: CompanyPositionCommandService

    @BeforeEach
    fun setUp() {
        transactions = mock(CompanyMembershipTransactionPort::class.java)
        positions = mock(CompanyPositionPort::class.java)
        authorization = mock(CompanyAuthorizationUseCase::class.java)
        queryService = CompanyPositionQueryService(positions, authorization)
        commandService = CompanyPositionCommandService(transactions, positions, authorization, CLOCK)
        `when`(transactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(
            authorization.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_MEMBER_LIST_VIEW),
        ).thenReturn(CompanyAuthorizationContext(11L, ACCOUNT_ID, COMPANY_ID))
        `when`(
            authorization.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_POSITION_MANAGE),
        ).thenReturn(CompanyAuthorizationContext(11L, ACCOUNT_ID, COMPANY_ID))
    }

    @Test
    fun `목록은 active company와 목록 leaf를 확인한 뒤 position만 반환한다`() {
        `when`(positions.existsActiveCompany(COMPANY_ID)).thenReturn(true)
        `when`(positions.findAllActive(COMPANY_ID)).thenReturn(listOf(representative(), custom()))

        val result = queryService.get(GetCompanyPositionsQuery(ACCOUNT_ID, COMPANY_ID))

        assertThat(result.map { it.id }).containsExactly(REPRESENTATIVE_ID, POSITION_ID)
        verify(authorization).requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
    }

    @Test
    fun `목록은 deleted company를 CO001로 축약하고 authorization을 호출하지 않는다`() {
        `when`(positions.existsActiveCompany(COMPANY_ID)).thenReturn(false)

        assertError(CompanyErrorCode.COMPANY_NOT_FOUND) {
            queryService.get(GetCompanyPositionsQuery(ACCOUNT_ID, COMPANY_ID))
        }
        verifyNoInteractions(authorization)
    }

    @Test
    fun `생성은 company lock 후 current manage leaf를 확인하고 정규화한 custom을 저장한다`() {
        `when`(positions.insertCustom(COMPANY_ID, "매니저", NOW)).thenReturn(custom(name = "매니저"))

        val result = commandService.create(CreateCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, "  매니저  "))

        assertThat(result.name).isEqualTo("매니저")
        val order = inOrder(transactions, authorization, positions)
        order.verify(transactions).lockCompany(COMPANY_ID)
        order.verify(authorization).requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_POSITION_MANAGE)
        order.verify(positions).insertCustom(COMPANY_ID, "매니저", NOW)
    }

    @Test
    fun `생성 duplicate는 CP002이고 다른 persistence 오류와 섞지 않는다`() {
        `when`(positions.insertCustom(COMPANY_ID, "사원", NOW))
            .thenThrow(ActiveCompanyPositionNameConflictException(IllegalStateException()))

        assertError(CompanyPositionErrorCode.ACTIVE_POSITION_NAME_CONFLICT) {
            commandService.create(CreateCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, "사원"))
        }
    }

    @Test
    fun `회사 lock 실패와 manage leaf 거부는 position write 전에 끝난다`() {
        `when`(transactions.lockCompany(COMPANY_ID)).thenReturn(false)
        assertError(CompanyErrorCode.COMPANY_NOT_FOUND) {
            commandService.create(CreateCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, "사원"))
        }
        verifyNoInteractions(authorization)
        verify(positions, never()).insertCustom(COMPANY_ID, "사원", NOW)
    }

    @Test
    fun `company lock 뒤 current manage leaf가 회수됐으면 position write를 시작하지 않는다`() {
        `when`(
            authorization.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_POSITION_MANAGE),
        ).thenThrow(MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN))

        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            commandService.create(CreateCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, "사원"))
        }

        val order = inOrder(transactions, authorization)
        order.verify(transactions).lockCompany(COMPANY_ID)
        order.verify(authorization).requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_POSITION_MANAGE)
        verify(positions, never()).insertCustom(COMPANY_ID, "사원", NOW)
    }

    @Test
    fun `rename same normalized name은 scope system version authorization 뒤 write 없는 no-op이다`() {
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(custom())

        val result =
            commandService.rename(
                RenameCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, POSITION_ID, " 사원 ", VERSION),
            )

        assertThat(result.version).isEqualTo(VERSION)
        verify(authorization).requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_POSITION_MANAGE)
        verify(positions, never()).renameCustom(COMPANY_ID, POSITION_ID, VERSION, "사원", NOW)
    }

    @Test
    fun `rename은 system stale cross-company를 구분하고 정상 변경은 version을 올린다`() {
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(null, representative(), custom(), custom())

        assertError(CompanyPositionErrorCode.POSITION_NOT_FOUND) { rename(VERSION, "매니저") }
        assertError(CompanyPositionErrorCode.SYSTEM_POSITION_IMMUTABLE) { rename(VERSION, "매니저") }
        assertError(CompanyPositionErrorCode.STALE_POSITION_VERSION) { rename(VERSION + 1L, "매니저") }

        `when`(positions.renameCustom(COMPANY_ID, POSITION_ID, VERSION, "매니저", NOW)).thenReturn(true)
        val changed = rename(VERSION, "매니저")
        assertThat(changed).extracting("name", "version", "updatedAt").containsExactly("매니저", VERSION + 1L, NOW)
    }

    @Test
    fun `delete는 active reference를 막고 custom을 soft delete하며 새 version을 반환한다`() {
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(custom(), custom())
        `when`(positions.countActiveMembershipReferences(COMPANY_ID, POSITION_ID)).thenReturn(1, 0)

        assertError(CompanyPositionErrorCode.POSITION_IN_USE) { delete() }

        `when`(positions.softDeleteCustom(COMPANY_ID, POSITION_ID, VERSION, NOW)).thenReturn(true)
        val deleted = delete()
        assertThat(deleted).extracting("positionId", "version", "deletedAt").containsExactly(POSITION_ID, VERSION + 1L, NOW)
    }

    @Test
    fun `delete system과 stale은 write하지 않는다`() {
        `when`(positions.findActiveById(COMPANY_ID, POSITION_ID)).thenReturn(representative(), custom())

        assertError(CompanyPositionErrorCode.SYSTEM_POSITION_IMMUTABLE) { delete() }
        assertError(CompanyPositionErrorCode.STALE_POSITION_VERSION) {
            commandService.delete(DeleteCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, POSITION_ID, VERSION + 1L))
        }
        verify(positions, never()).softDeleteCustom(COMPANY_ID, POSITION_ID, VERSION, NOW)
    }

    private fun rename(
        expectedVersion: Long,
        name: String,
    ) = commandService.rename(
        RenameCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, POSITION_ID, name, expectedVersion),
    )

    private fun delete() = commandService.delete(DeleteCompanyPositionCommand(ACCOUNT_ID, COMPANY_ID, POSITION_ID, VERSION))

    private fun custom(
        id: Long = POSITION_ID,
        name: String = "사원",
    ) = CompanyPositionRecord(id, COMPANY_ID, CompanyPositionType.CUSTOM, name, VERSION, NOW.minusDays(1), NOW.minusDays(1), null)

    private fun representative() =
        CompanyPositionRecord(
            REPRESENTATIVE_ID,
            COMPANY_ID,
            CompanyPositionType.REPRESENTATIVE,
            "대표자",
            VERSION,
            NOW.minusDays(1),
            NOW.minusDays(1),
            null,
        )

    private fun assertError(
        code: Any,
        action: () -> Unit,
    ) {
        val exception = assertThrows<MateException> { action() }
        assertThat(exception.errorCode).isEqualTo(code)
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        const val POSITION_ID = 8L
        const val REPRESENTATIVE_ID = 7L
        const val VERSION = 3L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-25T12:00:00Z")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-25T12:00:00Z"), ZoneOffset.UTC)
    }
}
