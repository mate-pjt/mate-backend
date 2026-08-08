package kr.co.mate.mate_api.domain.account.entity

import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.OffsetDateTime

class AccountTest {
    @Test
    @DisplayName("Account는 회사 없이 nullable 프로필과 ACTIVE 기본 상태로 생성된다")
    fun create_defaultValues_createsActiveAccountWithoutCompany() {
        val account =
            Account(
                email = Email.of("user@example.com"),
                passwordHash = "encoded-hash",
            )

        assertThat(account.email).isEqualTo(Email.of("user@example.com"))
        assertThat(account.name).isNull()
        assertThat(account.mobilePhone).isNull()
        assertThat(account.profileImageUrl).isNull()
        assertThat(account.emailVerifiedAt).isNull()
        assertThat(account.twoFactorEnabled).isFalse()
        assertThat(account.status).isEqualTo(AccountStatus.ACTIVE)
    }

    @Test
    @DisplayName("Account는 명시한 선택 프로필과 상태를 보존한다")
    fun create_explicitValues_preservesValues() {
        val verifiedAt = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
        val account =
            account(
                name = "  홍길동  ",
                mobilePhone = PhoneNumber.of("010-1234-5678"),
                profileImageUrl = "  https://example.com/profile.png  ",
                emailVerifiedAt = verifiedAt,
                twoFactorEnabled = true,
                status = AccountStatus.SUSPENDED,
            )

        assertThat(account.name).isEqualTo("홍길동")
        assertThat(account.mobilePhone?.value).isEqualTo("01012345678")
        assertThat(account.profileImageUrl).isEqualTo("https://example.com/profile.png")
        assertThat(account.emailVerifiedAt).isEqualTo(verifiedAt)
        assertThat(account.twoFactorEnabled).isTrue()
        assertThat(account.status).isEqualTo(AccountStatus.SUSPENDED)
    }

    @Test
    @DisplayName("passwordHash는 앞뒤 공백을 변경하지 않는다")
    fun create_passwordHashWithOuterSpaces_preservesOriginalValue() {
        val account = account(passwordHash = "  encoded-hash  ")

        assertThat(account.passwordHash).isEqualTo("  encoded-hash  ")
    }

    @Test
    @DisplayName("passwordHash는 blank이거나 255자를 초과하면 거부한다")
    fun create_invalidPasswordHash_throwsInvalidInput() {
        listOf("   ", "a".repeat(256)).forEach { invalidPasswordHash ->
            assertThatThrownBy { account(passwordHash = invalidPasswordHash) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    @Test
    @DisplayName("name과 profileImageUrl은 trim 결과가 1자 이상이고 최대 길이 이하여야 한다")
    fun create_invalidOptionalStrings_throwsInvalidInput() {
        val invalidActions =
            listOf<() -> Unit>(
                { account(name = "   ") },
                { account(name = "a".repeat(21)) },
                { account(profileImageUrl = "   ") },
                { account(profileImageUrl = "a".repeat(256)) },
            )

        invalidActions.forEach { action ->
            assertThatThrownBy(action)
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    @Test
    @DisplayName("AccountStatus 상태 전이 행렬을 모두 검증한다")
    fun canTransitionTo_allStatusPairs_matchesPolicyMatrix() {
        val allowed =
            setOf(
                AccountStatus.ACTIVE to AccountStatus.SUSPENDED,
                AccountStatus.ACTIVE to AccountStatus.WITHDRAWN,
                AccountStatus.SUSPENDED to AccountStatus.ACTIVE,
                AccountStatus.SUSPENDED to AccountStatus.WITHDRAWN,
            )

        AccountStatus.entries.forEach { current ->
            AccountStatus.entries.forEach { next ->
                assertThat(current.canTransitionTo(next))
                    .describedAs("current=%s, next=%s", current, next)
                    .isEqualTo(current to next in allowed)
            }
        }
    }

    @Test
    @DisplayName("허용된 상태 전이는 Account 상태를 변경한다")
    fun changeStatus_allowedTransitions_changesStatus() {
        val transitions =
            listOf(
                AccountStatus.ACTIVE to AccountStatus.SUSPENDED,
                AccountStatus.ACTIVE to AccountStatus.WITHDRAWN,
                AccountStatus.SUSPENDED to AccountStatus.ACTIVE,
                AccountStatus.SUSPENDED to AccountStatus.WITHDRAWN,
            )

        transitions.forEach { (current, next) ->
            val account = account(status = current)

            account.changeStatus(next)

            assertThat(account.status).isEqualTo(next)
        }
    }

    @Test
    @DisplayName("금지된 상태 전이는 AC001로 거부하고 기존 상태를 유지한다")
    fun changeStatus_forbiddenTransitions_throwsConflictAndPreservesStatus() {
        val forbidden =
            AccountStatus.entries.flatMap { current ->
                AccountStatus.entries
                    .filterNot { current.canTransitionTo(it) }
                    .map { next -> current to next }
            }

        forbidden.forEach { (current, next) ->
            val account = account(status = current)

            assertThatThrownBy { account.changeStatus(next) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(AccountErrorCode.INVALID_STATUS_TRANSITION)
                }
            assertThat(account.status).isEqualTo(current)
        }
    }

    @Test
    @DisplayName("AC001은 계정 상태 충돌 계약을 제공한다")
    fun invalidStatusTransition_hasExpectedContract() {
        val errorCode = AccountErrorCode.INVALID_STATUS_TRANSITION

        assertThat(errorCode.httpStatus).isEqualTo(HttpStatus.CONFLICT)
        assertThat(errorCode.code).isEqualTo("AC001")
        assertThat(errorCode.message).isEqualTo("허용되지 않는 계정 상태 변경입니다.")
    }

    private fun account(
        passwordHash: String = "encoded-hash",
        name: String? = null,
        mobilePhone: PhoneNumber? = null,
        profileImageUrl: String? = null,
        emailVerifiedAt: OffsetDateTime? = null,
        twoFactorEnabled: Boolean = false,
        status: AccountStatus = AccountStatus.ACTIVE,
    ): Account =
        Account(
            email = Email.of("user@example.com"),
            passwordHash = passwordHash,
            name = name,
            mobilePhone = mobilePhone,
            profileImageUrl = profileImageUrl,
            emailVerifiedAt = emailVerifiedAt,
            twoFactorEnabled = twoFactorEnabled,
            status = status,
        )
}
