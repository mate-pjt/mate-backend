package kr.co.mate.mate_api.application.service.bid.region

import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataListResult
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataResult
import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataQueryPort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 현재 행정구역 read model을 사용자 필터용 결과로 변환한다. */
@Service
@Transactional(readOnly = true)
class RegionMetadataQueryService(
    private val queryPort: RegionMetadataQueryPort,
) : RegionMetadataQueryUseCase {
    /** 저장 계층의 현재 지역을 공고 필터 입력 결과로 바꿔 반환한다. */
    override fun getRegions(): RegionMetadataListResult =
        RegionMetadataListResult(
            queryPort.findActiveRegions().map {
                RegionMetadataResult(
                    code = it.code,
                    name = it.name,
                    fullName = it.fullName,
                    parentCode = it.parentCode,
                    depth = it.depth,
                )
            },
        )
}
