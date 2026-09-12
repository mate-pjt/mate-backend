package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import org.mockito.Mockito

/**
 * 기존 정규화 전용 단위 테스트의 외부 처리권 경계만 stub한다.
 * 실제 owner·잠금·만료 보장을 증명하는 fixture가 아니며 별도 guard/DB 회귀가 그 책임을 가진다.
 */
fun normalizationOnlyWriteGuard(): NaraSourcePayloadJobWriteGuard {
    val context = Mockito.mock(NaraSourcePayloadJobWriteContext.Legacy::class.java)
    return Mockito.mock(NaraSourcePayloadJobWriteGuard::class.java) { invocation ->
        when (invocation.method.name) {
            "beginOwned" -> context
            "verifyLockedClaim" -> invocation.getArgument<NaraSourcePayloadJobClaimResult>(1)
            else -> null
        }
    }
}
