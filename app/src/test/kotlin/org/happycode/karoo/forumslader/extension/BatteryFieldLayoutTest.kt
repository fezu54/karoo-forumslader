package org.happycode.karoo.forumslader.extension

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.happycode.karoo.forumslader.R
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "300dpi")
class BatteryFieldLayoutTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `should not ellipsize two-digit range with route checkmark on Karoo 3 two-column layout`() {
        assertNoEllipsis(
            levelText = "65",
            levelUnitText = "%",
            rangeText = "65",
            rangeUnitText = "km ✓",
            isRangeNumeric = true
        )
    }

    @Test
    fun `should not ellipsize four-digit range with route checkmark on Karoo 3 two-column layout`() {
        assertNoEllipsis(
            levelText = "100",
            levelUnitText = "%",
            rangeText = "1200",
            rangeUnitText = "km ✓",
            isRangeNumeric = true
        )
    }

    @Test
    fun `should not ellipsize three-digit battery level with charging icon on Karoo 3 two-column layout`() {
        assertNoEllipsis(
            levelText = "100",
            levelUnitText = "⚡%",
            rangeText = "Laden",
            rangeUnitText = "",
            isRangeNumeric = false
        )
    }

    private fun assertNoEllipsis(
        levelText: String,
        levelUnitText: String,
        rangeText: String,
        rangeUnitText: String,
        isRangeNumeric: Boolean
    ) {
        // given
        val density = context.resources.displayMetrics.density
        val viewWidthDp = KAROO3_TWO_COLUMN_WIDTH_PX / density
        val viewHeightDp = KAROO3_TWO_COLUMN_HEIGHT_PX / density
        val sizes = BatteryFieldTextSizer.calculate(
            viewWidthDp = viewWidthDp,
            viewHeightDp = viewHeightDp,
            configTextSize = 44,
            isCompact = true,
            levelText = levelText,
            levelUnitText = levelUnitText,
            rangeText = rangeText,
            rangeUnitText = rangeUnitText,
            isRangeNumeric = isRangeNumeric
        )

        val root = LayoutInflater.from(context).inflate(R.layout.custom_data_field_battery, null)
        val levelValueView = root.findViewById<TextView>(R.id.battery_level_value)
        val levelUnitView = root.findViewById<TextView>(R.id.battery_level_unit)
        val rangeValueView = root.findViewById<TextView>(R.id.battery_range_value)
        val rangeUnitView = root.findViewById<TextView>(R.id.battery_range_unit)

        levelValueView.text = levelText
        levelValueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.digitSizeSp)
        levelUnitView.text = levelUnitText
        levelUnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)
        rangeValueView.text = rangeText
        rangeValueView.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            if (isRangeNumeric) sizes.digitSizeSp else sizes.textSizeSp
        )
        rangeUnitView.text = rangeUnitText
        rangeUnitView.visibility = if (rangeUnitText.isNotEmpty()) View.VISIBLE else View.GONE
        rangeUnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)

        // when
        val widthSpec = View.MeasureSpec.makeMeasureSpec(KAROO3_TWO_COLUMN_WIDTH_PX, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(KAROO3_TWO_COLUMN_HEIGHT_PX, View.MeasureSpec.EXACTLY)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, KAROO3_TWO_COLUMN_WIDTH_PX, KAROO3_TWO_COLUMN_HEIGHT_PX)

        // then
        assertEquals(0, levelValueView.layout.getEllipsisCount(0))
        assertEquals(0, levelUnitView.layout.getEllipsisCount(0))
        assertEquals(0, rangeValueView.layout.getEllipsisCount(0))
        if (rangeUnitText.isNotEmpty()) {
            assertEquals(0, rangeUnitView.layout.getEllipsisCount(0))
        }
    }

    companion object {
        private const val KAROO3_TWO_COLUMN_WIDTH_PX = 236
        private const val KAROO3_TWO_COLUMN_HEIGHT_PX = 105
    }
}
