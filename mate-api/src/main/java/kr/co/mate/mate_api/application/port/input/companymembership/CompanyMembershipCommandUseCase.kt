package kr.co.mate.mate_api.application.port.input.companymembership

/** 실제 소속에 반영되는 직접 변경과 본인 변경·종료 경계다. 대기 요청을 성공 소속으로 반환하지 않는다. */
interface CompanyMembershipCommandUseCase {
    /**
     * @param command 현재 담당자, 대상 원 소속 version과 최종 전체 권한
     * @return 반영된 소속. 최신의 유효한 동일 상태이면 쓰기·version 증가·알림 없이 현재 소속
     * @throws kr.co.mate.mate_api.global.exception.MateException 자기 변경·자격 부족·stale은 동일 상태도 실패하며 실제 동의 필요 변경은 CM008
     */
    fun changePermissions(command: CompanyMembershipPermissionChangeCommand): CompanyMembershipResult

    /**
     * @param command 현재 담당자, 대상 원 소속 version과 같은 회사의 유효 직급
     * @return 반영된 소속 또는 최신 유효 동일 상태. 본인 ADMIN은 대표자 없는 회사에서만 직접 대표자로 취임할 수 있다
     * @throws kr.co.mate.mate_api.global.exception.MateException 일반 자기 직급 편집·자격 부족·stale은 실패하며 타인 동의 필요 실제 변경은 CM008
     */
    fun changePosition(command: CompanyMembershipPositionChangeCommand): CompanyMembershipResult

    /**
     * @param command 본인 원 소속 version, 현재 권한의 부분집합과 대표자 해제에 사용할 일반 직급
     * @return 실제 변경 소속 또는 쓰지 않은 최신 동일 상태. 대표자 해제는 ADMIN을 유지하면 마지막 관리자도 가능하다
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한 추가·일반 구성원의 직급 혼합·stale·실제 마지막 ADMIN 상실이면 실패
     */
    fun selfDemote(command: CompanyMembershipSelfDemotionCommand): CompanyMembershipResult

    /**
     * 본인 소속을 탈퇴 처리한다. 종료·수정 시각은 같으며 저장된 가입·생성·수정 시각보다 이르지 않다.
     * 현재 시계가 선행 기록보다 뒤로 움직여도 소속의 발생 순서를 보존한다. 같은 종료 상태의 재요청은 시각과 version을 다시 쓰지 않는다.
     * @param command 탈퇴할 본인과 원 소속 version
     * @return LEFT로 종료한 소속 또는 같은 종료 상태
     * @throws kr.co.mate.mate_api.global.exception.MateException 다른 본인·stale·마지막 ADMIN이면 실패
     */
    fun leave(command: CompanyMembershipLeaveCommand): CompanyMembershipResult

    /**
     * 권한을 가진 담당자가 대상 소속을 내보낸다. 종료·수정 시각은 같으며 저장된 가입·생성·수정 시각보다 이르지 않다.
     * 현재 시계가 선행 기록보다 뒤로 움직여도 소속의 발생 순서를 보존한다. 같은 종료 상태의 재요청은 시각과 version을 다시 쓰지 않는다.
     * @param command 현재 내보내기 담당자와 대상 원 소속 version
     * @return 직접 REMOVED로 종료한 소속 또는 같은 종료 상태
     * @throws kr.co.mate.mate_api.global.exception.MateException 자기 내보내기·자격 부족·stale·마지막 ADMIN·대상 동의 필요이면 실패
     */
    fun remove(command: CompanyMembershipRemoveCommand): CompanyMembershipResult
}
