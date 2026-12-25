package kr.co.mate.mate_api.domain.bidanalysis.forecast

import java.math.BigDecimal
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 같은 공고를 본 업체마다 AI 투찰가의 사정률을 아주 조금씩 다르게 옮긴다.
 *
 * 같은 금액을 낸 업체끼리는 1순위를 다시 추첨으로 나누므로, 모두에게 같은 금액을 알려 주면 이용하는 업체가 늘수록 서로 손해다. 옮기는
 * 폭은 1순위 확률을 구한 칸(0.05%p)을 벗어나지 않아 예측한 확률은 그대로다.
 */
object PersonalRateOffset {
    /** 가장 멀리 옮기는 0.02%p를 0.0001%p 단위로 센 수 */
    private const val FARTHEST = 200
    private const val RATE_SCALE = 4

    /**
     * @param owner 업체나 계정을 구분하는 값. 같은 값이면 언제 물어도 같은 폭이 나온다.
     * @param bidNoticeId 공고 ID. 공고가 바뀌면 폭도 달라져 늘 유리하거나 불리한 업체가 생기지 않는다.
     * @return -0.0200부터 0.0200까지의 폭(%p)
     */
    fun of(
        owner: String,
        bidNoticeId: Long,
    ): BigDecimal {
        val digest = MessageDigest.getInstance("SHA-256").digest("$owner|$bidNoticeId".toByteArray())
        val steps = Math.floorMod(ByteBuffer.wrap(digest).getInt(), 2 * FARTHEST + 1) - FARTHEST
        return BigDecimal.valueOf(steps.toLong(), RATE_SCALE)
    }
}
