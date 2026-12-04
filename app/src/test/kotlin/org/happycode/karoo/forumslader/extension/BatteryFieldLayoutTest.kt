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
    fun `should not ellipsize two-digit range with route checkmark on Karoo two-column layout`() {
        assertNoEllipsis(
            level = FieldContent.Numeric(value = "65", unit = "%"),
            range = FieldContent.Numeric(value = "65", unit = "km ✓")
        )
    }

    @Test
    fun `should not ellipsize four-digit range with route checkmark on Karoo two-column layout`() {
        assertNoEllipsis(
            level = FieldContent.Numeric(value = "100", unit = "%"),
            range = FieldContent.Numeric(value = "1200", unit = "km ✓")
        )
    }

    @Test
    fun `should not ellipsize three-digit battery level with charging icon on Karoo two-column layout`() {
        assertNoEllipsis(
            level = FieldContent.Numeric(value = "100", unit = "⚡%"),
            range = FieldContent.Label("Laden")
        )
    }

    private fun assertNoEllipsis(
        level: FieldContent.Numeric,
        range: FieldContent
    ) {
        // given
        val density = context.resources.displayMetrics.density
        val sizer = BatteryFieldTextSizer(
            FieldBounds(
                widthDp = KAROO_TWO_COLUMN_WIDTH_PX / density,
                heightDp = KAROO_TWO_COLUMN_HEIGHT_PX / density,
                configTextSize = 44,
                isCompact = true
            )
        )
        val sizes = sizer.calculate(level, range)

        val root = LayoutInflater.from(context).inflate(R.layout.custom_data_field_battery, null)
        val levelValueView = root.findViewById<TextView>(R.id.battery_level_value)
        val levelUnitView = root.findViewById<TextView>(R.id.battery_level_unit)
        val rangeValueView = root.findViewById<TextView>(R.id.battery_range_value)
        val rangeUnitView = root.findViewById<TextView>(R.id.battery_range_unit)

        levelValueView.text = level.value
        levelValueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.digitSizeSp)
        levelUnitView.text = level.unit
        levelUnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)
        rangeValueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.rangeValueSizeSp)
        rangeUnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)

        when (range) {
            is FieldContent.Numeric -> {
                rangeValueView.text = range.value
                rangeUnitView.text = range.unit
                rangeUnitView.visibility = if (range.unit.isNotEmpty()) View.VISIBLE else View.GONE
            }
            is FieldContent.Label -> {
                rangeValueView.text = range.text
                rangeUnitView.text = ""
                rangeUnitView.visibility = View.GONE
            }
        }

        // when
        val widthSpec = View.MeasureSpec.makeMeasureSpec(KAROO_TWO_COLUMN_WIDTH_PX, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(KAROO_TWO_COLUMN_HEIGHT_PX, View.MeasureSpec.EXACTLY)
        root.measure(widthSpec, heightSpec)
        root.layout(0, 0, KAROO_TWO_COLUMN_WIDTH_PX, KAROO_TWO_COLUMN_HEIGHT_PX)

        // then
        assertEquals(0, levelValueView.layout.getEllipsisCount(0))
        assertEquals(0, levelUnitView.layout.getEllipsisCount(0))
        assertEquals(0, rangeValueView.layout.getEllipsisCount(0))
        if (range is FieldContent.Numeric && range.unit.isNotEmpty()) {
            assertEquals(0, rangeUnitView.layout.getEllipsisCount(0))
        }
    }

    companion object {
        private const val KAROO_TWO_COLUMN_WIDTH_PX = 236
        private const val KAROO_TWO_COLUMN_HEIGHT_PX = 105
    }
}
