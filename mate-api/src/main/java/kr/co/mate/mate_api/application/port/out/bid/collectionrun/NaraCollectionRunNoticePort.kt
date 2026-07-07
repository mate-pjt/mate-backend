package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult

/**
 * 수집 실행과 공고 목록 정규화 결과를 연결해서 저장하는 persistence port다.
 */
interface NaraCollectionRunNoticePort {
    /**
     * 공고 목록 원문 JSON에서 발견한 공고들을 해당 수집 실행에 연결한다.
     */
    fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult
}
