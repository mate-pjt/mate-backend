package kr.co.mate.mate_api.adapter.out.nara

import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLConnection

/** 나라장터 첨부파일 adapter가 사용할 URL connection 생성 경계다. */
fun interface NaraBidNoticeAttachmentConnectionFactory {
    /** URI에 대응하는 connection을 생성하며 연결 정책이나 자원 수명은 관리하지 않는다. */
    fun open(uri: URI): URLConnection
}

/** JVM URL handler를 사용하는 운영용 connection factory다. */
@Component
class DefaultNaraBidNoticeAttachmentConnectionFactory : NaraBidNoticeAttachmentConnectionFactory {
    override fun open(uri: URI): URLConnection = uri.toURL().openConnection()
}
