package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.AuthorityUtils
import org.springframework.security.core.context.SecurityContextHolder

class UserAccessDeniedHandlerTest {
    private val writer = mock(SecurityErrorResponseWriter::class.java)
    private val handler = UserAccessDeniedHandler(writer)

    @AfterEach
    fun clearSecurityContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `missing and anonymous authentication map access denial to access token 401`() {
        val missingResponse = MockHttpServletResponse()
        handler.handle(request(), missingResponse, denied())
        verify(writer).write(missingResponse, AuthenticationErrorCode.ACCESS_TOKEN_INVALID)

        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken(
                "anonymous-key",
                "anonymous",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"),
            )
        val anonymousResponse = MockHttpServletResponse()
        handler.handle(request(), anonymousResponse, denied())
        verify(writer).write(anonymousResponse, AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
    }

    @Test
    fun `authenticated principal access denial preserves common forbidden response`() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                "account-principal",
                "[REDACTED]",
                AuthorityUtils.createAuthorityList("ROLE_USER"),
            )
        val response = MockHttpServletResponse()

        handler.handle(request(), response, denied())

        verify(writer).write(response, GlobalErrorCode.FORBIDDEN)
    }

    private fun request() = MockHttpServletRequest("GET", "/api/v1/protected")

    private fun denied() = AccessDeniedException("denied")
}
