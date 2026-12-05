package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder

class InternalApiTokenFilterTest {
    private val localFilter = InternalApiTokenFilter(InternalApiProperties(ingestionToken = "", tokenRequired = false))

    @AfterEach
    fun clearContext() {
        SecurityContextHolder.clearContext()
    }

    /** 토큰 없는 로컬 모드에서도 관리자 계정 관리는 어떤 메서드든, 인코딩된 주소로 와도 필터 단계에서 401로 막는다. */
    @ParameterizedTest
    @CsvSource(
        "GET, /api/v1/admin/admin-accounts",
        "POST, /api/v1/admin/admin-accounts",
        "PATCH, /api/v1/admin/admin-accounts/1",
        "DELETE, /api/v1/admin/admin-accounts/1",
        "GET, /api/v1/admin/%61dmin-accounts",
        "PATCH, /api/v1/admin/admin%2Daccounts/1",
        "GET, /api/v1/admin/admin-accounts;x=1",
    )
    fun blankTokenRejectsAdminAccountRequests(
        method: String,
        path: String,
    ) {
        val chain = MockFilterChain()
        val response = MockHttpServletResponse()

        localFilter.doFilter(MockHttpServletRequest(method, path), response, chain)

        assertThat(response.status).isEqualTo(401)
        assertThat(chain.request).isNull()
        assertThat(SecurityContextHolder.getContext().authentication).isNull()
    }

    /** 다른 관리자 API의 토큰 없는 로컬 편의 모드는 그대로 둔다. */
    @ParameterizedTest
    @CsvSource("/api/v1/admin/notices", "/api/v1/admin/admin-accounts-report")
    fun blankTokenKeepsLocalModeForOtherAdminPaths(path: String) {
        val chain = MockFilterChain()

        localFilter.doFilter(MockHttpServletRequest("GET", path), MockHttpServletResponse(), chain)

        assertThat(chain.request).isNotNull()
        val authorities =
            SecurityContextHolder
                .getContext()
                .authentication
                ?.authorities
                ?.map { it.authority }
        assertThat(authorities).containsExactly(InternalApiTokenFilter.INTERNAL_API_AUTHORITY)
    }

    /** 관리자 세션 filter가 맡는 요청(세션 쿠키, Authorization 없음, 로그인 경로 아님)과 로그인·로그아웃 경로는 건너뛴다. 경로는 디코딩해서 본다. */
    @ParameterizedTest
    @CsvSource(
        "/api/v1/admin/admin-accounts, true, false, true",
        "/api/v1/admin/%61dmin-accounts, true, false, true",
        "/api/v1/admin/admin-accounts, true, true, false",
        "/api/v1/admin/admin-accounts, false, false, false",
        "/api/v1/admin/auth/logout, false, false, true",
        "/api/v1/admin/%61uth/logout, false, false, true",
        "/internal/jobs, true, false, false",
    )
    fun skipsOnlyAdminSessionRequestsAndAdminAuthPaths(
        path: String,
        sessionCookie: Boolean,
        authorization: Boolean,
        skipped: Boolean,
    ) {
        val request = MockHttpServletRequest("GET", path)
        if (sessionCookie) request.setCookies(Cookie(AdminSessionCookie.NAME, "synthetic"))
        if (authorization) request.addHeader("Authorization", "Bearer synthetic")
        val chain = MockFilterChain()
        val response = MockHttpServletResponse()

        localFilter.doFilter(request, response, chain)

        assertThat(chain.request != null && SecurityContextHolder.getContext().authentication == null).isEqualTo(skipped)
    }
}
