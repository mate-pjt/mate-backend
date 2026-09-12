package kr.co.mate.mate_api.application.port.out.bid.collectionrange.command

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import java.time.Instant

/** 신규 request insert의 불변 본문·판정·서버 시각이다. target과 관리범위는 insert 승자만 쓴다. */
data class NaraRangeRequestSaveCommand(
    val requestKey: String,
    val bodyFingerprint: String,
    val actor: String,
    val reason: String,
    val forceConfirmed: Boolean,
    val plan: NaraRangeRequestPlan,
    val acceptedAt: Instant,
)
