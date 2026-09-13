package kr.co.mate.mate_api.application.port.input.companymerge

/** 성공 이후 원본 정리 한 작업을 처리하며 이전 성공 결과는 변경하지 않는다. */
interface ProcessFinalizedCompanyMergeCleanupUseCase {
    /**
     * @return 가져온 작업을 준비·완료·재예약했거나 소유권을 잃었으면 true, 실행할 후보가 없으면 false
     * @throws RuntimeException 최초 DB claim 실패는 호출자에게 전파한다. claim 후 실패는 재예약하거나 lease 만료 뒤 복구한다
     */
    fun processNext(): Boolean
}
