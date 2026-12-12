package kr.co.mate.mate_api.application.port.input.matchedbidemail

import java.time.OffsetDateTime

/** 로그인 계정의 맞춤 공고 이메일 수신 여부를 조회한다. 수신 주소 선택은 별도 알림 이메일 설정이 소유한다. */
interface GetMatchedBidEmailSettingUseCase {
    /**
     * 활성 계정이 선택한 수신 여부를 반환한다.
     * @param accountId 인증된 요청자가 소유한 계정 ID
     * @return 현재 수신 여부와 마지막 변경 시각. 저장된 설정이 없으면 OFF(false)와 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 계정이 없거나 비활성·삭제 상태이면 기존 계정 오류
     */
    fun get(accountId: Long): MatchedBidEmailSettingResult
}

/** 로그인 계정의 수신 여부만 변경한다. 발송 시각이나 수신 주소는 변경하지 않는다. */
interface ChangeMatchedBidEmailSettingUseCase {
    /**
     * 수신 여부를 변경한다. 같은 값이면 저장 시각을 보존하고 없는 설정의 OFF는 행을 만들지 않는다.
     *
     * 발송 시작 확정 전에 완료한 OFF는 다음 시작 확인에 반영된다. 이미 시작한 외부 전송은 소급 취소하지 않는다.
     * @param command 인증된 계정 ID와 사용자가 선택한 수신 여부
     * @return 변경 후 수신 여부와 마지막 변경 시각. 같은 값이면 기존 시각을 유지한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 계정이 없거나 비활성·삭제 상태이면 기존 계정 오류
     */
    fun change(command: ChangeMatchedBidEmailSettingCommand): MatchedBidEmailSettingResult
}

/** 인증된 계정이 맞춤 공고 이메일 ON/OFF만 변경할 때 전달하는 입력이다. */
data class ChangeMatchedBidEmailSettingCommand(
    val accountId: Long,
    val enabled: Boolean,
)

/** 수신 여부와 마지막 변경 시각이다. 변경한 적이 없으면 시각은 null이다. */
data class MatchedBidEmailSettingResult(
    val enabled: Boolean,
    val changedAt: OffsetDateTime?,
)
