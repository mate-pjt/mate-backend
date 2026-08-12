package kr.co.mate.mate_api.application.port.out.auth.result

/** 한 transaction에서 일곱 cleanup 작업이 실제로 처리한 행 수다. */
data class AuthCleanupBatchResult(
    val stalePendingFailed: Int,
    val expiredChallenges: Int,
    val expiredSessionsRevoked: Int,
    val grantsDeleted: Int,
    val challengesDeleted: Int,
    val countersDeleted: Int,
    val sessionsDeleted: Int,
) {
    /** 어느 작업이든 상한까지 처리했다면 다음 batch에서 backlog를 다시 확인한다. */
    fun mayHaveBacklog(batchSize: Int): Boolean = counts().any { it == batchSize }

    /** 작업별 집계를 고정된 순서로 제공한다. */
    private fun counts(): List<Int> =
        listOf(
            stalePendingFailed,
            expiredChallenges,
            expiredSessionsRevoked,
            grantsDeleted,
            challengesDeleted,
            countersDeleted,
            sessionsDeleted,
        )

    companion object {
        val ZERO = AuthCleanupBatchResult(0, 0, 0, 0, 0, 0, 0)
    }
}
