package kr.co.mate.mate_api.adapter.input.web.auth

import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component

/** 컨테이너가 신뢰 프록시 정책을 적용한 요청 주소만 인증 제한 키로 제공한다. */
@Component
class ClientIpResolver {
    /** 전달 헤더를 직접 해석하지 않고 현재 연결에 대해 검증된 remote address를 반환한다. */
    fun resolve(request: HttpServletRequest): String = request.remoteAddr
}
