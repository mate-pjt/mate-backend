package kr.co.mate.mate_api.adapter.out.persistence.bid.region

import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataQueryPort
import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 활성 행정구역을 상위 code와 함께 안정된 순서로 조회한다. */
@Repository
class RegionMetadataQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : RegionMetadataQueryPort {
    /** 최상위 지역은 그대로 포함하고, 하위 지역은 상위 지역도 현재 사용 가능할 때만 반환한다. */
    override fun findActiveRegions(): List<RegionMetadataReadModel> {
        val parent = REGIONS.`as`("parent_region")
        return dsl
            .select(REGIONS.CODE, REGIONS.NAME, REGIONS.FULL_NAME, parent.CODE, REGIONS.DEPTH)
            .from(REGIONS)
            .leftJoin(parent)
            .on(parent.ID.eq(REGIONS.PARENT_ID))
            .where(REGIONS.IS_ACTIVE.isTrue)
            .and(REGIONS.DELETED_AT.isNull)
            .and(
                REGIONS.PARENT_ID.isNull.or(
                    parent.IS_ACTIVE.isTrue.and(parent.DELETED_AT.isNull),
                ),
            ).orderBy(REGIONS.DEPTH.asc(), REGIONS.FULL_NAME.asc(), REGIONS.CODE.asc())
            .fetch { row ->
                RegionMetadataReadModel(
                    code = requireNotNull(row[REGIONS.CODE]) { "지역 code가 없습니다." },
                    name = requireNotNull(row[REGIONS.NAME]) { "지역 이름이 없습니다." },
                    fullName = requireNotNull(row[REGIONS.FULL_NAME]) { "지역 전체 이름이 없습니다." },
                    parentCode = row[parent.CODE],
                    depth = requireNotNull(row[REGIONS.DEPTH]) { "지역 depth가 없습니다." },
                )
            }
    }
}
