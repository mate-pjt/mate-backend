package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

/** 같은 회사의 구성원 검토가 끝나기 전에 소속을 끝내는 구성원을 검토 대상에서 뺀다. */
interface CompanyMergeMemberDeparturePort {
    /**
     * 진행 중인 구성원 검토에서 이 소속의 결정안을 지우고, 열려 있던 검토 화면이 다시 읽도록 검토 버전을 올린다.
     *
     * 남겨 두면 활성 소속이 아닌 구성원 때문에 최종 처리가 계속 상태 충돌로 막힌다.
     * 검토 대상이 아니면 아무것도 바꾸지 않는다. 호출자는 회사를 먼저 잠근 트랜잭션 안에서 부른다.
     *
     * @param membershipId 끝내려는 소속
     * @param now 검토 버전을 바꾼 시각
     */
    fun removeFromMemberReview(
        membershipId: Long,
        now: OffsetDateTime,
    )
}
