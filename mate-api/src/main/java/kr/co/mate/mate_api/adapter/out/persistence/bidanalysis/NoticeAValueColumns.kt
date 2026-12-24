package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import java.math.BigDecimal

/**
 * A값에 넣기로 한 구성 항목의 합계를 읽는 칸을 만든다. BID_NOTICE_A_VALUES를 함께 읽는 조회에서만 쓴다.
 *
 * @return 넣기로 한 항목이 없으면 null인 합계
 */
internal fun includedAValue(): Field<BigDecimal?> =
    DSL.field(
        DSL
            .select(DSL.sum(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT))
            .from(BID_NOTICE_A_VALUE_COMPONENTS)
            .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(BID_NOTICE_A_VALUES.ID))
            .and(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED.isTrue),
    )

/**
 * 공사의 A값을 읽는다. 나라장터가 적용 여부와 금액을 공개한 뒤에만 알 수 있다.
 *
 * @receiver BID_NOTICE_A_VALUES의 확보 상태와 합계를 읽은 줄
 * @param includedAValue 조회에 넣은 합계 칸
 * @return A값이 없는 공고는 0, 아직 확인하지 못한 공고는 null
 */
internal fun Record.toAValue(includedAValue: Field<BigDecimal?>): BigDecimal? =
    when (this[BID_NOTICE_A_VALUES.ACQUISITION_STATUS]) {
        BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE.name -> BigDecimal.ZERO
        BidNoticeAValueAcquisitionStatus.PUBLISHED.name -> this[includedAValue] ?: BigDecimal.ZERO
        else -> null
    }
