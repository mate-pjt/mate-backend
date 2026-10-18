package kr.co.mate.mate_api.adapter.input.cli.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeRequest
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeResult
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeUseCase
import kr.co.mate.mate_api.dispatchApplication
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Isolated("process lifecycle replaces System streams")
class CutoverProbeCommandTest {
    private val policy = """{"schema":1,"mode":"maintenance","writer_epoch":1}""".toByteArray()
    private val request = """{"schema":1,"from_writer_epoch":0,"to_writer_epoch":1}"""

    @Test
    fun validInputReturnsOneJsonLineAndNoDiagnostics() {
        val result = execute(request) { CutoverProbeUseCase { CutoverProbeResult(it, 7) } }
        assertThat(result.exitCode).isZero()
        assertThat(result.stderr).isEmpty()
        assertThat(result.stdout).isEqualTo(
            """{"schema":1,"from_writer_epoch":0,"to_writer_epoch":1,"status":"busy","incompatible_nonterminal":7}""" + "\n",
        )
    }

    @Test
    fun sourcePolicyFormattingDoesNotInheritTheStdinLineAndSizeLimit() {
        val formatted = "{\n  \"schema\":1,\n  \"mode\":\"maintenance\",\n  \"writer_epoch\":1\n}" + " ".repeat(256)
        val response =
            CutoverProbeCommand.execute(arrayOf("--mate-cutover-probe"), request.byteInputStream(), { formatted.toByteArray() }) {
                CutoverProbeUseCase { CutoverProbeResult(it, 0) }
            }
        assertThat(response.exitCode).isZero()
        assertThat(response.stderr).isEmpty()
    }

    @Test
    fun malformedInputNeverInitializesExternalDependencies() {
        val invalid =
            listOf(
                "",
                "{}",
                request + "{}",
                request + "\n\n",
                request + " ".repeat(256),
                request.replace("\"schema\":1", "\"schema\":true"),
                request.replace("\"schema\":1", "\"schema\":1,\"schema\":1"),
                request.replace("\"schema\":1", "\"schema\":1,\"sql\":\"SELECT 1\""),
                request.replace("\"from_writer_epoch\":0", "\"from_writer_epoch\":-1"),
                request.replace("\"from_writer_epoch\":0", "\"from_writer_epoch\":65536"),
                request.replace("\"from_writer_epoch\":0", "\"from_writer_epoch\":0.0"),
                request.replace("\"from_writer_epoch\":0", "\"from_writer_epoch\":0e0"),
                request.replace("\"to_writer_epoch\":1", "\"to_writer_epoch\":\"1\""),
                "\uFEFF" + request,
            )
        invalid.forEach { value ->
            val result = execute(value) { error("must not initialize") }
            assertThat(result).describedAs(value).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INVALID_INPUT\n"))
        }
        val brokenUtf8 =
            CutoverProbeCommand.execute(arrayOf("--mate-cutover-probe"), byteArrayOf(0xFF.toByte()).inputStream(), {
                policy
            }) { error("unreachable") }
        assertThat(brokenUtf8.stderr).isEqualTo("CUTOVER_PROBE_INVALID_INPUT\n")
    }

    @Test
    fun malformedOrMismatchedPolicyAndExtraArgumentsAreRejectedBeforeWiring() {
        for (invalid in listOf(
            "{}",
            "{",
            policy.decodeToString().replace("maintenance", "unknown"),
            policy.decodeToString().replace("writer_epoch\":1", "writer_epoch\":0"),
            policy.decodeToString().replace("schema\":1", "schema\":1.0"),
        )) {
            val result =
                CutoverProbeCommand.execute(arrayOf("--mate-cutover-probe"), request.byteInputStream(), {
                    invalid.toByteArray()
                }) { error("unreachable") }
            assertThat(result.stderr).isEqualTo("CUTOVER_PROBE_UNSUPPORTED_CONTRACT\n")
        }
        for (args in listOf(
            arrayOf("--mate-cutover-probe=true"),
            arrayOf("--mate-cutover-prob"),
            arrayOf("--mate-cutover-probe", "--spring.profiles.active=prod"),
        )) {
            assertThat(CutoverProbeCommand.isProbeInvocation(args)).isTrue()
            val result = CutoverProbeCommand.execute(args, request.byteInputStream(), { policy }) { error("unreachable") }
            assertThat(result.stderr).isEqualTo("CUTOVER_PROBE_INVALID_INPUT\n")
        }
    }

    @Test
    fun originalCauseAndCanaryNeverAppearInResponse() {
        val canary = "password=canary-private-raw-token"
        val unknown = execute(request) { throw IllegalStateException(canary) }
        assertThat(unknown).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INTERNAL_FAILURE\n"))
        val known = execute(request) { throw CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE) }
        assertThat(known).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_DATABASE_UNAVAILABLE\n"))
    }

    @Test
    fun ordinaryApplicationArgumentsArePassedToStarterExactlyOnce() {
        val args = arrayOf("--spring.profiles.active=local", "--spring.application.name=mate-cutover-ordinary-app")
        var calls = 0
        dispatchApplication(args) {
            assertThat(it).isSameAs(args)
            calls++
        }
        assertThat(calls).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(ints = [255, 256, 257])
    fun execute_byteLimit_includesTheFinalNewline(size: Int) {
        val input = request + " ".repeat(size - request.length - 1) + "\n"
        var calls = 0
        val result =
            execute(input) {
                calls++
                CutoverProbeUseCase { CutoverProbeResult(it, 0) }
            }
        assertThat(input.toByteArray()).hasSize(size)
        if (size <= 256) {
            assertThat(calls).isEqualTo(1)
            assertThat(result).isEqualTo(
                CutoverProbeResponse(
                    0,
                    "{\"schema\":1,\"from_writer_epoch\":0,\"to_writer_epoch\":1,\"status\":\"safe\",\"incompatible_nonterminal\":0}\n",
                    "",
                ),
            )
        } else {
            assertThat(calls).isZero()
            assertThat(result).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INVALID_INPUT\n"))
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["null", "[]", "1", "{}\n{}", "\r", "true"])
    fun execute_nonObjectOrMultipleLines_rejectsBeforeReadingPolicy(value: String) {
        var policyReads = 0
        var wires = 0
        val result =
            CutoverProbeCommand.execute(arrayOf("--mate-cutover-probe"), value.byteInputStream(), {
                policyReads++
                policy
            }) {
                wires++
                CutoverProbeUseCase { CutoverProbeResult(it, 0) }
            }
        assertThat(result).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INVALID_INPUT\n"))
        assertThat(policyReads).isZero()
        assertThat(wires).isZero()
    }

    @ParameterizedTest
    @ValueSource(longs = [0L, Long.MAX_VALUE])
    fun execute_countBoundaries_preservesExactIntegerAndSameEpoch(count: Long) {
        val sameEpoch = request.replace("from_writer_epoch\":0", "from_writer_epoch\":1")
        val result = execute(sameEpoch) { CutoverProbeUseCase { CutoverProbeResult(it, count) } }
        val status = if (count == 0L) "safe" else "busy"
        assertThat(result).isEqualTo(
            CutoverProbeResponse(
                0,
                "{\"schema\":1,\"from_writer_epoch\":1,\"to_writer_epoch\":1,\"status\":\"$status\",\"incompatible_nonterminal\":$count}\n",
                "",
            ),
        )
    }

    @Test
    fun execute_responsePairMismatch_rejectsSuccessOutput() {
        val result = execute(request) { CutoverProbeUseCase { CutoverProbeResult(CutoverProbeRequest(1, 1), 0) } }
        assertThat(result).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INTERNAL_FAILURE\n"))
    }

    @Test
    fun execute_negativeResponseCount_rejectsSuccessOutput() {
        val result = execute(request) { CutoverProbeUseCase { CutoverProbeResult(it, -1) } }
        assertThat(result).isEqualTo(CutoverProbeResponse(20, "", "CUTOVER_PROBE_INTERNAL_FAILURE\n"))
    }

    @ParameterizedTest
    @ValueSource(longs = [0L, 7L])
    fun lifecycleWritesAndFlushesOnceThenIgnoresLateDeadline(count: Long) =
        withProcess { process ->
            process.run {
                System.out.println("internal-output-canary")
                System.err.println("internal-error-canary")
                CutoverProbeResult(it, count)
            }
            process.deadline()
            process.deadline()
            val status = if (count == 0L) "safe" else "busy"
            assertThat(process.stdout()).isEqualTo(
                "{\"schema\":1,\"from_writer_epoch\":0,\"to_writer_epoch\":1,\"status\":\"$status\",\"incompatible_nonterminal\":$count}\n",
            )
            assertThat(process.stderr()).isEmpty()
            process.assertTermination(0)
        }

    @Test
    fun lifecycleSanitizesKnownAndUnknownFailures() {
        listOf(
            CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE) to "CUTOVER_PROBE_DATABASE_UNAVAILABLE",
            IllegalStateException("internal-error-canary") to "CUTOVER_PROBE_INTERNAL_FAILURE",
        ).forEach { (failure, code) ->
            withProcess { process ->
                process.run { throw failure }
                process.deadline()
                assertThat(process.stdout()).isEmpty()
                assertThat(process.stderr()).isEqualTo("$code\n")
                process.assertTermination(20)
            }
        }
    }

    @Test
    fun lifecycleDoesNotSerializeATerminalCallbackException() =
        withProcess { process ->
            val signal = IllegalStateException("terminal-signal")
            assertThatThrownBy {
                process.run(terminate = { throw signal }) { CutoverProbeResult(it, 0) }
            }.isSameAs(signal)
            val output = process.stdout()
            process.deadline()
            assertThat(process.stdout()).isEqualTo(output).contains("\"status\":\"safe\"")
            assertThat(process.stderr()).isEmpty()
            process.assertTermination(0)
        }

    @Test
    fun lifecycleDeadlineOwnsOutputWhileWaitingForEof() =
        withProcess { process ->
            val reading = CountDownLatch(1)
            val release = CountDownLatch(1)
            val input =
                object : InputStream() {
                    override fun read(): Int {
                        reading.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        return -1
                    }
                }
            val executor = Executors.newSingleThreadExecutor()
            try {
                val running = executor.submit { process.run(input) { error("EOF must fail before dependencies") } }
                assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue()
                process.deadline()
                assertThat(process.stderr()).isEqualTo("CUTOVER_PROBE_TIMEOUT\n")
                release.countDown()
                running.get(10, TimeUnit.SECONDS)
                assertThat(process.stdout()).isEmpty()
                assertThat(process.stderr()).isEqualTo("CUTOVER_PROBE_TIMEOUT\n")
                process.assertTermination(20)
            } finally {
                release.countDown()
                executor.shutdownNow()
                check(executor.awaitTermination(10, TimeUnit.SECONDS))
            }
        }

    @Test
    fun lifecycleDeadlineIgnoresLateSuccessfulWork() =
        withProcess { process ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val executor = Executors.newSingleThreadExecutor()
            try {
                val running =
                    executor.submit {
                        process.run {
                            entered.countDown()
                            check(release.await(10, TimeUnit.SECONDS))
                            CutoverProbeResult(it, 0)
                        }
                    }
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue()
                process.deadline()
                process.assertTermination(20)
                release.countDown()
                running.get(10, TimeUnit.SECONDS)
                assertThat(process.stdout()).isEmpty()
                assertThat(process.stderr()).isEqualTo("CUTOVER_PROBE_TIMEOUT\n")
                process.assertTermination(20)
            } finally {
                release.countDown()
                executor.shutdownNow()
                check(executor.awaitTermination(10, TimeUnit.SECONDS))
            }
        }

    @Test
    fun lifecycleConcurrentCompletionAndDeadlineHaveOneWinner() =
        withProcess { process ->
            val entered = CountDownLatch(1)
            val ready = CountDownLatch(2)
            val release = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val running =
                    executor.submit {
                        process.run {
                            entered.countDown()
                            ready.countDown()
                            check(release.await(10, TimeUnit.SECONDS))
                            CutoverProbeResult(it, 0)
                        }
                    }
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue()
                val timingOut =
                    executor.submit {
                        ready.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        process.deadline()
                    }
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
                release.countDown()
                running.get(10, TimeUnit.SECONDS)
                timingOut.get(10, TimeUnit.SECONDS)
                if (process.exits.single() == 0) {
                    assertThat(process.stdout()).contains("\"status\":\"safe\"").endsWith("}\n")
                    assertThat(process.stderr()).isEmpty()
                    process.assertTermination(0)
                } else {
                    assertThat(process.stdout()).isEmpty()
                    assertThat(process.stderr()).isEqualTo("CUTOVER_PROBE_TIMEOUT\n")
                    process.assertTermination(20)
                }
            } finally {
                release.countDown()
                executor.shutdownNow()
                check(executor.awaitTermination(10, TimeUnit.SECONDS))
            }
        }

    private fun withProcess(test: (ProcessHarness) -> Unit) {
        val originalOut = System.out
        val originalErr = System.err
        try {
            test(ProcessHarness())
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }
    }

    private inner class ProcessHarness {
        private val outputBytes = ByteArrayOutputStream()
        private val errorBytes = ByteArrayOutputStream()
        private val output = FlushCountingStream(outputBytes)
        private val error = FlushCountingStream(errorBytes)
        val exits: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        lateinit var deadline: () -> Unit

        fun run(
            input: InputStream = request.byteInputStream(),
            terminate: (Int) -> Unit = {},
            probe: (CutoverProbeRequest) -> CutoverProbeResult,
        ) {
            CutoverProbeCommand.runLifecycle(
                arrayOf("--mate-cutover-probe"),
                input,
                output,
                error,
                armDeadline = { deadline = it },
                terminate = { code ->
                    exits.add(code)
                    terminate(code)
                },
                useCase = { CutoverProbeUseCase { probe(it) } },
            )
        }

        fun stdout(): String = outputBytes.toString(Charsets.UTF_8)

        fun stderr(): String = errorBytes.toString(Charsets.UTF_8)

        fun assertTermination(code: Int) {
            assertThat(exits).containsExactly(code)
            assertThat(output.flushes.get()).isEqualTo(1)
            assertThat(error.flushes.get()).isEqualTo(1)
        }
    }

    private class FlushCountingStream(
        bytes: ByteArrayOutputStream,
    ) : PrintStream(bytes) {
        val flushes = AtomicInteger()

        override fun flush() {
            flushes.incrementAndGet()
            super.flush()
        }
    }

    private fun execute(
        value: String,
        useCase: () -> CutoverProbeUseCase,
    ): CutoverProbeResponse = CutoverProbeCommand.execute(arrayOf("--mate-cutover-probe"), value.byteInputStream(), { policy }, useCase)
}
