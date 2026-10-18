package kr.co.mate.mate_api.adapter.input.cli.deployment

import kr.co.mate.mate_api.adapter.out.deployment.CutoverProbeRuntimeCredentials
import kr.co.mate.mate_api.adapter.out.persistence.deployment.CutoverProbePersistenceAdapter
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeRequest
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeUseCase
import kr.co.mate.mate_api.application.service.deployment.CutoverProbeService
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicBoolean

/** Spring 밖에서 고정된 입력을 읽고 최종 JSON 또는 오류 코드 하나만 내보내는 유한 process다. */
internal object CutoverProbeCommand {
    private const val FLAG = "--mate-cutover-probe"
    private const val POLICY = "META-INF/mate/deployment-policy.json"

    /**
     * probe 형태의 오탈자도 일반 앱으로 흘러가지 않도록 판별한다.
     * @param args JVM이 전달한 앱 인자
     * @return probe 관련 문자열이 있으면 true이며 정확한 문법은 실행 경계에서 다시 검사한다
     */
    fun isProbeInvocation(args: Array<String>): Boolean = args.any { it.startsWith("--mate-cutover") }

    /**
     * SDK/JDBC 초기화 전에 출력을 격리하고 60초 안에 process를 종료한다. shutdown hook에 종료를 맡기지 않는다.
     * @param args 정확한 probe flag 하나여야 하는 원래 앱 인자
     * @return 정상 실행에서도 호출자에게 돌아오지 않는다
     */
    fun runProcess(args: Array<String>): Nothing {
        runLifecycle(
            args,
            System.`in`,
            System.out,
            System.err,
            armDeadline = { deadline ->
                // credential_process의 무한 wait와 stdin EOF 미전달도 같은 전체 예산으로 막는다.
                Thread({
                    Thread.sleep(60_000)
                    deadline()
                }, "cutover-probe-deadline").apply { isDaemon = true }.start()
            },
            terminate = { Runtime.getRuntime().halt(it) },
            useCase = {
                CutoverProbeService(CutoverProbePersistenceAdapter(credentials = { CutoverProbeRuntimeCredentials().load() }))
            },
        )
        // 마감 스레드가 최종 출력을 소유한 경우 그 종료를 기다린다.
        while (true) Thread.sleep(1000)
    }

    /**
     * 의존성의 출력을 격리하고 실행 완료와 마감 중 먼저 끝난 경로만 최종 출력·종료를 소유한다.
     * @param args 원래 앱 인자이며 정확한 probe flag 여부는 입력 경계에서 검사한다
     * @param input EOF까지 읽는 요청 스트림
     * @param output 격리 전에 보관한 최종 JSON 출력 스트림
     * @param error 격리 전에 보관한 고정 오류 코드 출력 스트림
     * @param armDeadline 입력을 읽기 전에 마감 신호를 등록하며 실제 process는 고정 60초를 사용한다
     * @param terminate 최종 출력을 flush한 뒤 한 번 호출하는 종료 요청; 예외를 응답으로 변환하지 않는다
     * @param policyBytes 후보 classpath의 내장 정책 공급자
     * @param useCase 입력·정책 검산 뒤 만드는 조회 경계
     */
    internal fun runLifecycle(
        args: Array<String>,
        input: InputStream,
        output: PrintStream,
        error: PrintStream,
        armDeadline: (() -> Unit) -> Unit,
        terminate: (Int) -> Unit,
        policyBytes: () -> ByteArray = ::embeddedPolicy,
        useCase: () -> CutoverProbeUseCase,
    ) {
        // SDK/JDBC 초기화가 최종 응답에 진단·비밀값을 섞지 못하게 먼저 격리한다.
        System.setOut(PrintStream(OutputStream.nullOutputStream()))
        System.setErr(PrintStream(OutputStream.nullOutputStream()))
        val finished = AtomicBoolean(false)
        val finish: (CutoverProbeResponse) -> Unit = { response ->
            // 늦은 결과·중복 마감은 출력과 종료를 다시 수행하지 않는다.
            if (finished.compareAndSet(false, true)) {
                output.print(response.stdout)
                error.print(response.stderr)
                output.flush()
                error.flush()
                terminate(response.exitCode)
            }
        }
        armDeadline { finish(CutoverProbeResponse(20, "", "${CutoverProbeError.CUTOVER_PROBE_TIMEOUT.name}\n")) }
        // 종료 요청은 execute의 오류 직렬화 밖에서 처리한다.
        finish(execute(args, input, policyBytes, useCase))
    }

    /**
     * 유한 입력을 해석한 뒤 use case를 수동 조립한다. 테스트는 여기의 의존성만 합성하며 CLI는 주입 인자가 없다.
     * @param args 고정 flag 하나
     * @param input EOF로 닫히는 최대 256바이트 JSON 한 줄
     * @param policyBytes 후보 JAR에 포함된 배포 정책을 읽는 공급자
     * @param useCase 입력과 정책 검산 후에만 만드는 조회 경계
     * @return 성공/busy는 exit 0과 한 줄 JSON, 실패는 exit 20과 고정 stderr 코드
     */
    fun execute(
        args: Array<String>,
        input: InputStream,
        policyBytes: () -> ByteArray,
        useCase: () -> CutoverProbeUseCase,
    ): CutoverProbeResponse =
        try {
            if (!args.contentEquals(arrayOf(FLAG))) fail(CutoverProbeError.CUTOVER_PROBE_INVALID_INPUT)
            // 크기·형식과 내장 정책을 먼저 확인하므로 잘못된 요청은 identity/DB에 접근하지 않는다.
            val request = parseRequest(input.readNBytes(257))
            val epoch = parsePolicy(policyBytes())
            if (request.toWriterEpoch != epoch) fail(CutoverProbeError.CUTOVER_PROBE_UNSUPPORTED_CONTRACT)
            val result = useCase().probe(request)
            if (result.request != request || result.incompatibleNonterminal < 0) {
                fail(CutoverProbeError.CUTOVER_PROBE_INTERNAL_FAILURE)
            }
            CutoverProbeResponse(
                0,
                "{\"schema\":1,\"from_writer_epoch\":${request.fromWriterEpoch}," +
                    "\"to_writer_epoch\":${request.toWriterEpoch},\"status\":\"${result.status}\"," +
                    "\"incompatible_nonterminal\":${result.incompatibleNonterminal}}\n",
                "",
            )
        } catch (failure: CutoverProbeFailure) {
            CutoverProbeResponse(20, "", "${failure.code.name}\n")
        } catch (_: Exception) {
            CutoverProbeResponse(20, "", "${CutoverProbeError.CUTOVER_PROBE_INTERNAL_FAILURE.name}\n")
        }

    /** 내장 정책의 누락/중복도 후보 계약이 없는 경우로 취급한다. */
    private fun embeddedPolicy(): ByteArray {
        val resources = javaClass.classLoader.getResources(POLICY).toList()
        if (resources.size != 1) fail(CutoverProbeError.CUTOVER_PROBE_UNSUPPORTED_CONTRACT)
        return resources.single().openStream().use { it.readBytes() }
    }

    /** 정수의 표현도 검산하므로 true, 문자열, 소수와 지수 표기는 epoch로 승격하지 않는다. */
    private fun parseRequest(bytes: ByteArray): CutoverProbeRequest {
        val code = CutoverProbeError.CUTOVER_PROBE_INVALID_INPUT
        val node = strictJson(bytes, setOf("schema", "from_writer_epoch", "to_writer_epoch"), code)
        if (integer(node, "schema", code) != 1) fail(code)
        return CutoverProbeRequest(integer(node, "from_writer_epoch", code), integer(node, "to_writer_epoch", code))
    }

    /** 내장 mode도 엄격히 검산하되 probe의 지원 세대 선택은 application 계약에 맡긴다. */
    private fun parsePolicy(bytes: ByteArray): Int {
        val code = CutoverProbeError.CUTOVER_PROBE_UNSUPPORTED_CONTRACT
        val node = strictJson(bytes, setOf("schema", "mode", "writer_epoch"), code, boundedLine = false)
        if (integer(node, "schema", code) != 1 || node["mode"].asString() !in setOf("rolling", "maintenance")) fail(code)
        return integer(node, "writer_epoch", code)
    }

    /** UTF-8·키·단일 JSON을 검산한다. boundedLine은 stdin에만 256바이트·한 줄 제한을 적용한다. */
    private fun strictJson(
        bytes: ByteArray,
        keys: Set<String>,
        code: CutoverProbeError,
        boundedLine: Boolean = true,
    ): JsonNode =
        try {
            if (boundedLine && bytes.size !in 1..256) fail(code)
            val text =
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
                    .removeSuffix("\n")
            if ('\uFEFF' in text || (boundedLine && ('\n' in text || '\r' in text))) fail(code)
            val mapper =
                JsonMapper
                    .builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build()
            val node = mapper.readTree(text)
            if (!node.isObject || node.propertyNames().toSet() != keys) fail(code)
            node
        } catch (_: Exception) {
            fail(code)
        }

    /** epoch/schema는 손실 없는 정수 0..65535만 받으며 변환으로 범위를 줄이지 않는다. */
    private fun integer(
        node: JsonNode,
        name: String,
        code: CutoverProbeError,
    ): Int {
        val value = node[name]
        if (!value.isIntegralNumber || !value.canConvertToInt() || value.intValue() !in 0..65535) fail(code)
        return value.intValue()
    }

    private fun fail(code: CutoverProbeError): Nothing = throw CutoverProbeFailure(code)
}

/** 출력 가능한 응답만 담고 원인 예외는 보관하지 않는 CLI 직렬화 결과다. */
internal data class CutoverProbeResponse(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)
