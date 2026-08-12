package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken

/** 최종 JWT 발급 계약에 따라 Account 로그인 session용 access token을 서명한다. */
interface AccessTokenIssuerPort {
    /** Account ID와 session ID, transaction 시각을 claim으로 갖는 30분 access JWT를 발급한다. */
    fun issue(command: AccessTokenIssueCommand): IssuedAccessToken
}
