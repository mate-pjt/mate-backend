package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

/**
 * 마감 알림을 보낼 수 있는 공고인지 후보 선택·수신자 조회·전달 직전에 똑같이 확인하는 조건이다. 공고 별칭은 n이다.
 *
 * 취소는 새 차수로도 들어오므로, 등록한 차수가 그대로여도 뒤 차수가 취소됐으면 보내지 않는다.
 */
internal const val REMINDABLE_NOTICE_SQL =
    """(n.deleted_at IS NULL AND n.status <> 'CANCELLED'
        AND EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)
        AND NOT EXISTS (SELECT 1 FROM bid_notices newer
            WHERE newer.bid_ntce_no = n.bid_ntce_no AND newer.bid_ntce_ord > n.bid_ntce_ord
              AND newer.deleted_at IS NULL AND newer.status = 'CANCELLED'))"""
