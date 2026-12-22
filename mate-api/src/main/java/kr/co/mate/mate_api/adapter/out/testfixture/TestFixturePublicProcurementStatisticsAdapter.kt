package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nara.statistics.PublicProcurementStatisticsHttpAdapter
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPort
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 테스트 서버에서 테스트 사업자번호의 공공조달 공사실적 조회만 정해 둔 결과로 바꾸는 adapter다.
 *
 * 공사실적이 있는 시나리오는 조회 기간마다 같은 합계를, 없는 시나리오는 자료 없음을 돌려준다.
 * 테스트 회사 목록에 없는 번호는 실제 공공조달 통계 HTTP adapter에 그대로 넘긴다.
 */
@Primary
@Component
@TestFixtureEnabled
class TestFixturePublicProcurementStatisticsAdapter(
    private val delegate: PublicProcurementStatisticsHttpAdapter,
    private val clock: Clock,
) : PublicProcurementStatisticsPort {
    override fun findConstructionPerformance(query: PublicProcurementPerformanceQuery): PublicProcurementPerformanceResult {
        val fixture =
            TestFixtureCompanyCatalog.find(query.businessNumber.value)
                ?: return delegate.findConstructionPerformance(query)
        val checkedAt = OffsetDateTime.now(clock)
        val performance = fixture.constructionPerformance ?: return PublicProcurementPerformanceResult.NoData(checkedAt)
        return PublicProcurementPerformanceResult.Found(
            checkedAt = checkedAt,
            value =
                PublicProcurementPerformanceValue(
                    linkSystemName = ALL_LINK_SYSTEMS,
                    constructionContractCount = BigInteger.valueOf(performance.contractCount),
                    constructionContractAmount = BigInteger.valueOf(performance.contractAmount),
                    observedAt = checkedAt,
                ),
        )
    }

    private companion object {
        /** 실제 adapter와 같이 전체 연계시스템 합계라는 뜻의 이름을 쓴다. */
        const val ALL_LINK_SYSTEMS = "전체"
    }
}
