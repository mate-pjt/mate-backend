package kr.co.mate.mate_api.application.port.out.matchedbidemail

import java.time.OffsetDateTime

/** 맞춤 공고 이메일 수신 설정의 저장 경계다. 계정 자격은 호출하는 application에서 확인한다. */
interface MatchedBidEmailSettingPort {
    /**
     * 계정의 명시적 설정을 읽는다.
     * @param accountId 설정을 소유한 계정 ID
     * @return 저장 설정. null이면 아직 선택을 저장하지 않았으며 application은 OFF로 해석한다.
     */
    fun findByAccountId(accountId: Long): MatchedBidEmailSettingReadModel?

    /**
     * 계정 잠금을 획득한 transaction에서 수신 여부를 저장한다.
     *
     * 같은 값은 시각을 보존하고, 행 없는 OFF는 저장하지 않는다.
     * @param command 설정 소유자, 선택값과 변경을 기록할 업무 시각
     */
    fun save(command: SaveMatchedBidEmailSettingCommand)
}

/** 설정 변경을 DB에 전달하는 값이다. now는 application의 주입 Clock에서 얻는다. */
data class SaveMatchedBidEmailSettingCommand(
    val accountId: Long,
    val enabled: Boolean,
    val now: OffsetDateTime,
)

/** DB 설정을 application으로 전달한다. 생성 시각과 마지막 실제 선택 변경 시각을 구별한다. */
data class MatchedBidEmailSettingReadModel(
    val accountId: Long,
    val enabled: Boolean,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
