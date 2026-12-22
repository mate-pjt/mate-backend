package kr.co.mate.mate_api.domain.testfixture

/**
 * 가짜 증명서마다 바이트가 항상 같은 한 쪽짜리 PDF를 만든다.
 *
 * 서버는 업로드된 파일의 SHA-256으로 어떤 가짜 증명서인지 알아보므로, 만들 때마다 같은 바이트가 나와야 한다.
 * 그래서 시각·난수를 넣지 않고 기본 글꼴(Helvetica)로 ASCII 문구만 쓴다. 한글 시나리오 설명은 목록 API에서 본다.
 */
internal object TestFixtureCertificatePdf {
    /**
     * 증명서 식별자와 사업자번호가 보이는 PDF를 만든다.
     *
     * @param certificate PDF로 만들 가짜 증명서
     * @return 같은 증명서면 항상 같은 PDF 바이트
     */
    fun render(certificate: TestFixtureCertificate): ByteArray {
        val number = certificate.businessNumber
        val lines =
            listOf(
                "MATE TEST FIXTURE CERTIFICATE",
                "NOT A REAL DOCUMENT - TEST SERVER ONLY",
                "Certificate ID: ${certificate.certificateId}",
                "Business number: ${number.substring(0, 3)}-${number.substring(3, 5)}-${number.substring(5)}",
            )
        // 한 줄씩 아래로 내려가며 문구를 찍는 페이지 내용(content stream)이다.
        val content =
            buildString {
                append("BT /F1 14 Tf 72 760 Td 20 TL\n")
                lines.forEach { append("(").append(it.escapePdfText()).append(") Tj T*\n") }
                append("ET\n")
            }
        val objects =
            listOf(
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
                "<< /Length ${content.length} >>\nstream\n${content}endstream",
            )
        // 각 객체의 시작 위치(byte offset)를 모아 PDF 끝의 위치표(xref)를 만든다. 내용이 ASCII라 글자 수가 곧 바이트 수다.
        val body = StringBuilder("%PDF-1.4\n")
        val offsets =
            objects.mapIndexed { index, value ->
                val offset = body.length
                body.append("${index + 1} 0 obj\n").append(value).append("\nendobj\n")
                offset
            }
        val xrefOffset = body.length
        body.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { body.append("%010d 00000 n \n".format(it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return body.toString().toByteArray(Charsets.US_ASCII)
    }

    /** PDF 문자열 안에서 특별한 뜻을 가진 괄호와 역슬래시를 글자 그대로 찍히게 바꾼다. */
    private fun String.escapePdfText(): String = replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
}
