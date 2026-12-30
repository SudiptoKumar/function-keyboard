# k3lp 0.1.0 emitText code-path proof

Checked 2026-12-30 against the pinned release artifact on Maven
Central (the same bytes Gradle resolves; no snapshot repository):

- `org.k3lp:k3lp-core:0.1.0` jar SHA-256
  `c4ccf6be728cbef21b88ce384478265e33ba6d175cea677b7695db18f35bff9e`
- `org.k3lp:k3lp-core:0.1.0` sources jar SHA-256
  `d737e5cca5254137fbdd1e1b7fbf887b87b346db434516e1934faae717b6014c`

## What the 0.1.0 sources say

`commonMain/org/k3lp/runtime/K3Editor.kt` in the sources jar:
the `K3Editor` interface has exactly two methods, `replaceText`
and `setComposition`. There is no `replaceSelection` in k3lp
0.1.0 (the snapshot this app used before had one; the release
removed it).

`commonMain/org/k3lp/runtime/K3InputMethod.kt`:
`UpdateStateScope.emitText` (line 118) updates the content model
and calls `state.editor.replaceText(range, text, newSelection,
newComposition)` in both branches (selection collapsed or not,
lines 136 and 158). `emitBackspace` does the same (lines 194,
216). So the library path is `emitText -> K3Editor.replaceText`,
never `replaceSelection`.

## This app's path on top of it

- `ImeController.UpdateStateScope.emitText` intercepts separators
  for autocorrect first: `tryAutocorrect` ->
  `replaceWordBeforeCursor` -> `ImeEditor.replaceSelection`
  (word length 0) or `ImeEditor.replaceRangeCommit` (normal
  autocorrect/suggestion commit). `replaceSelection` here is this
  app's own open method on `ImeEditor`, not a k3lp override.
- Every other typed character goes to `super.emitText`, the k3lp
  0.1.0 path above, landing in `ImeEditor.replaceText`: API 34+
  uses `InputConnection.replaceText`, API <34 uses
  `setSelection` + `commitText`, both after
  `finishComposingText` inside one batch edit.

## Emulator coverage

`.github/scripts/v154-typing.sh` runs the typing matrix
(autocorrect+space, suggestion tap, backspace repeat, glide
off/on, long-press popup, spacebar slide, selection-delete,
password field, raw field, no-learning field) on API 35.

API <34 emulator: NOT VERIFIED. API 33 (google_apis and
default images) and API 31 (default) were all tried on
2026-12-30, serialized, with long warmup: the keyboard window
goes unresponsive on the first key tap and no text is
inserted (ANR dialog on API 33, InputDispatcher
not-responsive on API 31). Whether that is emulator-only or a
real pre-34 hang is NOT VERIFIED; it needs a real pre-34
device or a local emulator with a thread dump. The
`setSelection` + `commitText` branch above is code-path proof
only until then. The typing job therefore runs API 35 only,
so CI stays meaningful instead of permanently red.
