package kr.co.mate.mate_api.application.port.out.feedback

import java.util.UUID

/** 회원 의견을 계정별 접수 키로 구분해 저장한다. */
fun interface FeedbackPersistencePort {
    /**
     * 새 의견을 저장한다. 이미 사용한 키이면 기존 내용과의 일치 여부만 확인한다.
     *
     * @param accountId 제출한 계정의 ID
     * @param requestId 해당 계정에서 재시도에 사용할 접수 키
     * @param message 양끝 공백을 제거하고 길이를 확인한 의견 내용
     * @return 새 접수 또는 동일 내용의 재시도는 true, 같은 키로 다른 내용을 제출하면 false
     */
    fun save(
        accountId: Long,
        requestId: UUID,
        message: String,
    ): Boolean
}
