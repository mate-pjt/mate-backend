package kr.co.mate.mate_api.application.port.out.bid.notice

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.domain.bid.entity.BidNotice

interface BidNoticePersistencePort {
    fun findByBidNtceNoAndBidNtceOrd(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): BidNotice?

    fun findByBidNtceNoIn(bidNtceNos: List<String>): List<BidNotice>

    fun findByBidNtceNoInAndBidNtceOrdIn(
        bidNtceNos: List<String>,
        bidNtceOrds: List<String>,
    ): List<BidNotice>

    /**
     * 새 공고를 저장하거나 기존 공고를 최신 원문으로 갱신하고, 업무 유형별 필수 수집 확인 기록도 빠짐없이 만든다.
     *
     * 재수집은 기존 최초 시도와 공개 이력뿐 아니라 이미 확인한 재공고 이력(여부, 이전 공고번호, 연결된 이전 공고 ID)을 초기화하지 않는다.
     * 연결된 이전 공고가 있는데 더 최신 원문이 그 공고의 실제 번호와 다른 이전 공고번호를 명시하면 이력을 자동으로 바꾸지 않고 전체 저장을
     * 반영하지 않는다. 같은 요청에 공고번호와 차수가 같은 항목이 중복되거나 기존 활성 공고의 업무 유형과 충돌해도 전체 저장을 반영하지 않고
     * 실패한다.
     *
     * 현재 입찰 마감의 알림 적용 시작도 함께 저장한다. 신규 공고의 마감이 알려져 있으면 저장 시각으로 시작하고,
     * 마감이 없으면 적용 시작도 null로 둔다. 기존 공고는 더 최신 원문을 반영해 실제 마감이 바뀐 경우에만
     * 서버가 그 마감을 반영한 시각으로 기준을 갱신한다. 이는 외부에서 마감이 변경된 시각을 추정한 값이 아니다.
     * 제목만 바뀌거나 같은 마감을 재수집한 경우, 이전 또는 같은 버전의 원문은 기존 기준을 보존한다.
     * 실제 반영된 마감이 null이 되면 기준도 비우며, 마감이 다시 알려지면 새 반영 시각으로 시작한다.
     * 새 기준보다 앞선 예정 알림은 소급하지 않는다. 변경 전에는 성립하지 않던 알림을 뒤늦게 새로 만들지 않기 위함이다.
     *
     * @param commands 공고번호와 차수로 식별되는 저장 후보 목록
     * @return 새로 저장·갱신·유지된 건수와 실제 반영된 공고번호·차수 목록
     * @throws BidNoticeBusinessTypeConflictException 기존 활성 공고의 업무 유형과 새 입력이 다를 때
     * @throws BidNoticeReannouncementHistoryConflictException 연결된 이전 공고의 실제 번호와 더 최신 원문의 명시 번호가 다를 때
     */
    fun upsertAll(commands: List<BidNoticeUpsertCommand>): BidNoticeUpsertResult
}
