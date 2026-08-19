package kr.co.mate.mate_api.adapter.out.persistence.bid.classification

import org.jooq.Field
import org.jooq.SortField
import org.jooq.impl.DSL

/** canonical 분류번호의 domain comparator와 같은 길이-문자열 순서를 SQL에 적용한다. */
internal object BidNoticeClassificationSqlOrder {
    /** PostgreSQL 결과를 분류번호의 숫자 의미 오름차순으로 정렬한다. */
    fun ascending(field: Field<String?>): List<SortField<*>> =
        listOf(
            DSL.length(field).asc(),
            field.asc(),
        )
}
