package kr.co.mate.mate_api.application.port.out.appversion

import kr.co.mate.mate_api.domain.appversion.WebAppVersions
import java.time.OffsetDateTime

/** 웹 버전 한 행을 DB에서 읽고 덮어쓴다. */
interface WebAppVersionPort {
    /**
     * 저장된 웹 버전을 읽는다.
     * @return 저장된 버전 쌍. 한 번도 저장하지 않았으면 null
     */
    fun find(): WebAppVersions?

    /**
     * 웹 버전 행을 새 값으로 덮어쓴다. 행이 없으면 만든다. null 값은 그 버전을 미설정으로 되돌린다.
     * @param versions 규칙 검사를 마친 새 버전 쌍
     * @param updatedAt 저장 시각
     */
    fun save(
        versions: WebAppVersions,
        updatedAt: OffsetDateTime,
    )
}
