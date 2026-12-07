package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginUseCase
import kr.co.mate.mate_api.application.port.input.adminauth.AdminPasswordChangeOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminLoginCredential
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminPasswordHasherPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminLoginAttemptPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminPasswordKind
import kr.co.mate.mate_api.domain.adminauth.AdminLoginResult
import kr.co.mate.mate_api.domain.adminauth.AdminPasswordPolicy
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Locale

/**
 * 관리자 비밀번호를 확인해 세션을 발급한다.
 *
 * 한 거래 안에서 IP 제한 확인 → 비밀번호 행 잠금 → 비교 → 실패 횟수·시도 기록 → 세션 발급 순서로 한다.
 * 잠금 순서는 "비밀번호 행 FOR UPDATE → 계정 행 FOR SHARE(세션 발급)"이다. 사용 중지는 비밀번호 행을 잡지 않아 순환하지 않는다.
 */
@Service
class AdminLoginService(
    private val credentials: AdminCredentialPort,
    private val attempts: AdminLoginAttemptPort,
    private val passwords: AdminPasswordHasherPort,
    private val accounts: AdminAccountPort,
    private val sessions: AdminSessionUseCase,
    private val sessionStore: AdminSessionPort,
    private val properties: AdminAuthProperties,
    private val clock: Clock,
) : AdminLoginUseCase {
    @Transactional
    override fun login(
        loginId: String,
        password: String,
        clientIp: String,
    ): AdminLoginOutcome {
        val now = OffsetDateTime.now(clock)
        rateLimited(clientIp, now)?.let { return it }
        val found = verify(loginId, password, clientIp, now) ?: return AdminLoginOutcome.Failed
        val credential = found.credential
        if (credential.kind == AdminPasswordKind.TEMPORARY) {
            return temporaryOutcome(found, clientIp, now)
        }
        return issue(found, clientIp, now)
    }

    @Transactional
    override fun completeInitialPassword(
        loginId: String,
        temporaryPassword: String,
        newPassword: String,
        clientIp: String,
    ): AdminLoginOutcome {
        val now = OffsetDateTime.now(clock)
        rateLimited(clientIp, now)?.let { return it }
        val found = verify(loginId, temporaryPassword, clientIp, now) ?: return AdminLoginOutcome.Failed
        if (found.credential.kind != AdminPasswordKind.TEMPORARY) {
            // 영구 비밀번호는 이 경로로 바꿀 수 없다. 로그인 실패와 같은 답을 준다.
            return record(found.account.id, clientIp, AdminLoginResult.FAILED, now, AdminLoginOutcome.Failed)
        }
        if (found.credential.isTemporaryExpired(now)) {
            return record(found.account.id, clientIp, AdminLoginResult.TEMPORARY_EXPIRED, now, AdminLoginOutcome.TemporaryExpired)
        }
        AdminPasswordPolicy.violation(newPassword, found.account.email, temporaryPassword)?.let {
            return AdminLoginOutcome.PolicyViolation(it)
        }
        val newHash = passwords.hash(newPassword)
        // 세션 발급이 계정 행을 공유 잠금으로 다시 읽어 사용 중인지 확인한다. 그사이 사용 중지됐으면 비밀번호와 이력을 남기지 않는다.
        val session =
            sessions.issue(found.account.email)
                ?: return record(found.account.id, clientIp, AdminLoginResult.FAILED, now, AdminLoginOutcome.Failed)
        credentials.savePermanent(found.account.id, newHash, now)
        accounts.appendEvent(found.account, AdminAccountAction.PASSWORD_CHANGED, "admin-account:${found.account.id}", now)
        return record(found.account.id, clientIp, AdminLoginResult.SUCCEEDED, now, AdminLoginOutcome.Succeeded(session, found.account))
    }

    /**
     * 잠금 순서: 비밀번호 행 FOR UPDATE → 이력(계정 행 참조 잠금) → 세션 끝내기 → 새 세션(계정 공유 잠금).
     * 이력을 세션보다 먼저 써야 같은 계정을 사용 중지하는 거래(계정 잠금 → 세션)와 반대 순서로 기다리지 않는다.
     */
    @Transactional
    override fun changePassword(
        loginId: String,
        currentPassword: String,
        newPassword: String,
    ): AdminPasswordChangeOutcome {
        val now = OffsetDateTime.now(clock)
        val found = credentials.findByLoginIdForUpdate(loginId) ?: throw MateException(GlobalErrorCode.UNAUTHORIZED)
        val account = found.account
        // 사용 중지된 계정은 실패 횟수도 세지 않고 바로 거절한다(세션 발급 단계까지 가지 않게).
        if (account.status != AdminAccountStatus.ACTIVE) throw MateException(GlobalErrorCode.UNAUTHORIZED)
        val credential = found.credential
        credential.lockedUntil?.takeIf { credential.isLocked(now) }?.let {
            return AdminPasswordChangeOutcome.Locked(Duration.between(now, it).seconds.coerceAtLeast(1))
        }
        if (!passwords.matches(currentPassword, credential.passwordHash)) {
            val next = credential.afterFailure(now, properties.maxFailedAttempts, properties.lockDuration)
            credentials.updateFailures(account.id, next.failedAttemptCount, next.lockedUntil, now)
            log.info("관리자 비밀번호 변경 실패 reason=CURRENT_PASSWORD_MISMATCH adminAccountId={}", account.id)
            return AdminPasswordChangeOutcome.CurrentPasswordMismatch
        }
        if (credential.hasFailures) credentials.updateFailures(account.id, 0, null, now)
        AdminPasswordPolicy.violation(newPassword, account.email, currentPassword)?.let {
            return AdminPasswordChangeOutcome.PolicyViolation(it)
        }
        credentials.savePermanent(account.id, passwords.hash(newPassword), now)
        accounts.appendEvent(account, AdminAccountAction.PASSWORD_CHANGED, "admin-account:${account.id}", now)
        // 비밀번호를 바꾸는 흔한 이유가 "누가 알았을지 모른다"이므로 다른 기기의 세션도 모두 끝낸다.
        sessionStore.revokeAllForAccount(account.id, now)
        val session = sessions.issue(account.email) ?: throw MateException(GlobalErrorCode.UNAUTHORIZED)
        log.info("관리자 비밀번호 변경 adminAccountId={}", account.id)
        return AdminPasswordChangeOutcome.Changed(session)
    }

    /** 같은 IP의 최근 실패가 한도에 닿았으면 막고, 가장 이른 실패가 기간 밖으로 나갈 때까지의 초를 알려 준다. */
    private fun rateLimited(
        clientIp: String,
        now: OffsetDateTime,
    ): AdminLoginOutcome.RateLimited? {
        val failures = attempts.recentFailures(clientIp, now.minus(properties.ipFailureWindow))
        if (failures.count < properties.ipFailureLimit) return null
        val oldest = failures.oldestAt ?: now
        val retryAfter = Duration.between(now, oldest.plus(properties.ipFailureWindow)).seconds.coerceAtLeast(1)
        return record(null, clientIp, AdminLoginResult.RATE_LIMITED, now, AdminLoginOutcome.RateLimited(retryAfter))
    }

    /**
     * 비밀번호가 맞고 계정이 사용 중일 때만 계정과 비밀번호를 돌려준다. 실패는 모두 기록하고 null이다.
     * 비교할 해시가 없거나 잠긴 계정도 가짜 해시로 한 번 비교해, 응답 시간으로 계정 존재·잠금을 알 수 없게 한다.
     */
    private fun verify(
        loginId: String,
        password: String,
        clientIp: String,
        now: OffsetDateTime,
    ): AdminLoginCredential? {
        val found = credentials.findByLoginIdForUpdate(loginId.trim().lowercase(Locale.ROOT))
        if (found == null) {
            passwords.matchesNothing(password)
            return record(null, clientIp, AdminLoginResult.FAILED, now, null)
        }
        val accountId = found.account.id
        val credential = found.credential
        if (credential.isLocked(now)) {
            passwords.matchesNothing(password)
            return record(accountId, clientIp, AdminLoginResult.LOCKED, now, null)
        }
        if (!passwords.matches(password, credential.passwordHash)) {
            val next = credential.afterFailure(now, properties.maxFailedAttempts, properties.lockDuration)
            credentials.updateFailures(accountId, next.failedAttemptCount, next.lockedUntil, now)
            return record(accountId, clientIp, AdminLoginResult.FAILED, now, null)
        }
        if (credential.hasFailures) credentials.updateFailures(accountId, 0, null, now)
        if (found.account.status != AdminAccountStatus.ACTIVE) {
            return record(accountId, clientIp, AdminLoginResult.FAILED, now, null)
        }
        return found
    }

    private fun temporaryOutcome(
        found: AdminLoginCredential,
        clientIp: String,
        now: OffsetDateTime,
    ): AdminLoginOutcome =
        if (found.credential.isTemporaryExpired(now)) {
            record(found.account.id, clientIp, AdminLoginResult.TEMPORARY_EXPIRED, now, AdminLoginOutcome.TemporaryExpired)
        } else {
            record(found.account.id, clientIp, AdminLoginResult.PASSWORD_CHANGE_REQUIRED, now, AdminLoginOutcome.PasswordChangeRequired)
        }

    /** 계정을 공유 잠금으로 다시 읽어 세션을 저장한다. 그사이 사용 중지됐으면 실패다. */
    private fun issue(
        found: AdminLoginCredential,
        clientIp: String,
        now: OffsetDateTime,
    ): AdminLoginOutcome {
        val session =
            sessions.issue(found.account.email)
                ?: return record(found.account.id, clientIp, AdminLoginResult.FAILED, now, AdminLoginOutcome.Failed)
        return record(found.account.id, clientIp, AdminLoginResult.SUCCEEDED, now, AdminLoginOutcome.Succeeded(session, found.account))
    }

    /** 시도 기록을 남기고 서버 로그에는 결과와 계정 ID만 쓴다. 입력한 아이디·비밀번호는 어디에도 쓰지 않는다. */
    private fun <T> record(
        adminAccountId: Long?,
        clientIp: String,
        result: AdminLoginResult,
        now: OffsetDateTime,
        outcome: T,
    ): T {
        attempts.record(adminAccountId, clientIp, result, now)
        log.info("관리자 로그인 시도 result={} adminAccountId={}", result, adminAccountId)
        return outcome
    }

    private companion object {
        private val log = LoggerFactory.getLogger(AdminLoginService::class.java)
    }
}
