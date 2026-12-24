package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.application.service.auth.oauth.GoogleOAuthLoginTransactionService
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSignupProfile
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.auth.http.frontend-origin=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://mate.example",
        "mate.auth.http.allowed-frontend-origins[1]=https://local.mate.example:3000",
    ],
)
class SocialSignupAttemptIntegrationTest {
    @Autowired private lateinit var callback: GoogleOAuthLoginTransactionService

    @Autowired private lateinit var current: GetCurrentSocialSignupUseCase

    @Autowired private lateinit var completion: CompleteSocialSignupUseCase

    @Autowired private lateinit var transactions: SocialSignupTransactionService

    @Autowired private lateinit var sessionSecrets: AuthenticationSecretPort

    @Autowired private lateinit var authorizations: OAuthAuthorizationTransactionPort

    @Autowired private lateinit var secrets: OAuthSecretPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @MockitoBean private lateinit var accessTokens: AccessTokenIssuerPort

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts CASCADE")
        jdbc.execute("TRUNCATE TABLE oauth_authorization_transactions, social_signup_transactions")
        `when`(accessTokens.issue(anyAccess())).thenReturn(IssuedAccessToken("signed.access.jwt", OffsetDateTime.now().plusMinutes(30)))
    }

    @Test
    @Transactional
    @DisplayName("가입 시도는 현재 필수 약관의 버전과 같은 행에 있는 평문만 보여 준다")
    fun getCurrent_returnsTextForCurrentVersion() {
        val attempt = authenticate("terms@example.com", LOCAL)
        jdbc.update(
            """
            INSERT INTO agreement_terms (code, version, title, required, is_current, published_at, created_at, content)
            VALUES ('TERMS_OF_SERVICE', 'old', '이전 버전', true, false, now(), now(), '이전 문구')
            """.trimIndent(),
        )
        val content = "테스트 첫 줄\n테스트 둘째 줄"
        jdbc.update("UPDATE agreement_terms SET content = ? WHERE code = 'TERMS_OF_SERVICE' AND is_current", content)
        jdbc.update("UPDATE agreement_terms SET content = NULL WHERE code = 'PRIVACY_POLICY' AND is_current")

        val terms = current.getCurrent(attempt).requiredAgreements.associateBy { it.code }

        assertThat(terms.getValue(AgreementCode.TERMS_OF_SERVICE).content).isEqualTo(content)
        assertThat(terms.getValue(AgreementCode.PRIVACY_POLICY).content).isNull()
    }

    @Test
    fun `two frontend signups keep their original identity and consume independently`() {
        val a = authenticate("a@example.com", LOCAL)
        val b = authenticate("b@example.com", DEV)
        assertThat(current.getCurrent(a).verifiedEmail.value).isEqualTo("a@example.com")
        assertThat(current.getCurrent(b).verifiedEmail.value).isEqualTo("b@example.com")
        assertThat(count("accounts")).isZero()
        assertThat(count("account_login_sessions")).isZero()
        assertThat(
            assertThrows<SocialSignupTerminalException> {
                current.getCurrent(SocialSignupAttemptCommand(a.flowId, b.browserBinding, LOCAL))
            }.errorCode,
        ).isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        assertThat(
            assertThrows<MateException> {
                current.getCurrent(SocialSignupAttemptCommand(a.flowId, a.browserBinding, DEV))
            }.errorCode,
        ).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        val commandA = command(a, "가입자 A")
        val commandB = command(b, "가입자 B")
        val signedA = completion.complete(commandA)
        val signedB = completion.complete(commandB)
        assertThat(signedA.email.value).isEqualTo("a@example.com")
        assertThat(signedB.email.value).isEqualTo("b@example.com")
        assertThat(count("accounts")).isEqualTo(2)
        assertThat(count("account_login_sessions")).isEqualTo(2)
        assertThat(jdbc.queryForList("SELECT name FROM accounts ORDER BY email", String::class.java))
            .containsExactly("가입자 A", "가입자 B")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM social_signup_transactions WHERE status='CONSUMED' AND token_digest IS NULL",
                Int::class.java,
            ),
        ).isEqualTo(2)
        assertThat(assertThrows<SocialSignupTerminalException> { completion.complete(commandA) }.errorCode)
            .isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        assertThat(count("account_login_sessions")).isEqualTo(2)
    }

    @Test
    fun `OAuth cleanup cannot remove the proof needed for pending signup`() {
        val attempt = authenticate("pending@example.com", DEV)
        jdbc.update("DELETE FROM oauth_authorization_transactions WHERE id=?", attempt.flowId)
        val result = completion.complete(command(attempt, "가입자"))
        assertThat(result.email.value).isEqualTo("pending@example.com")
        assertThat(count("account_login_sessions")).isEqualTo(1)
    }

    @Test
    fun `token signing failure rolls back account session agreements and signup consumption`() {
        val attempt = authenticate("rollback@example.com", DEV)
        val command = command(attempt, "가입자")
        `when`(accessTokens.issue(anyAccess())).thenThrow(IllegalStateException("synthetic signing failure"))
        assertThrows<IllegalStateException> { completion.complete(command) }
        assertThat(count("accounts")).isZero()
        assertThat(count("account_login_sessions")).isZero()
        assertThat(count("account_social_identities")).isZero()
        assertThat(count("account_agreement_acceptances")).isZero()
        assertThat(jdbc.queryForObject("SELECT status FROM social_signup_transactions WHERE id=?", String::class.java, attempt.flowId))
            .isEqualTo("PENDING")
        assertThat(current.getCurrent(attempt).verifiedEmail.value).isEqualTo("rollback@example.com")
    }

    @Test
    @DisplayName("같은 가입 행의 병렬 완료는 회원·세션·약관을 한 번만 저장한다")
    fun complete_sameAttemptConcurrently_consumesExactlyOnce() {
        val attempt = authenticate("concurrent@example.com", DEV)
        val agreements = current.getCurrent(attempt).requiredAgreements.map { AgreementAcceptanceCommand(it.code, it.version) }
        val prepared =
            (1..2).map {
                val sessionId = UUID.randomUUID()
                PreparedSocialSignup(
                    attempt.flowId,
                    attempt.requestOrigin,
                    secrets.digestBrowserBinding(attempt.browserBinding),
                    SocialSignupProfile.of("가입자", null, null, LocalDate.now()),
                    agreements,
                    sessionId,
                    sessionSecrets.generateRefreshToken(sessionId),
                )
            }
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results =
                prepared.map { input ->
                    executor.submit<String> {
                        ready.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        try {
                            transactions.complete(input)
                            "completed"
                        } catch (exception: SocialSignupTerminalException) {
                            exception.errorCode.code
                        }
                    }
                }
            check(ready.await(10, TimeUnit.SECONDS))
            release.countDown()
            assertThat(results.map { it.get(15, TimeUnit.SECONDS) })
                .containsExactlyInAnyOrder("completed", AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID.code)
            assertThat(count("accounts")).isEqualTo(1)
            assertThat(count("account_social_identities")).isEqualTo(1)
            assertThat(count("account_login_sessions")).isEqualTo(1)
            assertThat(count("account_agreement_acceptances")).isEqualTo(AgreementCode.entries.size)
            assertThat(jdbc.queryForMap("SELECT status, token_digest FROM social_signup_transactions WHERE id=?", attempt.flowId))
                .containsEntry("status", "CONSUMED")
                .containsEntry("token_digest", null)
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["binding", "origin"])
    @DisplayName("다른 가입 시도의 쿠키 또는 시작 프론트는 완료 저장을 할 수 없다")
    fun complete_crossFlowProof_rejectsWithoutAnySignupWrite(substitution: String) {
        val first = authenticate("first@example.com", DEV)
        val second = authenticate("second@example.com", LOCAL)
        val original = command(first, "가입자")
        val invalidAttempt =
            SocialSignupAttemptCommand(
                first.flowId,
                if (substitution == "binding") second.browserBinding else first.browserBinding,
                if (substitution == "origin") second.requestOrigin else first.requestOrigin,
            )
        val invalid =
            CompleteSocialSignupCommand(
                invalidAttempt,
                original.name,
                original.birthDate,
                original.mobilePhone,
                original.agreementAcceptances,
            )
        if (substitution == "binding") {
            assertThat(assertThrows<SocialSignupTerminalException> { completion.complete(invalid) }.errorCode)
                .isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        } else {
            assertThat(assertThrows<MateException> { completion.complete(invalid) }.errorCode)
                .isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
        assertThat(count("accounts")).isZero()
        assertThat(count("account_login_sessions")).isZero()
        assertThat(count("account_social_identities")).isZero()
        assertThat(count("account_agreement_acceptances")).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM social_signup_transactions WHERE status='PENDING'", Int::class.java))
            .isEqualTo(2)
        assertThat(completion.complete(original).email.value).isEqualTo("first@example.com")
        assertThat(current.getCurrent(second).verifiedEmail.value).isEqualTo("second@example.com")
    }

    @Test
    @DisplayName("같은 Google 계정의 새 인증은 이전 가입 시도를 교체하고 새 시도만 완료한다")
    fun callback_sameSubjectAgain_replacesOldFlowWithoutCrossContamination() {
        val first = authenticate("same@example.com", DEV)
        val originalCommand = command(first, "이전 가입자")
        val replacement = authenticate("same@example.com", LOCAL)
        assertThat(jdbc.queryForMap("SELECT status, token_digest FROM social_signup_transactions WHERE id=?", first.flowId))
            .containsEntry("status", "REPLACED")
            .containsEntry("token_digest", null)
        assertThat(assertThrows<SocialSignupTerminalException> { current.getCurrent(first) }.errorCode)
            .isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        assertThat(assertThrows<SocialSignupTerminalException> { completion.complete(originalCommand) }.errorCode)
            .isEqualTo(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        assertThat(count("accounts")).isZero()
        assertThat(completion.complete(command(replacement, "새 가입자")).email.value).isEqualTo("same@example.com")
        assertThat(count("accounts")).isEqualTo(1)
        assertThat(count("account_login_sessions")).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT name FROM accounts", String::class.java)).isEqualTo("새 가입자")
    }

    @Test
    @DisplayName("네이버 신규 가입은 NAVER identity로 회원을 만들고, 같은 이메일의 Google 계정이 있어도 연결하지 않고 별도 계정을 만든다")
    fun naverSignup_createsSeparateAccountEvenWhenGoogleAccountHasSameEmail() {
        val google = completion.complete(command(authenticate("same@example.com", DEV), "구글 가입자"))
        val (id, binding) = startAttempt(SocialAuthProvider.NAVER, DEV)
        callback.complete(
            id,
            GoogleOAuthIdentity(SocialSubject.of("naver-same"), Email.of("same@example.com"), null, null),
            SocialAuthProvider.NAVER,
        )

        val naver = completion.complete(command(SocialSignupAttemptCommand(id, binding, DEV), "네이버 가입자"))

        assertThat(naver.accountId).isNotEqualTo(google.accountId)
        assertThat(naver.email.value).isEqualTo("same@example.com")
        assertThat(count("accounts")).isEqualTo(2)
        assertThat(
            jdbc.queryForList(
                "SELECT provider || ':' || account_id || ':' || last_verified_email FROM account_social_identities ORDER BY provider",
                String::class.java,
            ),
        ).containsExactly("GOOGLE:${google.accountId}:same@example.com", "NAVER:${naver.accountId}:same@example.com")
    }

    private fun authenticate(
        email: String,
        origin: String,
        provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
    ): SocialSignupAttemptCommand {
        val (id, binding) = startAttempt(provider, origin)
        callback.complete(id, GoogleOAuthIdentity(SocialSubject.of("subject-$email"), Email.of(email), null, null), provider)
        return SocialSignupAttemptCommand(id, binding, origin)
    }

    private fun startAttempt(
        provider: SocialAuthProvider,
        origin: String,
    ): Pair<UUID, String> {
        val id = UUID.randomUUID()
        val issued = OffsetDateTime.now().minusSeconds(1)
        val generated = secrets.generateAuthorizationSecrets(id)
        authorizations.insert(
            OAuthAuthorizationInsertCommand(
                id,
                provider,
                generated.stateDigest,
                generated.browserBindingDigest,
                generated.nonceDigest,
                generated.encryptedPkceVerifier,
                "/bids",
                origin,
                issued,
                issued.plusMinutes(5),
            ),
        )
        check(authorizations.markClaimed(id, issued.plusNanos(1)))
        return id to generated.browserBinding
    }

    private fun command(
        attempt: SocialSignupAttemptCommand,
        name: String,
    ) = CompleteSocialSignupCommand(
        attempt,
        name,
        null,
        null,
        current.getCurrent(attempt).requiredAgreements.map { AgreementAcceptanceCommand(it.code, it.version) },
    )

    private fun count(table: String) = jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java)

    private fun anyAccess(): AccessTokenIssueCommand {
        any<AccessTokenIssueCommand>()
        return AccessTokenIssueCommand(1L, UUID.randomUUID(), OffsetDateTime.now())
    }

    private companion object {
        const val DEV = "https://mate.example"
        const val LOCAL = "https://local.mate.example:3000"
    }
}
