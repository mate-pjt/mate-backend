package kr.co.mate.mate_api.application.service.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlannedGroupResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.toResult
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageVerifier
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 조회 snapshot의 도메인 판정과 Clock 확인 시각을 조립한다. */
@Service
class NaraCollectionCoverageService(
    private val port: NaraCollectionCoveragePort,
    private val clock: Clock,
) {
    private val verifier = NaraCollectionCoverageVerifier()

    /**
     * 현재 목록 증거를 조회한다. 상위 readiness의 반복 읽기 transaction을 사용한다.
     * @param runId 현재 수집 실행 식별자다.
     * @return legacy 실행은 LEGACY_UNVERIFIED이며 완료 성공을 소급 추정하지 않는다.
     */
    fun assess(runId: Long): NaraCollectionCoverageResult {
        // 원문 내용 대신 저장 증거와 현재 처리 상태를 한 snapshot으로 읽어 도메인 판정에 넘긴다.
        val snapshot = port.findSnapshot(runId)
        return verifier
            .verify(
                snapshot.plan,
                snapshot.pages,
                snapshot.limitExceeded,
            ).toResult(OffsetDateTime.now(clock), snapshot.verifiedAt)
    }

    /**
     * 생성 transaction에서 실제 수락한 계획을 읽어 반환한다.
     * @param runId 신규 또는 멱등 재전송으로 찾은 실행이다.
     * @return 저장 계획의 UTC 표현이며 legacy는 null이다.
     */
    fun acceptedPlan(runId: Long): NaraCollectionCoveragePlanResult? =
        port.findPlan(runId)?.let { plan ->
            NaraCollectionCoveragePlanResult(
                plan.version,
                plan.windowStart.atOffset(ZoneOffset.UTC),
                plan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                plan.pageSize,
                plan.expectedGroups
                    .sortedWith(
                        compareBy({
                            it.sourceOperation.name
                        }, { it.queryType.name }),
                    ).map { NaraCollectionCoveragePlannedGroupResult(it.sourceOperation, it.queryType) },
            )
        }
}
