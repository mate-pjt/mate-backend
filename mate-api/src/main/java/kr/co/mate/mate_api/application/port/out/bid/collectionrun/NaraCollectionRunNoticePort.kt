package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey

/**
 * 수집 실행과 공고 목록 정규화 결과를 연결해서 저장하는 persistence port다.
 */
interface NaraCollectionRunNoticePort {
    /**
     * 공고 목록 원문 JSON에서 발견한 공고들을 해당 수집 실행에 연결한다.
     */
    fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult

    /**
     * 특정 수집 실행에 활성 상태로 연결된 공고번호와 공고차수 목록을 조회한다.
     *
     * 기간 기준 보강 정보를 처리할 때 이번 수집 실행에 포함된 공고만 골라내는 기준으로 사용한다.
     */
    fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey>
}
