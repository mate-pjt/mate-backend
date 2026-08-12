package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueGroup
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** recheck Run port를 due 선정과 immutable snapshot 읽기·쓰기 협력 객체에 위임한다. */
@Repository
class BidNoticeResultRecheckRunPersistenceAdapter(
    private val dueSelector: BidNoticeResultRecheckDueSelector,
    private val snapshotReader: BidNoticeResultRecheckSnapshotReader,
    private val snapshotWriter: BidNoticeResultRecheckSnapshotWriter,
) : BidNoticeResultRecheckRunPort {
    override fun findRunByKey(collectionRunKey: String): BidNoticeResultRecheckRunRecord? = snapshotReader.findRunByKey(collectionRunKey)

    override fun lockAndFindDueGroups(
        currentAt: OffsetDateTime,
        limit: Int,
    ): List<BidNoticeResultDueGroup> = dueSelector.lockAndFind(currentAt, limit)

    override fun insertSnapshot(command: BidNoticeResultRecheckSnapshotInsertCommand): List<BidNoticeResultRecheckTargetRecord> =
        snapshotWriter.insert(command)
}
