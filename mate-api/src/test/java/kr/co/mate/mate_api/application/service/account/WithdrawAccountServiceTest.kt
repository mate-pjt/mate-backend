package kr.co.mate.mate_api.application.service.account

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountWithdrawalPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Clock
import java.util.UUID

class WithdrawAccountServiceTest {
    @Test
    fun `미소속 계정의 로그인 콜백이 매번 겹치면 탈퇴를 모두 되돌리고 일반 충돌을 안내한다`() {
        val owner = AccountPrincipal(42L, UUID.randomUUID())
        val accounts: AccountPort = mock()
        val withdrawal: AccountWithdrawalPort = mock()
        val memberships: CompanyMembershipPort = mock()
        val manager: PlatformTransactionManager = mock()
        val attempts = mutableListOf<SimpleTransactionStatus>()
        `when`(manager.getTransaction(any())).thenAnswer { SimpleTransactionStatus().also(attempts::add) }
        `when`(accounts.lockActiveAccount(owner.accountId)).thenReturn(true)
        `when`(withdrawal.hasLoginAttempts(owner.accountId)).thenReturn(true)
        val service =
            WithdrawAccountService(
                accounts,
                mock(),
                memberships,
                mock(),
                mock(),
                mock(),
                mock(),
                withdrawal,
                mock(),
                mock(),
                Clock.systemUTC(),
                manager,
            )

        val error = assertThrows<MateException> { service.withdraw(owner) }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(attempts).hasSize(3).allSatisfy { assertThat(it.isRollbackOnly).isTrue() }
        verifyNoInteractions(memberships)
    }
}
