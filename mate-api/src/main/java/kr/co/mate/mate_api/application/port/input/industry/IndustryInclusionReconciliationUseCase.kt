package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult

/** 기존 최신 면허제한 요구조건에 현재 업종 포함 관계를 bounded batch로 다시 적용한다. */
interface IndustryInclusionReconciliationUseCase {
    /**
     * 게시된 업종 제한의 전체 선택 원문에 현재 업종 포함 관계를 반영한다.
     * @param command 시작 요구조건 cursor와 처리할 최대 후보 수
     * @return 실제 처리 건수와 다음 cursor. 잠금 전에 게시가 교체된 후보는 쓰지 않고 cursor만 진행한다.
     * cursor에 일부 페이지의 요구조건만 포함되어도 해당 게시 전체 원문을 재계산한다.
     * 기록된 원문 집합이나 요구조건 연결이 손상된 경우 일부만 게시하지 않고 트랜잭션을 거절한다.
     */
    fun reconcile(command: IndustryInclusionReconciliationCommand): IndustryInclusionReconciliationResult
}
