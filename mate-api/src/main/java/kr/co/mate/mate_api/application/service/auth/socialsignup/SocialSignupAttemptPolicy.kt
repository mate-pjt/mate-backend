package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.application.service.auth.oauth.OAuthFrontendOriginPolicy
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 가입 화면의 시도·브라우저·시작 프론트를 Google 인증으로 저장한 가입 후보에 결합한다. */
@Component
class SocialSignupAttemptPolicy(
    private val secrets: OAuthSecretPort,
    private val originPolicy: OAuthFrontendOriginPolicy,
) {
    /**
     * 로그인 시작 쿠키를 동일한 OAuth 검증값으로 바꾼다.
     * @param browserBinding 선택한 로그인 시도의 쿠키 원문
     * @return 저장 검증값과 비교할 해시. 원문을 저장하거나 출력하지 않는다.
     * @throws SocialSignupTerminalException 형식이 잘못된 쿠키이면 SOCIAL_SIGNUP_INVALID
     */
    fun digest(browserBinding: String): String =
        try {
            secrets.digestBrowserBinding(browserBinding)
        } catch (_: MateException) {
            throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        }

    /**
     * 조회와 완료 모두 같은 가입 후보·브라우저·프론트에서만 만료 전까지 진행하도록 검사한다.
     * @param record Google 인증 성공 시 만든 가입 후보
     * @param flowId 프론트가 처리하는 로그인 시도 ID
     * @param browserBindingDigest 제출한 시도 쿠키의 검증값
     * @param requestOrigin 이번 가입 API 요청의 Origin
     * @param now 검사 기준 시각. 발급 시각은 포함하고 만료 시각은 제외한다.
     * @throws SocialSignupTerminalException 다른 시도·브라우저·미사용 상태 위반은 INVALID, 만료 기한 도달은 EXPIRED
     * @throws MateException 시작 프론트와 다르거나 현재 허용 목록에서 빠진 Origin
     */
    fun requireUsable(
        record: SocialSignupTransactionRecord,
        flowId: UUID,
        browserBindingDigest: String,
        requestOrigin: String,
        now: OffsetDateTime,
    ) {
        val storedDigest = record.tokenDigest
        if (record.id != flowId ||
            record.provider != SocialAuthProvider.GOOGLE ||
            record.status != SocialSignupStatus.PENDING ||
            storedDigest.isNullOrBlank() ||
            now.isBefore(record.issuedAt) ||
            !secrets.matchesDigest(browserBindingDigest, storedDigest)
        ) {
            throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        }
        originPolicy.validateCompletionOrigin(requestOrigin, record.returnOrigin)
        if (!now.isBefore(record.expiresAt)) {
            throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
        }
    }
}
