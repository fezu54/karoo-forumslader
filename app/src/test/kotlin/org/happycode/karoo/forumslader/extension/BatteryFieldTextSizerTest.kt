package org.happycode.karoo.forumslader.extension

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe

class BatteryFieldTextSizerTest : ShouldSpec({

    val twoColumnBounds = FieldBounds(
        widthDp = 126f,
        heightDp = 56f,
        configTextSize = 44,
        isCompact = true
    )
    val twoColumnHalfWidthDp = (twoColumnBounds.widthDp - 10f) / 2f
    val twoColumnSizer = BatteryFieldTextSizer(twoColumnBounds)

    val compactSmallFontSizer = BatteryFieldTextSizer(
        twoColumnBounds.copy(configTextSize = 36)
    )
    val fullWidthSizer = BatteryFieldTextSizer(
        FieldBounds(
            widthDp = 256f,
            heightDp = 70f,
            configTextSize = 48,
            isCompact = false
        )
    )

    fun estimatedHalfWidthDp(content: FieldContent.Numeric, digitSizeSp: Float, unitSizeSp: Float): Float {
        val marginDp = if (content.unit.isNotEmpty()) 2f else 0f
        val valueWidthDp = content.value.length * digitSizeSp * 0.58f
        val unitWidthDp = content.unit.length * unitSizeSp * 0.68f
        return valueWidthDp + marginDp + unitWidthDp
    }

    should("fit two-digit battery and range with route suffix inside Karoo two-column half-cell") {
        // given
        val level = FieldContent.Numeric(value = "65", unit = "%")
        val range = FieldContent.Numeric(value = "65", unit = "km ✓")

        // when
        val sizes = twoColumnSizer.calculate(level, range)

        // then
        estimatedHalfWidthDp(range, sizes.digitSizeSp, sizes.unitSizeSp) shouldBeLessThanOrEqual twoColumnHalfWidthDp
        sizes.digitSizeSp shouldBeGreaterThanOrEqual 12f
        sizes.unitSizeSp shouldBeGreaterThanOrEqual 9f
        sizes.rangeValueSizeSp shouldBe sizes.digitSizeSp
    }

    should("shrink digit size when range has three or four digits on Karoo two-column layout") {
        // given
        val twoDigitRange = FieldContent.Numeric(value = "65", unit = "km ✓")
        val threeDigitRange = FieldContent.Numeric(value = "667", unit = "km ✓")
        val fourDigitRange = FieldContent.Numeric(value = "1200", unit = "km ✓")

        // when
        val twoDigitSizes = twoColumnSizer.calculate(
            level = FieldContent.Numeric(value = "65", unit = "%"),
            range = twoDigitRange
        )
        val threeDigitSizes = twoColumnSizer.calculate(
            level = FieldContent.Numeric(value = "85", unit = "%"),
            range = threeDigitRange
        )
        val fourDigitSizes = twoColumnSizer.calculate(
            level = FieldContent.Numeric(value = "100", unit = "%"),
            range = fourDigitRange
        )

        // then
        threeDigitSizes.digitSizeSp shouldBeLessThan twoDigitSizes.digitSizeSp
        fourDigitSizes.digitSizeSp shouldBeLessThan threeDigitSizes.digitSizeSp
        threeDigitSizes.rangeValueSizeSp shouldBe threeDigitSizes.digitSizeSp
        fourDigitSizes.rangeValueSizeSp shouldBe fourDigitSizes.digitSizeSp
        estimatedHalfWidthDp(threeDigitRange, threeDigitSizes.digitSizeSp, threeDigitSizes.unitSizeSp) shouldBeLessThanOrEqual twoColumnHalfWidthDp
        estimatedHalfWidthDp(fourDigitRange, fourDigitSizes.digitSizeSp, fourDigitSizes.unitSizeSp) shouldBeLessThanOrEqual twoColumnHalfWidthDp
    }

    should("fit three-digit battery level with charging icon inside Karoo two-column half-cell") {
        // given
        val level = FieldContent.Numeric(value = "100", unit = "⚡%")
        val range = FieldContent.Label("Laden")

        // when
        val sizes = twoColumnSizer.calculate(level, range)

        // then
        estimatedHalfWidthDp(level, sizes.digitSizeSp, sizes.unitSizeSp) shouldBeLessThanOrEqual twoColumnHalfWidthDp
        sizes.rangeValueSizeSp shouldBeGreaterThanOrEqual 10f
        sizes.rangeValueSizeSp shouldBeLessThanOrEqual 22f
    }

    should("allow larger digits on full-width Karoo data field") {
        // given
        val level = FieldContent.Numeric(value = "85", unit = "%")
        val range = FieldContent.Numeric(value = "120", unit = "km ✓")
        val compactSizes = compactSmallFontSizer.calculate(level, range)

        // when
        val fullWidthSizes = fullWidthSizer.calculate(level, range)

        // then
        fullWidthSizes.digitSizeSp shouldBeGreaterThan compactSizes.digitSizeSp
        fullWidthSizes.digitSizeSp shouldBeLessThanOrEqual 40f
        fullWidthSizes.unitSizeSp shouldBeLessThanOrEqual 20f
        fullWidthSizes.rangeValueSizeSp shouldBe fullWidthSizes.digitSizeSp
    }

    should("scale non-numeric status label to fit half-cell width") {
        // given
        val level = FieldContent.Numeric(value = "---", unit = "%")

        // when
        val shortLabelSizes = compactSmallFontSizer.calculate(level, FieldContent.Label("Voll"))
        val longLabelSizes = compactSmallFontSizer.calculate(level, FieldContent.Label("Berechne…"))

        // then
        longLabelSizes.rangeValueSizeSp shouldBeLessThan shortLabelSizes.rangeValueSizeSp
        longLabelSizes.rangeValueSizeSp shouldBeGreaterThanOrEqual 10f
        shortLabelSizes.rangeValueSizeSp shouldBeLessThanOrEqual 22f
    }

    should("keep battery level digit size unchanged when non-numeric status label grows") {
        // given
        val level = FieldContent.Numeric(value = "85", unit = "%")

        // when
        val shortLabelSizes = twoColumnSizer.calculate(level, FieldContent.Label("Voll"))
        val longLabelSizes = twoColumnSizer.calculate(level, FieldContent.Label("Berechne…"))

        // then
        longLabelSizes.digitSizeSp shouldBe shortLabelSizes.digitSizeSp
        longLabelSizes.rangeValueSizeSp shouldBeLessThan shortLabelSizes.rangeValueSizeSp
    }

    should("respect minimum sizes when bounds are narrow and numeric content has no unit") {
        // given
        val narrowSizer = BatteryFieldTextSizer(
            FieldBounds(widthDp = 20f, heightDp = 20f, configTextSize = 10, isCompact = true)
        )

        // when
        val sizes = narrowSizer.calculate(
            level = FieldContent.Numeric("100"),
            range = FieldContent.Numeric("9999")
        )

        // then
        sizes.digitSizeSp shouldBeGreaterThanOrEqual 12f
        sizes.unitSizeSp shouldBeGreaterThanOrEqual 9f
        sizes.rangeValueSizeSp shouldBe sizes.digitSizeSp
    }
})
