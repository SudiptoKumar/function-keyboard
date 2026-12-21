package io.github.sudiptokumar.functionkeyboard.ime.window

import androidx.compose.ui.unit.dp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs

class ImeWindowGeometryMigrationTest : FunSpec({
    test("old stored config scales height once and gains twin padding") {
        val old = ImeWindowConfig(
            mode = ImeWindowMode.FIXED,
            fixedProps = mapOf(
                ImeWindowMode.Fixed.NORMAL to ImeWindowProps.Fixed(227.5.dp, 0.dp, 0.dp, 0.dp),
            ),
            floatingProps = mapOf(
                ImeWindowMode.Floating.NORMAL to ImeWindowProps.Floating(192.5.dp, 250.dp, 60.dp, 60.dp),
            ),
        )
        val migrated = old.migratedToTwinGeometry()
        migrated.geometryVersion shouldBe 2
        abs(migrated.fixedProps.getValue(ImeWindowMode.Fixed.NORMAL).keyboardHeight.value - 200.43f) shouldBeLessThan 0.01f
        migrated.fixedProps.getValue(ImeWindowMode.Fixed.NORMAL).paddingLeft shouldBe 2.5.dp
        migrated.fixedProps.getValue(ImeWindowMode.Fixed.NORMAL).paddingRight shouldBe 2.5.dp
        migrated.fixedProps.getValue(ImeWindowMode.Fixed.NORMAL).paddingBottom shouldBe 5.dp
        abs(migrated.floatingProps.getValue(ImeWindowMode.Floating.NORMAL).keyboardHeight.value - 169.59f) shouldBeLessThan 0.01f
        // Idempotent: a second pass must not shrink again.
        migrated.migratedToTwinGeometry() shouldBe migrated
    }

    test("custom resize ratio is preserved by migration") {
        val old = ImeWindowConfig(
            mode = ImeWindowMode.FIXED,
            fixedProps = mapOf(
                // 1.2x the old default height, custom padding kept.
                ImeWindowMode.Fixed.NORMAL to ImeWindowProps.Fixed(273.dp, 10.dp, 10.dp, 20.dp),
            ),
        )
        val migrated = old.migratedToTwinGeometry()
        val props = migrated.fixedProps.getValue(ImeWindowMode.Fixed.NORMAL)
        // 273 * 0.881 = 240.5, still 1.2x the new 200.4 default.
        abs(props.keyboardHeight.value / 200.43f - 1.2f) shouldBeLessThan 0.01f
        props.paddingLeft shouldBe 10.dp
        props.paddingRight shouldBe 10.dp
    }
})
