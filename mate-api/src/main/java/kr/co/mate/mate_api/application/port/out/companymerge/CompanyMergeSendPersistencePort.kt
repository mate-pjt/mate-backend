package kr.co.mate.mate_api.application.port.out.companymerge
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import java.time.OffsetDateTime

/** 발송 회차와 case revision, 알림을 같은 transaction으로 기록한다. */
interface CompanyMergeSendPersistencePort {
    /**
     * 회사→사건 잠금 후 현재 actor 권한과 회차를 재검증하고 철회 또는 새 발송을 저장한다.
     * @param command 정규화된 발신 명령
     * @param resend true는 새 회차, false는 지정 활성 회차 철회
     * @param now 주입 Clock 기준 시각. 저장된 선행 사건보다 이르지 않게 보정한다
     * @return 성공 revision 또는 쓰기 이전 충돌이며 같은 재발송 명령은 추가 효과가 없다
     */
    fun change(
        command: CompanyMergeSendCommand,
        resend: Boolean,
        now: OffsetDateTime,
    ): CompanyMergePersistenceOutcome
}
