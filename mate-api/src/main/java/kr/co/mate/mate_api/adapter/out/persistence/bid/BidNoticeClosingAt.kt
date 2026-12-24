package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Field
import org.jooq.impl.DSL
import java.time.OffsetDateTime

/**
 * 더 이상 입찰할 수 없게 되는 시각을 만든다.
 *
 * 직찰·우편 공고는 나라장터가 마감일을 주지 않는다. 개찰이 시작되면 입찰할 수 없으므로 개찰일을 마감으로 본다.
 * 이렇게 하지 않으면 개찰이 끝난 공고가 계속 진행 중으로 남는다.
 *
 * @return 마감일, 없으면 개찰일, 둘 다 없으면 NULL
 */
internal fun bidNoticeClosingAt(): Field<OffsetDateTime?> = DSL.coalesce(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE)
