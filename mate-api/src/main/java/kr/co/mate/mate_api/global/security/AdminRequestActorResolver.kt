package kr.co.mate.mate_api.global.security

import org.springframework.security.core.Authentication
import org.springframework.stereotype.Component

data class AdminRequestActor(
    val principal: String,
    val operatorId: Long?,
)

fun interface AdminRequestActorResolver {
    fun resolve(authentication: Authentication): AdminRequestActor
}

/** 현재 내부 token principal을 사용하고, 관리자 JWT 도입 시 구현체만 교체한다. */
@Component
class InternalAdminRequestActorResolver : AdminRequestActorResolver {
    override fun resolve(authentication: Authentication): AdminRequestActor =
        AdminRequestActor(
            principal = authentication.name,
            operatorId = null,
        )
}
