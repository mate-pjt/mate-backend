package kr.co.mate.mate_api.application.service.bid.collectionrange

import org.mockito.Mockito

/** 기존 접수 단위 검증만 격리하는 fixture다. 소유권 보장의 근거는 별도 실제 fence 검증이다. */
fun ingestionOnlyFence(): NaraRangeWriteFenceService {
    val context = Mockito.mock(NaraRangeLockedWriteContext::class.java)
    return Mockito.mock(NaraRangeWriteFenceService::class.java) { invocation ->
        if (invocation.method.name == "beginForRun") context else null
    }
}
