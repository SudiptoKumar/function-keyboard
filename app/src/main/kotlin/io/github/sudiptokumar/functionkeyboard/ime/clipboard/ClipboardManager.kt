/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.sudiptokumar.functionkeyboard.ime.clipboard

import android.content.ClipData
import android.content.ClipDescription.EXTRA_IS_SENSITIVE
import android.content.Context
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.appContext
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardHistoryDao
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardHistoryDatabase
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardItem
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ItemType
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.IncognitoMode
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidClipboardManager
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidClipboardManager_OnPrimaryClipChangedListener
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidVersion
import io.github.sudiptokumar.functionkeyboard.lib.android.clearPrimaryClipAnyApi
import io.github.sudiptokumar.functionkeyboard.lib.android.setOrClearPrimaryClip
import io.github.sudiptokumar.functionkeyboard.lib.android.systemService
import io.github.sudiptokumar.functionkeyboard.lib.kotlin.tryOrNull

/**
 * [ClipboardManager] manages the clipboard and clipboard history.
 *
 * Also just going to document how all the classes here work.
 *
 * [ClipboardManager] handles storage and retrieval of clipboard items. All manipulation of the
 * clipboard goes through here.
 */
class ClipboardManager(
    context: Context,
) : AndroidClipboardManager_OnPrimaryClipChangedListener, Closeable {
    companion object {
        // 1 minute
        private const val INTERVAL = 60 * 1000L

        /**
         * Taken from ClipboardDescription.java from the AOSP
         *
         * Helper to compare two MIME types, where one may be a pattern.
         * @param concreteType A fully-specified MIME type.
         * @param desiredType A desired MIME type that may be a pattern such as * / *.
         * @return Returns true if the two MIME types match.
         */
        fun compareMimeTypes(concreteType: String, desiredType: String): Boolean {
            val typeLength = desiredType.length
            if (typeLength == 3 && desiredType == "*/*") {
                return true
            }
            val slashpos = desiredType.indexOf('/')
            if (slashpos > 0) {
                if (typeLength == slashpos + 2 && desiredType[slashpos + 1] == '*') {
                    if (desiredType.regionMatches(0, concreteType, 0, slashpos + 1)) {
                        return true
                    }
                } else if (desiredType == concreteType) {
                    return true
                }
            }
            return false
        }
    }

    private val prefs by FlorisPreferenceStore

    /**
     * Effective incognito state, kept in sync by the IME controller
     * (including editor-requested no-personalized-learning). While true,
     * copied items are never captured into the clipboard history; the
     * primary clip itself still works so paste keeps functioning.
     */
    @Volatile
    var isIncognitoMode: Boolean = false

    private val appContext by context.appContext()
    private val systemClipboardManager = context.systemService(AndroidClipboardManager::class)

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cleanUpJob: Job
    private var clipHistoryDb: ClipboardHistoryDatabase? = null
    private val clipHistoryDao: ClipboardHistoryDao? get() = clipHistoryDb?.clipboardItemDao()

    val historyFlow: StateFlow<ClipboardHistory>
        field = MutableStateFlow(ClipboardHistory.EMPTY)
    val currentHistory: ClipboardHistory
        get() = historyFlow.value

    private val primaryClipLastFromCallbackGuard = Mutex(locked = false)
    private var primaryClipLastFromCallback: ClipData? = null
    val primaryClipFlow: StateFlow<ClipboardItem?>
        field = MutableStateFlow(null)
    inline var primaryClip
        get() = primaryClipFlow.value
        private set(v) {
            primaryClipFlow.value = v
        }

    init {
        systemClipboardManager.addPrimaryClipChangedListener(this)
        cleanUpJob = ioScope.launch {
            while (isActive) {
                delay(INTERVAL)
                enforceExpiryDate(currentHistory)
            }
        }
    }

    fun initializeForContext(context: Context) {
        ioScope.launch {
            if (clipHistoryDb == null) {
                clipHistoryDb = ClipboardHistoryDatabase.new(context.applicationContext)
                withContext(Dispatchers.Main) {
                    clipHistoryDao?.getAllAsFlow()?.collect { items ->
                        updateHistory(items)
                    }
                }
            }
        }
    }

    private fun updateHistory(items: List<ClipboardItem>) {
        val itemsSorted = items.sortedByDescending { it.creationTimestampMs }
        val clipHistory = ClipboardHistory(itemsSorted)
        enforceHistoryLimit(clipHistory)
        // Also on load, so already-expired items are gone when the
        // panel opens instead of up to a minute later.
        enforceExpiryDate(clipHistory)
        historyFlow.value = clipHistory
    }

    /**
     * Sets the current primary clip without updating the internal clipboard history.
     */
    fun updatePrimaryClip(item: ClipboardItem?) {
        primaryClip = item
        if (prefs.clipboard.useInternalClipboard.get()) {
            val syncBehavior = prefs.clipboard.syncToSystem.get()
            val clipData = item?.toClipData(appContext)
            if (clipData != null && syncBehavior.shouldSyncSet) {
                systemClipboardManager.setPrimaryClip(clipData)
            } else if (clipData == null && syncBehavior.shouldSyncClear) {
                systemClipboardManager.clearPrimaryClipAnyApi()
            }
        } else {
            systemClipboardManager.setOrClearPrimaryClip(item?.toClipData(appContext))
        }
    }

    /**
     * Called by system clipboard when the system primary clip has changed.
     */
    override fun onPrimaryClipChanged() {
        val syncBehavior = prefs.clipboard.syncToFloris.get()
        if (!prefs.clipboard.useInternalClipboard.get() || syncBehavior != ClipboardSyncBehavior.NO_EVENTS) {
            val systemPrimaryClip = systemClipboardManager.primaryClip
            ioScope.launch {
                val isDuplicate: Boolean
                primaryClipLastFromCallbackGuard.withLock {
                    val a = primaryClipLastFromCallback?.getItemAt(0)
                    val b = systemPrimaryClip?.getItemAt(0)
                    isDuplicate = when {
                        a === b -> true
                        a == null || b == null -> false
                        else -> a.text == b.text && a.uri == b.uri
                    }
                    primaryClipLastFromCallback = systemPrimaryClip
                }
                if (isDuplicate) return@launch

                val internalPrimaryClip = primaryClip

                if (systemPrimaryClip == null) {
                    if (syncBehavior.shouldSyncClear) {
                        primaryClip = null
                    }
                    return@launch
                }

                if (systemPrimaryClip.getItemAt(0).let { it.text == null && it.uri == null }) {
                    if (syncBehavior.shouldSyncClear) {
                        primaryClip = null
                    }
                    return@launch
                }

                if (!syncBehavior.shouldSyncSet) {
                    return@launch
                }

                val isEqual = internalPrimaryClip?.isEqualTo(systemPrimaryClip) == true
                if (!isEqual) {
                    // Privacy guards: decide before cloning any media
                    // file, so an excluded clip leaves no copy behind.
                    // Android does not expose which app set the clip,
                    // so the password-manager check uses the clip
                    // label; the Android 13 sensitive flag is exact.
                    val isSensitive = if (AndroidVersion.ATLEAST_API33_T) {
                        systemPrimaryClip.description?.extras
                            ?.getBoolean(EXTRA_IS_SENSITIVE) ?: false
                    } else {
                        false
                    }
                    val decision = clipboardCaptureDecision(
                        isSensitive = isSensitive,
                        sourcePackage = null,
                        clipLabel = systemPrimaryClip.description?.label?.toString(),
                        excludeSensitive = prefs.clipboard.excludeSensitiveFromHistory.get(),
                        excludePasswordManagers =
                            prefs.clipboard.excludePasswordManagerFromHistory.get(),
                    )
                    val capture = decision == ClipboardCaptureDecision.CAPTURE
                    val item = ClipboardItem.fromClipData(
                        appContext, systemPrimaryClip, cloneUri = capture,
                    )
                    // Paste/suggestion keep working either way; only
                    // the persisted history is guarded.
                    primaryClip = item
                    if (capture) {
                        insertOrMoveBeginning(item)
                    }
                }
            }
        }
    }

    /**
     * Change the current text on clipboard, update history (if enabled).
     */
    private fun addNewClip(item: ClipboardItem) {
        insertOrMoveBeginning(item)
        updatePrimaryClip(item)
    }

    /**
     * Wraps some plaintext in a ClipData and calls [addNewClip]
     */
    fun addNewPlaintext(newText: String) {
        val newData = ClipboardItem.text(newText)
        addNewClip(newData)
    }

    /**
     * Adds a new item to the clipboard history (if enabled).
     */
    private fun insertOrMoveBeginning(newItem: ClipboardItem) {
        // Incognito: never capture into history. The pref check also
        // covers copies made while the keyboard is closed with incognito
        // forced on in settings (no input session to sync the flag).
        val incognitoForcedInPrefs = when (prefs.suggestion.incognitoMode.get()) {
            IncognitoMode.FORCE_ON -> true
            IncognitoMode.DYNAMIC_ON_OFF ->
                prefs.suggestion.forceIncognitoModeFromDynamic.get()
            IncognitoMode.FORCE_OFF -> false
        }
        if (!isIncognitoMode && !incognitoForcedInPrefs &&
            prefs.clipboard.historyEnabled.get()
        ) {
            val historyElement = currentHistory.all.firstOrNull { item ->
                item.type == ItemType.TEXT && item.text == newItem.text && item.isSensitive == newItem.isSensitive
            }
            if (historyElement != null) {
                moveToTheBeginning(
                    oldItem = historyElement,
                    // Re-copying moves the clip to the front; keep the
                    // pin and any tags the user gave the existing entry.
                    newItem = newItem.copy(
                        isPinned = historyElement.isPinned,
                        tags = historyElement.tags,
                    )
                )
            } else {
                insertClip(newItem)
            }
        }
    }

    private fun enforceHistoryLimit(clipHistory: ClipboardHistory) {
        if (prefs.clipboard.historySizeLimitEnabled.get()) {
            val nonPinnedItems = clipHistory.recent + clipHistory.other
            val nToRemove = nonPinnedItems.size - prefs.clipboard.historySizeLimit.get()
            if (nToRemove > 0) {
                val itemsToRemove = nonPinnedItems.asReversed().filterIndexed { n, _ -> n < nToRemove }
                ioScope.launch {
                    clipHistoryDao?.delete(itemsToRemove)
                }
            }
        }
    }

    private fun enforceExpiryDate(clipHistory: ClipboardHistory) {
        val itemsToRemove = mutableSetOf<ClipboardItem>()
        if (prefs.clipboard.historyAutoCleanOldEnabled.get()) {
            val nonPinnedItems = clipHistory.recent + clipHistory.other
            val expiryTime = System.currentTimeMillis() - (prefs.clipboard.historyAutoCleanOldAfter.get() * 60 * 1000)
            itemsToRemove.addAll(nonPinnedItems.filter { it.creationTimestampMs < expiryTime })
        }
        val autoExpire = prefs.clipboard.historyAutoExpireUnpinned.get()
        if (autoExpire != ClipboardAutoExpire.OFF) {
            val nowMs = System.currentTimeMillis()
            itemsToRemove.addAll(clipHistory.all.filter {
                isClipboardItemExpired(it.creationTimestampMs, it.isPinned, autoExpire, nowMs)
            })
        }
        if (prefs.clipboard.historyAutoCleanSensitiveEnabled.get()) {
            val sensitiveData = clipHistory.all.filter { it.isSensitive }
            val expiryTime = System.currentTimeMillis() - (prefs.clipboard.historyAutoCleanSensitiveAfter.get() * 1000)
            itemsToRemove.addAll(sensitiveData.filter { it.creationTimestampMs < expiryTime })
        }
        if (itemsToRemove.isNotEmpty()) {
            ioScope.launch {
                clipHistoryDao?.delete(itemsToRemove.toList())
            }
        }
    }

    private fun moveToTheBeginning(oldItem: ClipboardItem, newItem: ClipboardItem) {
        ioScope.launch {
            clipHistoryDao?.delete(oldItem.id)
            clipHistoryDao?.insert(newItem)
        }
    }

    fun insertClip(item: ClipboardItem) {
        ioScope.launch {
            val id = clipHistoryDao?.insert(item)
            item.id = id ?: 0
        }
    }

    fun clearExactHistory(items: List<ClipboardItem>) {
        ioScope.launch {
            for (item in items) {
                item.close(appContext)
            }
            clipHistoryDao?.delete(items)
        }
    }

    /**
     * Clears all unpinned items from the clipboard history
     */
    fun clearHistory() {
        ioScope.launch {
            for (item in currentHistory.all) {
                item.close(appContext)
            }
            clipHistoryDao?.deleteAllUnpinned()
        }
    }

    /**
     * Clears the full clipboard history
     */
    fun clearFullHistory() {
        ioScope.launch {
            for (item in currentHistory.all) {
                item.close(appContext)
            }
            clipHistoryDao?.deleteAll()
        }
    }


    /**
     * Restore the clipboard history from a [List]
     *
     * @param items the [ClipboardItem] list with the new items
     */
    fun restoreHistory(items: List<ClipboardItem>) {
        ioScope.launch {
            val currentHistory = currentHistory.all
            for (item in items) {
                if (!currentHistory.map { it.copy(id = 0) }.contains(item.copy(id = 0))) {
                    insertClip(item.copy(id = 0))
                }
            }
        }
    }

    fun deleteClip(item: ClipboardItem, onlyIfUnpinned: Boolean) {
        ioScope.launch {
            if (onlyIfUnpinned) {
                clipHistoryDao?.deleteIfUnpinned(item.id)
            } else {
                clipHistoryDao?.delete(item.id)
            }
            tryOrNull {
                val uri = item.uri
                if (uri != null) {
                    appContext.contentResolver.delete(uri, null, null)
                }
            }
        }
    }

    fun pinClip(item: ClipboardItem) {
        ioScope.launch {
            clipHistoryDao?.update(item.copy(isPinned = true))
        }
    }

    fun unpinClip(item: ClipboardItem) {
        ioScope.launch {
            clipHistoryDao?.update(item.copy(isPinned = false))
        }
    }

    /**
     * Inline edit of a text clip. Blank text is ignored (delete is the
     * way to remove a clip). If the edited clip is the current primary
     * clip, the primary/system clip is updated to match.
     */
    fun editClipText(item: ClipboardItem, newText: String) {
        if (item.type != ItemType.TEXT || newText.isBlank() || newText == item.text) return
        val edited = item.copy(text = newText)
        ioScope.launch {
            clipHistoryDao?.update(edited)
        }
        if (primaryClip?.id == item.id && item.id != 0L) {
            updatePrimaryClip(edited)
        }
    }

    /** Replaces a clip's tags; input is normalized before persisting. */
    fun setClipTags(item: ClipboardItem, tags: List<String>) {
        val encoded = encodeClipboardTags(tags)
        if (encoded == item.tags) return
        ioScope.launch {
            clipHistoryDao?.update(item.copy(tags = encoded))
        }
    }

    /**
     * Clears the system clipboard (and the internal primary clip).
     * History is only touched when the existing
     * clear-primary-clip-affects-history setting says so, matching
     * the quick-action behaviour.
     */
    fun clearSystemClipboard() {
        if (prefs.clipboard.clearPrimaryClipAffectsHistoryIfUnpinned.get()) {
            primaryClip?.let { deleteClip(it, onlyIfUnpinned = true) }
        }
        primaryClip = null
        systemClipboardManager.clearPrimaryClipAnyApi()
    }

    fun pasteItem(item: ClipboardItem) {
        val imeController = appContext.imeController
        // TODO this asks for a deadlock from ImeController update scope
        imeController.updateStateBlocking {
            emitClipboardItem(item).also { result ->
                if (!result) {
                    // TODO we have no access to interactionController here
                    //appContext.showShortToastSync("Failed to paste item.")
                }
            }
        }
    }

    /**
     * Returns true if the editor can accept the clip item, else false.
     */
    fun canBePasted(clipItem: ClipboardItem?): Boolean {
        val imeController = appContext.imeController
        val info = imeController.snapshotState().editor.info
        return clipItem != null && (clipItem.mimeTypes.contains("text/plain") || info.contentMimeTypes.any { editorType ->
            clipItem.mimeTypes.any { clipType ->
                compareMimeTypes(clipType, editorType)
            }
        })
    }

    /**
     * Cleans up.
     *
     * Unregisters the system clipboard listener, cancels clipboard clean ups.
     */
    override fun close() {
        systemClipboardManager.removePrimaryClipChangedListener(this)
        cleanUpJob.cancel()
    }
}
