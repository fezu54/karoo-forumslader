package org.happycode.karoo.forumslader.extension

internal data class FieldBounds(
    val widthDp: Float,
    val heightDp: Float,
    val configTextSize: Int,
    val isCompact: Boolean
)

internal sealed interface FieldContent {
    data class Numeric(val value: String, val unit: String = "") : FieldContent
    data class Label(val text: String) : FieldContent
}

internal data class BatteryFieldTextSizes(
    val digitSizeSp: Float,
    val unitSizeSp: Float,
    val rangeValueSizeSp: Float
)

internal class BatteryFieldTextSizer(private val bounds: FieldBounds) {

    private val halfWidthDp = ((bounds.widthDp - HORIZONTAL_OVERHEAD_DP) / 2f)
        .coerceAtLeast(MIN_HALF_WIDTH_DP)
    private val digitScale = if (bounds.isCompact) COMPACT_DIGIT_SCALE else WIDE_DIGIT_SCALE
    private val textScale = if (bounds.isCompact) COMPACT_TEXT_SCALE else WIDE_TEXT_SCALE
    private val maxDigitHeightSp = bounds.heightDp * DIGIT_HEIGHT_RATIO
    private val maxTextHeightSp = bounds.heightDp * TEXT_HEIGHT_RATIO

    fun calculate(level: FieldContent.Numeric, range: FieldContent): BatteryFieldTextSizes {
        val maxLeftDigitSp = maxNumericHalfSp(level)
        val maxRightDigitSp = when (range) {
            is FieldContent.Numeric -> maxNumericHalfSp(range)
            is FieldContent.Label -> Float.MAX_VALUE
        }
        val maxDigitWidthSp = minOf(maxLeftDigitSp, maxRightDigitSp)

        val digitSizeSp = minOf(bounds.configTextSize * digitScale, maxDigitHeightSp, maxDigitWidthSp)
            .coerceIn(MIN_DIGIT_SP, MAX_DIGIT_SP)
        val unitSizeSp = (digitSizeSp * UNIT_TO_DIGIT_RATIO).coerceIn(MIN_UNIT_SP, MAX_UNIT_SP)
        val rangeValueSizeSp = when (range) {
            is FieldContent.Numeric -> digitSizeSp
            is FieldContent.Label -> calculateLabelSizeSp(range)
        }

        return BatteryFieldTextSizes(digitSizeSp, unitSizeSp, rangeValueSizeSp)
    }

    private fun calculateLabelSizeSp(label: FieldContent.Label): Float {
        val labelLen = label.text.length.coerceAtLeast(1)
        val availableTextWidthDp = (halfWidthDp - PLAIN_OVERHEAD_DP).coerceAtLeast(MIN_AVAILABLE_WIDTH_DP)
        val maxTextWidthSp = availableTextWidthDp / (labelLen * TEXT_CHAR_EM)
        return minOf(bounds.configTextSize * textScale, maxTextHeightSp, maxTextWidthSp)
            .coerceIn(MIN_TEXT_SP, MAX_TEXT_SP)
    }

    private fun maxNumericHalfSp(content: FieldContent.Numeric): Float {
        val overhead = if (content.unit.isNotEmpty()) UNIT_MARGIN_OVERHEAD_DP else PLAIN_OVERHEAD_DP
        val availableWidthDp = (halfWidthDp - overhead).coerceAtLeast(MIN_AVAILABLE_WIDTH_DP)
        val valueEm = content.value.length * DIGIT_CHAR_EM
        val unitEm = content.unit.length * UNIT_CHAR_EM
        val proportionalSp = availableWidthDp / (valueEm + unitEm * UNIT_TO_DIGIT_RATIO).coerceAtLeast(DIGIT_CHAR_EM)
        if (content.unit.isEmpty() || proportionalSp * UNIT_TO_DIGIT_RATIO >= MIN_UNIT_SP) {
            return proportionalSp
        }
        val remainingForValueDp = (availableWidthDp - unitEm * MIN_UNIT_SP).coerceAtLeast(0f)
        return if (valueEm > 0f) remainingForValueDp / valueEm else proportionalSp
    }

    companion object {
        private const val HORIZONTAL_OVERHEAD_DP = 10f
        private const val MIN_HALF_WIDTH_DP = 20f
        private const val UNIT_MARGIN_OVERHEAD_DP = 4f
        private const val PLAIN_OVERHEAD_DP = 2f
        private const val MIN_AVAILABLE_WIDTH_DP = 16f

        private const val COMPACT_DIGIT_SCALE = 0.55f
        private const val WIDE_DIGIT_SCALE = 0.70f
        private const val COMPACT_TEXT_SCALE = 0.40f
        private const val WIDE_TEXT_SCALE = 0.50f

        private const val DIGIT_HEIGHT_RATIO = 0.52f
        private const val TEXT_HEIGHT_RATIO = 0.38f
        private const val DIGIT_CHAR_EM = 0.58f
        private const val UNIT_CHAR_EM = 0.68f
        private const val TEXT_CHAR_EM = 0.58f
        private const val UNIT_TO_DIGIT_RATIO = 0.5f

        private const val MIN_DIGIT_SP = 12f
        private const val MAX_DIGIT_SP = 40f
        private const val MIN_UNIT_SP = 9f
        private const val MAX_UNIT_SP = 20f
        private const val MIN_TEXT_SP = 10f
        private const val MAX_TEXT_SP = 22f
    }
}
