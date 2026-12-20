/*
 * Copyright (C) 2021-2026 The FlorisBoard Contributors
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

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FilterListOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ToggleOff
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.sudiptokumar.functionkeyboard.R
import io.github.sudiptokumar.functionkeyboard.app.FlorisPreferenceStore
import io.github.sudiptokumar.functionkeyboard.clipboardManager
import io.github.sudiptokumar.functionkeyboard.ime.ImeUiMode
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ClipboardItem
import io.github.sudiptokumar.functionkeyboard.ime.clipboard.provider.ItemType
import io.github.sudiptokumar.functionkeyboard.ime.keyboard.FlorisImeSizing
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ImeActions
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.LocalImeController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.LocalInteractionController
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.interaction.showShortToast
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ui.ImeKeyButton
import io.github.sudiptokumar.functionkeyboard.ime.keyboard3.ui.rememberInImeSearchState
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.AnimationDuration
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.VerticalEnterTransition
import io.github.sudiptokumar.functionkeyboard.ime.smartbar.VerticalExitTransition
import io.github.sudiptokumar.functionkeyboard.ime.theme.FlorisImeUi
import io.github.sudiptokumar.functionkeyboard.ime.theme.ImeUiAttrs
import io.github.sudiptokumar.functionkeyboard.lib.observeAsTransformingState
import io.github.sudiptokumar.functionkeyboard.lib.util.NetworkUtils
import dev.patrickgold.jetpref.datastore.model.collectAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.sudiptokumar.functionkeyboard.lib.android.AndroidKeyguardManager
import io.github.sudiptokumar.functionkeyboard.lib.android.systemService
import io.github.sudiptokumar.functionkeyboard.lib.compose.LocalLocalizedDateTimeFormatter
import io.github.sudiptokumar.functionkeyboard.lib.compose.autoMirrorForRtl
import io.github.sudiptokumar.functionkeyboard.lib.compose.florisHorizontalScroll
import io.github.sudiptokumar.functionkeyboard.lib.compose.florisVerticalScroll
import io.github.sudiptokumar.functionkeyboard.lib.compose.rippleClickable
import io.github.sudiptokumar.functionkeyboard.lib.compose.stringRes
import io.github.sudiptokumar.functionkeyboard.lib.snygg.SnyggQueryAttributes
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggBox
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggButton
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggChip
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggColumn
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIcon
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggIconButton
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggRow
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.SnyggText
import io.github.sudiptokumar.functionkeyboard.lib.snygg.ui.rememberImageRequest
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

private val ItemWidth = 200.dp
private val DialogWidth = 240.dp

const val CLIPBOARD_HISTORY_NUM_GRID_COLUMNS_AUTO: Int = 0

@Composable
fun ClipboardInputLayout(
    modifier: Modifier = Modifier,
) {
    val prefs by FlorisPreferenceStore
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboardManager by context.clipboardManager()
    val imeController = LocalImeController.current
    val interactionController = LocalInteractionController.current
    val androidKeyguardManager = remember { context.systemService(AndroidKeyguardManager::class) }

    val deviceLocked = androidKeyguardManager.let { it.isDeviceLocked || it.isKeyguardLocked }
    val historyEnabled by prefs.clipboard.historyEnabled.collectAsState()
    val historyShowSensitiveEnabled by prefs.clipboard.historyShowSensitiveEnabled.collectAsState()

    var isFilterRowShown by remember { mutableStateOf(false) }
    var isSensitiveRevealed by remember { mutableStateOf(false) }
    var isSearchShown by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val activeFilterTypes = remember { mutableStateSetOf<ItemType>() }
    var activeTag by remember { mutableStateOf<String?>(null) }
    // Inline edit: the item being edited and whether the editor holds
    // its text (false) or its comma-separated tags (true).
    var editingItem by remember { mutableStateOf<ClipboardItem?>(null) }
    var editingIsTags by remember { mutableStateOf(false) }

    val unfilteredHistory by clipboardManager.historyFlow.collectAsState()
    val hasSensitiveItems = unfilteredHistory.all.any { it.isSensitive }
    val allTags = remember(unfilteredHistory) {
        allClipboardTags(unfilteredHistory.all.map { it.tagList })
    }
    val filteredHistory = remember(
        unfilteredHistory,
        activeFilterTypes.toSet(),
        activeTag,
        searchQuery,
        historyShowSensitiveEnabled,
        isSensitiveRevealed,
    ) {
        var items = unfilteredHistory.all
        if (activeFilterTypes.isNotEmpty()) {
            items = items.filter { activeFilterTypes.contains(it.type) }
        }
        val tag = activeTag
        if (tag != null) {
            items = items.filter { tag in it.tagList }
        }
        if (searchQuery.isNotBlank()) {
            // Search covers clip text and tags. Sensitive clip text
            // only matches while revealed, so search cannot leak it;
            // tags are user metadata and always match.
            items = items.filter { item ->
                clipboardSearchMatches(
                    text = item.text,
                    tags = item.tagList,
                    query = searchQuery,
                    textVisible = !item.isSensitive ||
                        historyShowSensitiveEnabled || isSensitiveRevealed,
                )
            }
        }
        if (items === unfilteredHistory.all) unfilteredHistory else ClipboardHistory(items)
    }

    val gridState = rememberLazyStaggeredGridState()
    var popupItem by remember(filteredHistory) { mutableStateOf<ClipboardItem?>(null) }
    var showClearAllHistory by remember { mutableStateOf(false) }

    fun isPopupSurfaceActive() = popupItem != null || showClearAllHistory || editingItem != null

    LaunchedEffect(isFilterRowShown) {
        delay(AnimationDuration.milliseconds)
        if (!isFilterRowShown) {
            activeFilterTypes.clear()
            activeTag = null
        }
    }

    LaunchedEffect(hasSensitiveItems) {
        if (!hasSensitiveItems) {
            isSensitiveRevealed = false
        }
    }

    LaunchedEffect(activeFilterTypes.toSet()) {
        gridState.scrollToItem(0)
    }

    @Composable
    fun HeaderRow() {
        SnyggRow(FlorisImeUi.ClipboardHeader.elementName,
            modifier = Modifier
                .fillMaxWidth()
                .height(FlorisImeSizing.smartbarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sizeModifier = Modifier
                .sizeIn(maxHeight = FlorisImeSizing.smartbarHeight)
                .aspectRatio(1f)
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = {
                    imeController.updateStateBlocking {
                        state = state.copy(
                            flags = state.flags.withImeUiMode(ImeUiMode.TEXT),
                        )
                    }
                },
                modifier = sizeModifier,
            ) {
                SnyggIcon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                )
            }
            SnyggText(
                elementName = FlorisImeUi.ClipboardHeaderText.elementName,
                modifier = Modifier.weight(1f),
                text = stringRes(R.string.clipboard__header_title),
            )
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = { scope.launch { prefs.clipboard.historyEnabled.set(!historyEnabled) } },
                modifier = sizeModifier.autoMirrorForRtl(),
                enabled = !deviceLocked && !isPopupSurfaceActive(),
            ) {
                SnyggIcon(
                    imageVector = if (historyEnabled) {
                        Icons.Default.ToggleOn
                    } else {
                        Icons.Default.ToggleOff
                    },
                )
            }
            if (!historyShowSensitiveEnabled) {
                SnyggIconButton(
                    elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                    onClick = { isSensitiveRevealed = !isSensitiveRevealed },
                    modifier = sizeModifier,
                    enabled = !deviceLocked && historyEnabled && !isPopupSurfaceActive() && hasSensitiveItems,
                ) {
                    SnyggIcon(
                        imageVector = if (isSensitiveRevealed) {
                            Icons.Default.Visibility
                        } else {
                            Icons.Default.VisibilityOff
                        },
                    )
                }
            }
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = { showClearAllHistory = true },
                modifier = sizeModifier.autoMirrorForRtl(),
                enabled = !deviceLocked && historyEnabled && filteredHistory.all.isNotEmpty() && !isPopupSurfaceActive(),
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.DeleteSweep,
                )
            }
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = {
                    isSearchShown = !isSearchShown
                    if (!isSearchShown) {
                        searchQuery = ""
                    }
                },
                modifier = sizeModifier,
                enabled = !deviceLocked && historyEnabled && unfilteredHistory.all.isNotEmpty() && !isPopupSurfaceActive(),
            ) {
                SnyggIcon(
                    imageVector = Icons.Default.Search,
                )
            }
            SnyggIconButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                onClick = { isFilterRowShown = !isFilterRowShown },
                modifier = sizeModifier,
                enabled = !deviceLocked && historyEnabled && unfilteredHistory.all.isNotEmpty() && !isPopupSurfaceActive(),
            ) {
                SnyggIcon(
                    imageVector = if (!isFilterRowShown) {
                        Icons.Default.FilterList
                    } else {
                        Icons.Default.FilterListOff
                    },
                )
            }
            ImeKeyButton(
                elementName = FlorisImeUi.ClipboardHeaderButton.elementName,
                output = ImeActions.Backspace,
                modifier = sizeModifier,
            )
        }
    }

    @Composable
    fun ClipItemView(
        elementName: String,
        item: ClipboardItem,
        contentScrollInsteadOfClip: Boolean,
        modifier: Modifier = Modifier,
    ) {
        val attributes = remember(item.type) {
            mapOf(
                ImeUiAttrs.ClipboardItemType.eq(item.type),
            )
        }
        SnyggBox(
            elementName = elementName,
            attributes = attributes,
            modifier = modifier.fillMaxWidth(),
            clickAndSemanticsModifier = Modifier.combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                enabled = popupItem == null && editingItem == null,
                onLongClick = {
                    popupItem = item
                },
                onClick = {
                    clipboardManager.pasteItem(item)
                },
            ),
        ) {
            if (item.type == ItemType.IMAGE || item.type == ItemType.VIDEO) {
                Column {
                    Box {
                        val uri = item.uri!!
                        var errorMessage: String? by remember(uri) { mutableStateOf(null) }

                        val itemType = item.type.name.lowercase()
                        val isVideo = item.type == ItemType.VIDEO

                        val errorText = errorMessage
                        if (errorText == null) {
                            AsyncImage(
                                model = rememberImageRequest(uri, useFirstFrame = isVideo),
                                contentDescription = "Clipboard media item with type $itemType",
                                onError = { state ->
                                    errorMessage = state.result.throwable.message
                                        ?: "Unable to load $itemType at $uri"
                                },
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.FillWidth,
                            )
                            if (isVideo) {
                                Icon(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 4.dp, end = 4.dp)
                                        .background(Color.White, CircleShape),
                                    imageVector = Icons.Default.Videocam,
                                    contentDescription = "Videocam Icon",
                                    tint = Color.Black,
                                )
                            }
                        } else {
                            SnyggText(
                                modifier = Modifier.fillMaxWidth(),
                                text = errorText,
                            )
                    }
                    }
                    if (item.tagList.isNotEmpty()) {
                        SnyggText(
                            modifier = Modifier.fillMaxWidth(),
                            text = item.tagList.joinToString(" ") { "#$it" },
                        )
                    }
                }
            } else {
                val text = item.stringRepresentation()
                Column {
                    ClipTextItemDescription(
                        elementName = FlorisImeUi.ClipboardItemDescription.elementName,
                        attributes = attributes,
                        text = text,
                    )
                    SnyggText(
                        modifier = Modifier
                            .fillMaxWidth()
                            .run { if (contentScrollInsteadOfClip) this.florisVerticalScroll() else this },
                        text = item.displayText(showSensitive = historyShowSensitiveEnabled || isSensitiveRevealed),
                    )
                    if (item.tagList.isNotEmpty()) {
                        SnyggText(
                            modifier = Modifier.fillMaxWidth(),
                            text = item.tagList.joinToString(" ") { "#$it" },
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun HistoryMainView() {
        SnyggBox(FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier.fillMaxSize(),
        ) {
            val historyAlpha by animateFloatAsState(targetValue = if (isPopupSurfaceActive()) 0.12f else 1f)
            val staggeredGridCells by prefs.clipboard.historyNumGridColumns()
                .observeAsTransformingState { numGridColumns ->
                    if (numGridColumns == CLIPBOARD_HISTORY_NUM_GRID_COLUMNS_AUTO) {
                        StaggeredGridCells.Adaptive(160.dp)
                    } else {
                        StaggeredGridCells.Fixed(numGridColumns)
                    }
                }

            fun LazyStaggeredGridScope.clipboardItems(
                items: List<ClipboardItem>,
                key: String,
                @StringRes title: Int,
            ) {
                if (items.isNotEmpty()) {
                    item(key, span = StaggeredGridItemSpan.FullLine) {
                        ClipCategoryTitle(text = stringRes(title))
                    }
                    items(items) { item ->
                        ClipItemView(
                            elementName = FlorisImeUi.ClipboardItem.elementName,
                            item = item,
                            contentScrollInsteadOfClip = false,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .matchParentSize()
                    .alpha(historyAlpha),
            ) {
                AnimatedVisibility(
                    visible = isFilterRowShown,
                    enter = VerticalEnterTransition,
                    exit = VerticalExitTransition,
                ) {
                    SnyggRow(
                        elementName = FlorisImeUi.ClipboardFilterRow.elementName,
                        modifier = Modifier.fillMaxWidth(),
                        clickAndSemanticsModifier = Modifier.florisHorizontalScroll(),
                    ) {
                        @Composable
                        fun FilterChip(
                            imageVector: ImageVector,
                            text: String,
                            itemType: ItemType,
                        ) {
                            val active = activeFilterTypes.contains(itemType)
                            val attributes = remember(active, itemType) {
                                mapOf(
                                    ImeUiAttrs.ClipboardFilterState.eq(active),
                                    ImeUiAttrs.ClipboardItemType.eq(itemType),
                                )
                            }
                            SnyggChip(
                                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                                attributes = attributes,
                                onClick = {
                                    if (!activeFilterTypes.add(itemType)) {
                                        activeFilterTypes.remove(itemType)
                                    }
                                },
                                imageVector = imageVector,
                                text = text,
                            )
                        }

                        FilterChip(
                            imageVector = Icons.Default.TextFields,
                            text = "Text",
                            itemType = ItemType.TEXT,
                        )
                        FilterChip(
                            imageVector = Icons.Default.Image,
                            text = "Images",
                            itemType = ItemType.IMAGE,
                        )
                        FilterChip(
                            imageVector = Icons.Default.Movie,
                            text = "Videos",
                            itemType = ItemType.VIDEO,
                        )
                        for (tag in allTags) {
                            val active = activeTag == tag
                            SnyggChip(
                                elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                                attributes = mapOf(
                                    ImeUiAttrs.ClipboardFilterState.eq(active),
                                ),
                                onClick = {
                                    activeTag = if (active) null else tag
                                },
                                imageVector = Icons.Default.Label,
                                text = "#$tag",
                            )
                        }
                    }
                }
                SnyggBox(FlorisImeUi.ClipboardGrid.elementName,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    LazyVerticalStaggeredGrid(
                        modifier = Modifier.fillMaxSize(),
                        state = gridState,
                        columns = staggeredGridCells,
                    ) {
                        clipboardItems(
                            items = filteredHistory.pinned,
                            key = "pinned-header",
                            title = R.string.clipboard__group_pinned,
                        )
                        clipboardItems(
                            items = filteredHistory.recent,
                            key = "recent-header",
                            title = R.string.clipboard__group_recent,
                        )
                        clipboardItems(
                            items = filteredHistory.other,
                            key = "other-header",
                            title = R.string.clipboard__group_other,
                        )
                    }
                }
            }

            if (popupItem != null) {
                SnyggRow(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { popupItem = null }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceAround,
                ) {
                    SnyggColumn(modifier = Modifier.weight(0.5f)) {
                        ClipItemView(
                            elementName = FlorisImeUi.ClipboardItemPopup.elementName,
                            modifier = Modifier
                                .widthIn(max = ItemWidth)
                                .weight(1f, fill = false),
                            item = popupItem!!,
                            contentScrollInsteadOfClip = true,
                        )
                        SnyggBox(FlorisImeUi.ClipboardItemTimestamp.elementName) {
                            val formatter = LocalLocalizedDateTimeFormatter.current
                            SnyggText(
                                modifier = Modifier.fillMaxWidth(),
                                text = formatter.format(Instant.ofEpochMilli(popupItem!!.creationTimestampMs)),
                            )
                        }
                        if (popupItem!!.tagList.isNotEmpty()) {
                            // Tap a tag chip to remove that tag.
                            SnyggRow(
                                modifier = Modifier.fillMaxWidth(),
                                clickAndSemanticsModifier = Modifier.florisHorizontalScroll(),
                            ) {
                                for (tag in popupItem!!.tagList) {
                                    SnyggChip(
                                        elementName = FlorisImeUi.ClipboardFilterChip.elementName,
                                        onClick = {
                                            clipboardManager.setClipTags(
                                                popupItem!!,
                                                popupItem!!.tagList - tag,
                                            )
                                            popupItem = null
                                        },
                                        imageVector = Icons.Default.Label,
                                        text = "#$tag \u00d7",
                                    )
                                }
                            }
                        }
                    }
                    SnyggColumn(modifier = Modifier.weight(0.5f)) {
                        SnyggColumn(FlorisImeUi.ClipboardItemActions.elementName) {
                            PopupAction(
                                icon = Icons.Outlined.PushPin,
                                text = stringRes(if (popupItem!!.isPinned) {
                                    R.string.clip__unpin_item
                                } else {
                                    R.string.clip__pin_item
                                }),
                            ) {
                                if (popupItem!!.isPinned) {
                                    clipboardManager.unpinClip(popupItem!!)
                                } else {
                                    clipboardManager.pinClip(popupItem!!)
                                }
                                popupItem = null
                            }
                            PopupAction(
                                icon = Icons.Default.Delete,
                                text = stringRes(R.string.clip__delete_item),
                            ) {
                                clipboardManager.deleteClip(popupItem!!, onlyIfUnpinned = false)
                                popupItem = null
                            }
                            PopupAction(
                                icon = Icons.Outlined.ContentPasteGo,
                                text = stringRes(R.string.clip__paste_item),
                            ) {
                                clipboardManager.pasteItem(popupItem!!)
                                popupItem = null
                            }
                            // Inline edit is text-only, and never for a
                            // masked sensitive clip (editing would reveal it).
                            if (popupItem!!.type == ItemType.TEXT &&
                                (!popupItem!!.isSensitive || historyShowSensitiveEnabled || isSensitiveRevealed)
                            ) {
                                PopupAction(
                                    icon = Icons.Default.Edit,
                                    text = stringRes(R.string.clip__edit_item),
                                ) {
                                    editingIsTags = false
                                    editingItem = popupItem
                                    popupItem = null
                                }
                            }
                            PopupAction(
                                icon = Icons.Default.Label,
                                text = stringRes(R.string.clip__edit_tags),
                            ) {
                                editingIsTags = true
                                editingItem = popupItem
                                popupItem = null
                            }
                        }
                    }
                }
            }

            if (showClearAllHistory) {
                SnyggRow(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { showClearAllHistory = false }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceAround,
                ) {
                    SnyggColumn(
                        elementName = FlorisImeUi.ClipboardClearAllDialog.elementName,
                        modifier = Modifier
                            .width(DialogWidth)
                            .pointerInput(Unit) {
                                detectTapGestures { /* Do nothing */ }
                            },
                    ) {
                        SnyggText(
                            elementName = FlorisImeUi.ClipboardClearAllDialogMessage.elementName,
                            text = stringRes(
                                if (isFilterRowShown || searchQuery.isNotBlank() || activeTag != null) {
                                    R.string.clipboard__confirm_clear_filtered_history__message
                                } else {
                                    R.string.clipboard__confirm_clear_unfiltered_history__message
                                }
                            ),
                        )
                        val clearedSystemMsg = stringRes(R.string.clipboard__cleared_system_clipboard)
                        SnyggButton(
                            elementName = FlorisImeUi.ClipboardClearAllDialogButton.elementName,
                            onClick = {
                                clipboardManager.clearSystemClipboard()
                                scope.launch { interactionController.showShortToast(clearedSystemMsg) }
                                showClearAllHistory = false
                            },
                        ) {
                            SnyggText(
                                text = stringRes(R.string.clipboard__clear_system_clipboard),
                            )
                        }
                        SnyggRow(FlorisImeUi.ClipboardClearAllDialogButtons.elementName) {
                            Spacer(modifier = Modifier.weight(1f))
                            SnyggButton(
                                elementName = FlorisImeUi.ClipboardClearAllDialogButton.elementName,
                                attributes = remember {
                                    mapOf(
                                        ImeUiAttrs.ClipboardDialogAction.eq(false),
                                    )
                                },
                                onClick = {
                                    showClearAllHistory = false
                                },
                            ) {
                                SnyggText(
                                    text = stringRes(R.string.action__no),
                                )
                            }
                            val clearedHistoryMsg = stringRes(R.string.clipboard__cleared_history)
                            SnyggButton(
                                elementName = FlorisImeUi.ClipboardClearAllDialogButton.elementName,
                                attributes = remember {
                                    mapOf(
                                        ImeUiAttrs.ClipboardDialogAction.eq(true),
                                    )
                                },
                                onClick = {
                                    scope.launch {
                                        clipboardManager.clearExactHistory(filteredHistory.unpinned)
                                        interactionController.showShortToast(clearedHistoryMsg)
                                    }
                                    showClearAllHistory = false
                                },
                            ) {
                                SnyggText(
                                    text = stringRes(R.string.action__yes),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun HistoryEmptyView() {
        SnyggColumn(FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SnyggText(
                text = stringRes(R.string.clipboard__empty__title),
            )
            SnyggText(
                text = stringRes(R.string.clipboard__empty__message),
            )
        }
    }

    @Composable
    fun HistoryDisabledView() {
        SnyggColumn(FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier.fillMaxSize(),
        ) {
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryDisabledTitle.elementName,
                modifier = Modifier.padding(bottom = 8.dp),
                text = stringRes(R.string.clipboard__disabled__title),
            )
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryDisabledMessage.elementName,
                text = stringRes(R.string.clipboard__disabled__message),
            )
            SnyggButton(FlorisImeUi.ClipboardHistoryDisabledButton.elementName,
                onClick = { scope.launch { prefs.clipboard.historyEnabled.set(true) } },
                modifier = Modifier.align(Alignment.End),
            ) {
                SnyggText(
                    text = stringRes(R.string.clipboard__disabled__enable_button),
                )
            }
        }
    }

    @Composable
    fun HistoryLockedView() {
        SnyggColumn(FlorisImeUi.ClipboardContent.elementName,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryLockedTitle.elementName,
                text = stringRes(R.string.clipboard__locked__title),
            )
            SnyggText(
                elementName = FlorisImeUi.ClipboardHistoryLockedMessage.elementName,
                text = stringRes(R.string.clipboard__locked__message),
            )
        }
    }

    SnyggColumn(
        modifier = modifier
            .fillMaxWidth()
            .height(FlorisImeSizing.imeUiHeight()),
    ) {
        HeaderRow()
        // The text state (and its private keyboard controller) is only
        // created while search or inline edit is open, so opening the
        // clipboard panel normally stays as cheap as before. Search
        // and edit share it: they are never open at the same time.
        val isEditing = editingItem != null
        val panelTextState = if ((isSearchShown || isEditing) && historyEnabled && !deviceLocked) {
            rememberInImeSearchState()
        } else {
            null
        }
        LaunchedEffect(editingItem?.id, editingIsTags) {
            val item = editingItem
            if (item != null) {
                panelTextState?.setText(
                    if (editingIsTags) item.tagList.joinToString(", ") else item.text.orEmpty(),
                )
            }
        }
        if (panelTextState != null) {
            if (isEditing) {
                panelTextState.Field(
                    placeholder = stringRes(
                        if (editingIsTags) {
                            R.string.clipboard__edit_tags_hint
                        } else {
                            R.string.clipboard__edit_item_hint
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = editingIsTags,
                )
                SnyggRow(
                    elementName = FlorisImeUi.ClipboardHeader.elementName,
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SnyggText(
                        elementName = FlorisImeUi.ClipboardHeaderText.elementName,
                        modifier = Modifier.weight(1f),
                        text = stringRes(
                            if (editingIsTags) {
                                R.string.clipboard__edit_tags_title
                            } else {
                                R.string.clipboard__edit_item_title
                            },
                        ),
                    )
                    SnyggButton(
                        elementName = FlorisImeUi.ClipboardClearAllDialogButton.elementName,
                        onClick = {
                            editingItem = null
                            isSearchShown = false
                            searchQuery = ""
                            panelTextState.setText("")
                        },
                    ) {
                        SnyggText(text = stringRes(R.string.action__cancel))
                    }
                    SnyggButton(
                        elementName = FlorisImeUi.ClipboardClearAllDialogButton.elementName,
                        onClick = {
                            val item = editingItem
                            if (item != null) {
                                if (editingIsTags) {
                                    clipboardManager.setClipTags(
                                        item,
                                        parseClipboardTags(panelTextState.query),
                                    )
                                } else {
                                    clipboardManager.editClipText(item, panelTextState.query)
                                }
                            }
                            editingItem = null
                            isSearchShown = false
                            searchQuery = ""
                            panelTextState.setText("")
                        },
                    ) {
                        SnyggText(text = stringRes(R.string.action__save))
                    }
                }
            } else {
                LaunchedEffect(panelTextState.query) {
                    searchQuery = panelTextState.query
                }
                panelTextState.Field(
                    placeholder = stringRes(R.string.clipboard__search_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            if (deviceLocked) {
                HistoryLockedView()
            } else {
                if (historyEnabled) {
                    if (filteredHistory.all.isNotEmpty() || !activeFilterTypes.isEmpty() ||
                        searchQuery.isNotBlank() || activeTag != null
                    ) {
                        HistoryMainView()
                    } else {
                        HistoryEmptyView()
                    }
                } else {
                    HistoryDisabledView()
                }
            }
        }
        panelTextState?.Keyboard()
    }
}

@Composable
private fun ClipCategoryTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    SnyggText(FlorisImeUi.ClipboardSubheader.elementName,
        modifier = modifier.fillMaxWidth(),
        text = text.uppercase(),
    )
}

@Composable
private fun ClipTextItemDescription(
    elementName: String,
    attributes: SnyggQueryAttributes,
    text: String,
    modifier: Modifier = Modifier,
): Unit = with(LocalDensity.current) {
    val icon: ImageVector?
    val description: String?
    when {
        NetworkUtils.isEmailAddress(text) -> {
            icon = Icons.Outlined.Email
            description = stringRes(R.string.clipboard__item_description_email)
        }
        NetworkUtils.isUrl(text) -> {
            icon = Icons.Default.Link
            description = stringRes(R.string.clipboard__item_description_url)
        }
        NetworkUtils.isPhoneNumber(text) -> {
            icon = Icons.Default.Phone
            description = stringRes(R.string.clipboard__item_description_phone)
        }
        else -> {
            icon = null
            description = null
        }
    }
    if (icon != null && description != null) {
        SnyggRow(
            elementName = elementName,
            attributes = attributes,
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SnyggIcon(
                imageVector = icon,
            )
            SnyggText(
                modifier = Modifier.weight(1f),
                text = description,
            )
        }
    }
}

@Composable
private fun PopupAction(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    SnyggRow(FlorisImeUi.ClipboardItemAction.elementName,
        modifier = modifier.rippleClickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnyggIcon(FlorisImeUi.ClipboardItemActionIcon.elementName,
            imageVector = icon,
        )
        SnyggText(FlorisImeUi.ClipboardItemActionText.elementName,
            modifier = Modifier.weight(1f),
            text = text,
        )
    }
}
