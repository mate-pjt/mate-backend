package kr.co.mate.mate_api.application.port.input.account

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal

/** 탈퇴 안내에 동의하고 확인 문구를 입력한 본인의 탈퇴를 처리한다. */
fun interface WithdrawAccountUseCase {
    /**
     * 인증 상태와 회사 인계 조건을 다시 확인한 뒤 개인 정보와 로그인 수단을 제거한다.
     * 팀원이 남으면 다른 관리자가 필요하고 본인뿐이면 회사도 비활성화한다.
     * 직접 올린 개인 사진은 탈퇴가 확정된 후 저장소에서 삭제하며 실패하면 다시 시도한다.
     * 세션 만료, 소속 변경, 인계 미완료 또는 통합 검토로 거절되면 모든 변경을 되돌린다.
     * 이미 탈퇴한 계정은 기존 로그인 수단으로 다시 요청할 수 없다.
     *
     * @param principal 접근 토큰으로 확인한 계정과 세션
     */
    fun withdraw(principal: AccountPrincipal)
}
