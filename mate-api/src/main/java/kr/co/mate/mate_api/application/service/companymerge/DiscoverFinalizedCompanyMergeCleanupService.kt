package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.DiscoverFinalizedCompanyMergeCleanupUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupDiscoveryPort
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 주입 시계를 등록 기준으로 제공하고 과거 사건 탐색을 저장 경계에 전달한다. */
@Service
class DiscoverFinalizedCompanyMergeCleanupService(
    private val discovery: FinalizedCompanyMergeCleanupDiscoveryPort,
    private val clock: Clock,
) : DiscoverFinalizedCompanyMergeCleanupUseCase {
    override fun discoverBatch(limit: Int): Int = discovery.discoverBatch(limit, OffsetDateTime.now(clock))
}
