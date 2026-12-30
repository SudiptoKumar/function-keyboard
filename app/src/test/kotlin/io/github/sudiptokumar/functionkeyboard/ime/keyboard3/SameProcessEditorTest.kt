package io.github.sudiptokumar.functionkeyboard.ime.keyboard3

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SameProcessEditorTest : FunSpec({
    test("own package and build suffixes are same-process") {
        SameProcessEditor.isOwnPackage(
            "io.github.sudiptokumar.functionkeyboard",
        ) shouldBe true
        SameProcessEditor.isOwnPackage(
            "io.github.sudiptokumar.functionkeyboard.debug",
        ) shouldBe true
        SameProcessEditor.isOwnPackage(
            "io.github.sudiptokumar.functionkeyboard.beta",
        ) shouldBe true
    }
    test("other apps and null are not same-process") {
        SameProcessEditor.isOwnPackage("com.termux") shouldBe false
        SameProcessEditor.isOwnPackage(
            "io.github.sudiptokumar.functionkeyboard2",
        ) shouldBe false
        SameProcessEditor.isOwnPackage(null) shouldBe false
    }
})
