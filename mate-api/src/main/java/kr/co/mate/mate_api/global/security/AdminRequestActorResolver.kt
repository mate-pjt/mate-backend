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

/** 인증 주체 이름(내부 토큰은 internal-api, 관리자 세션은 admin-account:<계정 ID>)을 요청자로 쓴다. operatorId는 플랫폼 운영자 표를 가리키므로 관리자 계정에는 채우지 않는다. */
@Component
class InternalAdminRequestActorResolver : AdminRequestActorResolver {
    override fun resolve(authentication: Authentication): AdminRequestActor =
        AdminRequestActor(
            principal = authentication.name,
            operatorId = null,
        )
}
