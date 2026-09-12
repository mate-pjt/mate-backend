package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import tools.jackson.databind.JsonNode
import java.security.MessageDigest

/** 원문 전체 문자열을 복제하지 않고 구조·크기를 제한하면서 원문 내용의 동일성을 계산한다. */
internal class NaraCollectionCoverageFingerprint {
    private var nodes = 0
    private var bytes = 0

    /**
     * 요청 조건과 응답을 합쳐 깊이 64, 노드 250,000, framed UTF-8 16MiB로 제한한다.
     * @param payload 동일성을 판단할 원본 응답이다.
     * @param request 크기 한도를 함께 적용할 원본 요청 조건이다.
     * @return 객체 필드 순서에 무관하고 배열 순서·값은 구별하는 SHA-256이다.
     * @throws MateException 한도 초과 시 수락 전에 NCC006으로 거절한다.
     */
    fun compute(
        payload: JsonNode,
        request: JsonNode,
    ): String {
        visit(request, MessageDigest.getInstance("SHA-256"), 0)
        val digest = MessageDigest.getInstance("SHA-256")
        visit(payload, digest, 0)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 컨테이너 크기와 깊이를 먼저 검사하여 정렬용 목록이나 깊은 호출 스택도 제한한다. */
    private fun visit(
        node: JsonNode,
        digest: MessageDigest,
        depth: Int,
    ) {
        nodes++
        if (depth > 64 || nodes > 250_000 || node.size() > 250_000) exceeded()
        when {
            node.isObject -> {
                add("OBJECT:${node.size()}", digest)
                node.properties().sortedBy { it.key }.forEach {
                    add(it.key, digest)
                    visit(it.value, digest, depth + 1)
                }
            }
            node.isArray -> {
                add("ARRAY:${node.size()}", digest)
                node.forEach { visit(it, digest, depth + 1) }
            }
            node.isString -> {
                add("STRING", digest)
                add(node.stringValue(), digest)
            }
            else -> {
                add("SCALAR", digest)
                add(node.toString(), digest)
            }
        }
    }

    /** 각 값의 byte 길이를 먼저 digest에 넣어 값 안의 구분자가 구조 경계로 해석되지 않게 한다. */
    private fun add(
        value: String,
        digest: MessageDigest,
    ) {
        if (value.length > 16_777_216 - bytes) exceeded()
        val encoded = value.toByteArray(Charsets.UTF_8)
        val prefix = "${encoded.size}:".toByteArray(Charsets.US_ASCII)
        bytes += encoded.size + prefix.size
        if (bytes > 16_777_216) exceeded()
        digest.update(prefix)
        digest.update(encoded)
    }

    private fun exceeded(): Nothing = throw MateException(NaraCollectionCoverageErrorCode.PAYLOAD_LIMIT_EXCEEDED)
}
