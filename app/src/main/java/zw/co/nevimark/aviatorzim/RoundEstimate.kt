package zw.co.nevimark.aviatorzim

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/** Descriptive statistics for completed historical rounds only; never a forecast. */
object RoundEstimate {
    const val MAX_RECORDS = 5000
    private const val WINDOW = 200

    fun parse(raw: String): List<Double> = raw.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        val token = line.substringAfter("|", "").trim().removeSuffix("x").removeSuffix("X")
        if (token.contains('.') || token.contains(',')) {
            token.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 1.0 && it.isFinite() && it <= 10000.0 }
        } else {
            val digits = token.filter { it.isDigit() }
            if (digits.length == 4 && digits.startsWith("0")) {
                (digits.substring(1, 2) + "." + digits.substring(2)).toDoubleOrNull()
                    ?.takeIf { it >= 1.0 && it.isFinite() && it <= 10000.0 }
            } else null
        }
    }.toList()

    private fun percentile(sorted: List<Double>, p: Double): Double {
        val index = ((sorted.size - 1) * p).coerceIn(0.0, (sorted.size - 1).toDouble())
        val lo = floor(index).toInt()
        val hi = ceil(index).toInt()
        if (lo == hi) return sorted[lo]
        val fraction = index - lo
        return sorted[lo] * (1.0 - fraction) + sorted[hi] * fraction
    }

    fun display(raw: String): String {
        val values = parse(raw).take(WINDOW)
        if (values.size < 30) return "\n\nRECENT-ROUND SUMMARY\nCollecting baseline: " + values.size + "/30 clear readings.\nPast rounds cannot reliably predict the next result."
        val sorted = values.sorted()
        val median = percentile(sorted, 0.50)
        val q1 = percentile(sorted, 0.25)
        val q3 = percentile(sorted, 0.75)
        val above2 = values.count { it >= 2.0 } * 100.0 / values.size
        val above5 = values.count { it >= 5.0 } * 100.0 / values.size
        return String.format(Locale.US,
            "\n\nRECENT-ROUND SUMMARY (last %d clear rounds)\nMedian: %.2fx\nMiddle 50%% of past results: %.2fx–%.2fx\nPast rounds at 2x+: %.1f%% | at 5x+: %.1f%%\nDescriptive history only; not a forecast.",
            values.size, median, q1, q3, above2, above5)
    }

    fun notificationText(raw: String): String {
        val values = parse(raw).take(WINDOW)
        if (values.size < 30) return "Building history: " + values.size + "/30 clear rounds"
        val sorted = values.sorted()
        return String.format(Locale.US, "Reference median %.2fx | historical range %.2f–%.2fx",
            percentile(sorted, 0.50), percentile(sorted, 0.25), percentile(sorted, 0.75))
    }
    fun floatingEstimateText(raw: String): String {
        val values = parse(raw).take(WINDOW)
        if (values.size < 30) return "AVIATOR ZIM\\nCollecting estimate data…"
        val sorted = values.sorted()
        val median = percentile(sorted, 0.50)
        return String.format(Locale.US, "AVIATOR ZIM\\n~%.2fx\\nESTIMATE ONLY", median)
    }

    fun referenceEstimate(raw: String): String {
        val values = parse(raw).take(WINDOW)
        if (values.size < 30) return "Collecting estimate…"
        val sorted = values.sorted()
        return String.format(Locale.US, "REFERENCE ESTIMATE  %.2fx\\nNot a next-round prediction",
            percentile(sorted, 0.50))
    }

}
