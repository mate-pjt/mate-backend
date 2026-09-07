package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.GetMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailSettingResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailSettingPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.SaveMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 계정 자격을 확인하고 수신 선택의 조회·변경을 짧은 transaction으로 조정한다. */
@Service
@Transactional(readOnly = true)
class MatchedBidEmailSettingService(
    private val accounts: AccountPort,
    private val settings: MatchedBidEmailSettingPort,
    private val clock: Clock,
) : GetMatchedBidEmailSettingUseCase,
    ChangeMatchedBidEmailSettingUseCase {
    override fun get(accountId: Long): MatchedBidEmailSettingResult {
        requireActive(accounts.findById(accountId))
        return MatchedBidEmailSettingResult(settings.findByAccountId(accountId)?.enabled ?: false)
    }

    @Transactional
    override fun change(command: ChangeMatchedBidEmailSettingCommand): MatchedBidEmailSettingResult {
        // 수신처 전환·인증 완료·발송 시작과 같은 계정 잠금을 먼저 얻어 설정 확인 순서를 맞춘다.
        requireActive(accounts.findByIdForUpdate(command.accountId))
        val current = settings.findByAccountId(command.accountId)?.enabled ?: false
        if (current == command.enabled) return MatchedBidEmailSettingResult(current)

        // 실제 선택이 달라졌을 때만 변경 시각을 읽어 저장한다.
        settings.save(SaveMatchedBidEmailSettingCommand(command.accountId, command.enabled, OffsetDateTime.now(clock)))
        return MatchedBidEmailSettingResult(command.enabled)
    }

    /** 조회가 반환하지 않은 계정은 없음으로, 반환된 비활성·삭제 계정은 사용 불가로 거부한다. */
    private fun requireActive(account: AccountRecord?) {
        val found = account ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (found.status != AccountStatus.ACTIVE || found.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }
}
