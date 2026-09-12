package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScopePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageScopeOrigin
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_MANAGED_SCOPES
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.ZoneOffset

/** 접수 transaction의 unique 충돌을 이용해 범위와 최초 접수 시각을 불변으로 저장한다. */
@Repository
class NaraCoverageManagedScopeAdapter(
    private val dsl: DSLContext,
) : NaraCoverageManagedScopePort {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun registerManagedScope(
        origin: NaraCoverageScopeOrigin,
        originKey: String,
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        acceptedAt: Instant,
    ) {
        require(originKey.isNotBlank() && originKey.length <= 200)
        val s = NARA_COLLECTION_COVERAGE_MANAGED_SCOPES
        // 모든 호출자가 같은 순서로 고유 키를 잡아 다중 그룹 접수의 잠금 역전을 피한다.
        for (group in groups.sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))) {
            val inserted =
                dsl
                    .insertInto(s)
                    .set(s.ORIGIN_KIND, origin.name)
                    .set(s.ORIGIN_KEY, originKey)
                    .set(s.SOURCE_OPERATION, group.sourceOperation.name)
                    .set(s.QUERY_TYPE, group.queryType.name)
                    .set(s.WINDOW_START, interval.start.atOffset(ZoneOffset.UTC))
                    .set(s.WINDOW_END_EXCLUSIVE, interval.endExclusive.atOffset(ZoneOffset.UTC))
                    .set(s.ACCEPTED_AT, acceptedAt.atOffset(ZoneOffset.UTC))
                    .onConflict(s.ORIGIN_KIND, s.ORIGIN_KEY, s.SOURCE_OPERATION, s.QUERY_TYPE)
                    .doNothing()
                    .execute()
            if (inserted == 0) {
                val existing =
                    dsl
                        .select(s.WINDOW_START, s.WINDOW_END_EXCLUSIVE)
                        .from(s)
                        .where(s.ORIGIN_KIND.eq(origin.name))
                        .and(s.ORIGIN_KEY.eq(originKey))
                        .and(s.SOURCE_OPERATION.eq(group.sourceOperation.name))
                        .and(s.QUERY_TYPE.eq(group.queryType.name))
                        .fetchOne()!!
                if (!existing[s.WINDOW_START]!!.toInstant().equals(interval.start) ||
                    !existing[s.WINDOW_END_EXCLUSIVE]!!.toInstant().equals(interval.endExclusive)
                ) {
                    throw MateException(NaraCollectionCoverageErrorCode.SCOPE_CONFLICT)
                }
            }
        }
    }
}
