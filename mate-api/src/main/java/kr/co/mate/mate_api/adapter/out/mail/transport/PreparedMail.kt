package kr.co.mate.mate_api.adapter.out.mail.transport

/** MIME 작성기가 같은 입력으로 확정한 단일 수신처와 메일 bytes다. 진단 문자열에 내용을 노출하지 않는다. */
class PreparedMail internal constructor(
    val from: String,
    val recipient: String,
    mimeBytes: ByteArray,
) {
    private val encoded = mimeBytes.copyOf()
    val sizeBytes: Long = encoded.size.toLong()

    /**
     * @return 크기 검사 당시의 전체 MIME 복사본. 전송 구현이 배열을 변경해도 보관된 메일은 바뀌지 않는다.
     */
    fun copyMimeBytes(): ByteArray = encoded.copyOf()

    /** @return 발신·수신 주소와 본문 대신 항상 같은 비노출 문구를 반환한다. */
    override fun toString(): String = "PreparedMail(content=[REDACTED])"
}
