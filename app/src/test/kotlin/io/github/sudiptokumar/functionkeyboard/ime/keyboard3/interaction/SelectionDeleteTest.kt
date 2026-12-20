package io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SelectionDeleteTest : FunSpec({
    test("needs hold and travel") {
        SelectionDelete.isActive(-60f, 100, 54f) shouldBe false
        SelectionDelete.isActive(-60f, 250, 54f) shouldBe true
        SelectionDelete.isActive(-20f, 250, 54f) shouldBe false
    }
    test("steps sign and growth") {
        SelectionDelete.steps(-54f, 54f, 42f) shouldBe -1
        SelectionDelete.steps(-180f, 54f, 42f) shouldBe -4
        SelectionDelete.steps(96f, 54f, 42f) shouldBe 2
        SelectionDelete.steps(10f, 54f, 42f) shouldBe 0
    }
})
