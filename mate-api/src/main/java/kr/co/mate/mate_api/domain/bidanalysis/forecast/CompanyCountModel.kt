package kr.co.mate.mate_api.domain.bidanalysis.forecast

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 공고의 조건으로 몇 곳이 참여할지 짐작한다.
 *
 * 참여 수는 몇 배씩 차이 나므로 로그값으로 다룬다. 조건이 비슷한 지난 개찰을 다섯 가지로 묶어 평균하고, 묶음마다 얼마나 믿을지는
 * 최근 개찰을 맞혀 보며 정한다.
 */
internal class CompanyCountModel private constructor(
    private val means: CompanyCountMeans,
    private val weights: DoubleArray,
    private val deviations: Map<BidType, Double>,
) {
    /** @return 같은 업무의 지난 개찰이 없으면 null */
    fun predict(case: BidForecastCase): CompanyCountPrediction? =
        means.inputsOf(case)?.let { CompanyCountPrediction(it.dot(weights), deviations.getValue(case.bidType)) }

    /** 열린 순서대로 개찰을 모아 두고, 그때까지 모은 것으로 모델을 만든다. */
    class History {
        private class Sample(
            val case: BidForecastCase,
            val logCount: Double,
        )

        private val past = CompanyCountMeans()
        private val recent = ArrayDeque<Sample>()

        fun add(
            case: BidForecastCase,
            companyCount: Int,
        ) {
            recent += Sample(case, ln(companyCount + 1.0))
        }

        /**
         * 최근 개찰을 그보다 앞선 개찰의 평균으로 맞혀 보며 무게를 배운다. 아직 보지 않은 개찰을 맞히는 것과 같은 조건이다.
         * 최근 개찰은 날짜가 아니라 건수로 고른다. 개찰 결과는 몇 주 늦게 모이기도 해서, 날짜로 고르면 배울 것이 없는 날이 생긴다.
         *
         * @return 모은 개찰이 모자라거나, 앞선 개찰과 업무가 같은 최근 개찰이 모자라면 null
         */
        fun toModel(): CompanyCountModel? {
            val recentCount = minOf(MAXIMUM_RECENT, (past.size + recent.size) / 2)
            while (recent.size > recentCount) recent.removeFirst().let { past.add(it.case, it.logCount) }
            val answers = recent.mapNotNull { sample -> past.inputsOf(sample.case)?.let { sample to it } }
            if (answers.size < MINIMUM_RECENT) return null
            val weights = ridgeRegression(answers.map { (sample, inputs) -> inputs to sample.logCount })
            val errors = answers.map { (sample, inputs) -> sample.case.bidType to sample.logCount - inputs.dot(weights) }
            val all = past.copy()
            recent.forEach { all.add(it.case, it.logCount) }
            return CompanyCountModel(all, weights, BidType.entries.associateWith { deviationOf(it, errors) })
        }

        /** 업무마다의 오차 크기다. 맞혀 본 개찰이 적은 업무는 전체의 오차를 쓴다. */
        private fun deviationOf(
            bidType: BidType,
            errors: List<Pair<BidType, Double>>,
        ): Double {
            val ofType = errors.filter { it.first == bidType }.ifEmpty { errors }
            val values = (if (ofType.size < MINIMUM_ERRORS) errors else ofType).map { it.second }
            val mean = values.average()
            return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
        }

        private companion object {
            const val MAXIMUM_RECENT = 3_000
            const val MINIMUM_RECENT = 200
            const val MINIMUM_ERRORS = 30
        }
    }
}

/** 참여 수에 1을 더한 로그값이 정규분포를 따른다고 본 예측이다. */
internal class CompanyCountPrediction(
    private val mean: Double,
    private val deviation: Double,
) {
    /** @return 가운데로 짐작한 참여 수에서 표준편차의 [distance]배만큼 떨어진 참여 수 */
    fun companyCount(distance: Double = 0.0): Int = (exp(mean + distance * deviation) - 1).roundToInt().coerceAtLeast(1)

    /**
     * 참여 수가 구간마다 들 확률을 구한다.
     *
     * @param starts 구간마다의 가장 적은 참여 수. 1부터 커지는 순서다.
     * @return 합이 1인 확률
     */
    fun chances(starts: List<Int>): List<Double> {
        val below = listOf(0.0) + starts.drop(1).map { normalCumulative((ln(it + HALF_COMPANY) - mean) / deviation) } + 1.0
        return below.zipWithNext { from, to -> to - from }
    }

    /** 표준정규분포의 누적 확률을 오차 1억분의 8 안에서 구하는 Abramowitz·Stegun 26.2.17 근사식이다. */
    private fun normalCumulative(value: Double): Double {
        val t = 1 / (1 + 0.2316419 * abs(value))
        val series = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        val upperTail = exp(-value * value / 2) / sqrt(2 * PI) * series
        return if (value >= 0) 1 - upperTail else upperTail
    }

    private companion object {
        /** 참여 수는 정수이므로 구간의 경계를 두 정수의 가운데에 두고, 로그를 쓰려고 더한 1을 합친 값이다. */
        const val HALF_COMPANY = 0.5
    }
}

/** 조건이 비슷한 개찰끼리 묶은 참여 수의 평균이다. */
internal class CompanyCountMeans private constructor(
    private val groups: HashMap<String, Group>,
) {
    constructor() : this(HashMap())

    private data class Group(
        val sum: Double,
        val count: Int,
    ) {
        operator fun plus(other: Group) = Group(sum + other.sum, count + other.count)
    }

    var size = 0
        private set

    fun add(
        case: BidForecastCase,
        logCount: Double,
    ) {
        size++
        for (key in case.companyCountKeys() + case.bidType.name) groups.merge(key, Group(logCount, 1), Group::plus)
    }

    fun copy() = CompanyCountMeans(HashMap(groups))

    /** @return 회귀에 넣는 값. 개찰이 적은 묶음의 평균은 업무 전체의 평균 쪽으로 당긴다. 같은 업무의 개찰이 없으면 null이다. */
    fun inputsOf(case: BidForecastCase): DoubleArray? {
        val typeMean = groups[case.bidType.name]?.let { it.sum / it.count } ?: return null
        val inputs = mutableListOf<Double>()
        for (key in case.companyCountKeys()) {
            val group = groups[key] ?: EMPTY
            val mean = (group.sum + PRIOR_COUNT * typeMean) / (group.count + PRIOR_COUNT)
            inputs += mean
            inputs += (mean - typeMean) * group.count / (group.count + TRUSTED_COUNT)
        }
        val logAmount = log10(case.baseAmount)
        val isConstruction = (case.bidType == BidType.CONSTRUCTION).toDouble()
        val isService = (case.bidType == BidType.SERVICE).toDouble()
        inputs += listOf(logAmount, 1.0, (case.reservePriceRange == 2).toDouble(), case.hasAValue.toDouble())
        inputs += listOf(isConstruction, isConstruction * logAmount, isService, isService * logAmount)
        return inputs.toDoubleArray()
    }

    private fun Boolean.toDouble(): Double = if (this) 1.0 else 0.0

    private companion object {
        private val EMPTY = Group(0.0, 0)
        const val PRIOR_COUNT = 3.0
        const val TRUSTED_COUNT = 10.0
    }
}

private const val RIDGE = 5.0

internal fun DoubleArray.dot(other: DoubleArray): Double = indices.sumOf { this[it] * other[it] }

/**
 * 제곱 오차에 무게의 크기를 더한 값이 가장 작은 무게를 구한다. 서로 비슷한 입력이 많아도 무게가 튀지 않는다.
 *
 * @param answers 입력과 정답. 한 건 이상이고 입력의 크기가 모두 같다.
 */
internal fun ridgeRegression(answers: List<Pair<DoubleArray, Double>>): DoubleArray {
    val size = answers.first().first.size
    // 마지막 열이 오른쪽 값인 연립방정식을 세워 가우스 소거로 푼다.
    val matrix = Array(size) { row -> DoubleArray(size + 1).also { it[row] = RIDGE } }
    for ((inputs, answer) in answers) {
        for (row in 0 until size) {
            for (column in 0 until size) matrix[row][column] += inputs[row] * inputs[column]
            matrix[row][size] += inputs[row] * answer
        }
    }
    for (pivot in 0 until size) {
        val largest = (pivot until size).maxBy { abs(matrix[it][pivot]) }
        matrix[pivot] = matrix[largest].also { matrix[largest] = matrix[pivot] }
        for (row in 0 until size) {
            if (row == pivot) continue
            val factor = matrix[row][pivot] / matrix[pivot][pivot]
            for (column in pivot..size) matrix[row][column] -= factor * matrix[pivot][column]
        }
    }
    return DoubleArray(size) { matrix[it][size] / matrix[it][it] }
}
