package com.example.overlay

import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

const val TARGET_REDEEM_URL = "https://reedem.privateproject.com.br/"

enum class DispatchStatus {
    READY,
    PASTING,
    CONFIRMED,
    INPUT_NOT_FOUND
}

data class WebPageSlot(
    val id: String = UUID.randomUUID().toString(),
    val pageNumber: Int,
    val url: String = TARGET_REDEEM_URL,
    val assignedCode: String? = null,
    val status: DispatchStatus = DispatchStatus.READY
)

data class DetectedCodeEntry(
    val code: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val assignedPageNumber: Int? = null,
    val autoConfirmed: Boolean = false
)

object OverlayStateStore {
    private val _isOverlayRunning = MutableStateFlow(false)
    val isOverlayRunning: StateFlow<Boolean> = _isOverlayRunning.asStateFlow()

    private val _isOcrWatching = MutableStateFlow(false)
    val isOcrWatching: StateFlow<Boolean> = _isOcrWatching.asStateFlow()

    private val _isSelectingArea = MutableStateFlow(false)
    val isSelectingArea: StateFlow<Boolean> = _isSelectingArea.asStateFlow()

    private val _hasProjectionPermission = MutableStateFlow(false)
    val hasProjectionPermission: StateFlow<Boolean> = _hasProjectionPermission.asStateFlow()

    private val _watchRegionNormalized = MutableStateFlow<RectF?>(null)
    val watchRegionNormalized: StateFlow<RectF?> = _watchRegionNormalized.asStateFlow()

    private val _detectedCodes = MutableStateFlow<List<DetectedCodeEntry>>(emptyList())
    val detectedCodes: StateFlow<List<DetectedCodeEntry>> = _detectedCodes.asStateFlow()

    private val _webPages = MutableStateFlow(
        listOf(
            WebPageSlot(id = "page_1", pageNumber = 1),
            WebPageSlot(id = "page_2", pageNumber = 2)
        )
    )
    val webPages: StateFlow<List<WebPageSlot>> = _webPages.asStateFlow()

    private val _activeWebPageId = MutableStateFlow("page_1")
    val activeWebPageId: StateFlow<String> = _activeWebPageId.asStateFlow()

    private val _isWebWindowVisible = MutableStateFlow(false)
    val isWebWindowVisible: StateFlow<Boolean> = _isWebWindowVisible.asStateFlow()

    private val _isWebCollapsedToBubble = MutableStateFlow(false)
    val isWebCollapsedToBubble: StateFlow<Boolean> = _isWebCollapsedToBubble.asStateFlow()

    private val _lastStatusBanner = MutableStateFlow<String?>(null)
    val lastStatusBanner: StateFlow<String?> = _lastStatusBanner.asStateFlow()

    private val seenCodes = LinkedHashSet<String>()
    private var nextPageCounter = 3

    fun setOverlayRunning(running: Boolean) {
        _isOverlayRunning.value = running
        if (!running) {
            _isOcrWatching.value = false
            _isSelectingArea.value = false
            _hasProjectionPermission.value = false
            _isWebWindowVisible.value = false
            _isWebCollapsedToBubble.value = false
        }
    }

    fun setOcrWatching(watching: Boolean) {
        _isOcrWatching.value = watching
    }

    fun setSelectingArea(selecting: Boolean) {
        _isSelectingArea.value = selecting
    }

    fun setHasProjectionPermission(granted: Boolean) {
        _hasProjectionPermission.value = granted
    }

    fun setWatchRegion(region: RectF?) {
        _watchRegionNormalized.value = region
    }

    fun setWebWindowState(visible: Boolean, collapsedBubble: Boolean) {
        _isWebWindowVisible.value = visible
        _isWebCollapsedToBubble.value = collapsedBubble
    }

    fun setActiveWebPage(pageId: String) {
        if (_webPages.value.any { it.id == pageId }) {
            _activeWebPageId.value = pageId
        }
    }

    fun addWebPage(): WebPageSlot {
        val number = nextPageCounter++
        val slot = WebPageSlot(id = "page_$number", pageNumber = number)
        _webPages.update { it + slot }
        _activeWebPageId.value = slot.id
        return slot
    }

    fun removeWebPage(pageId: String) {
        _webPages.update { list ->
            if (list.size <= 1) list else list.filterNot { it.id == pageId }
        }
        val remaining = _webPages.value
        if (remaining.none { it.id == _activeWebPageId.value } && remaining.isNotEmpty()) {
            _activeWebPageId.value = remaining.first().id
        }
    }

    fun resetPageBatch() {
        _webPages.update { list ->
            list.map { it.copy(assignedCode = null, status = DispatchStatus.READY) }
        }
        _lastStatusBanner.value = "Pages reset and ready for next code batch"
    }

    fun clearHistoryAndRearm() {
        seenCodes.clear()
        _detectedCodes.value = emptyList()
        resetPageBatch()
    }

    /**
     * Filters out previously handled codes, assigns each newly caught code to a distinct
     * unassigned WebView page until open pages end, and returns (pageId to code) pairs.
     */
    @Synchronized
    fun ingestDetectedCodes(codes: List<String>): List<Pair<WebPageSlot, String>> {
        val freshCodes = codes.filter { seenCodes.add(it) }
        if (freshCodes.isEmpty()) return emptyList()

        val assignments = mutableListOf<Pair<WebPageSlot, String>>()
        val currentPages = _webPages.value.toMutableList()
        val newLogEntries = mutableListOf<DetectedCodeEntry>()

        for (code in freshCodes) {
            val freeIndex = currentPages.indexOfFirst { it.assignedCode == null }
            if (freeIndex >= 0) {
                val target = currentPages[freeIndex].copy(
                    assignedCode = code,
                    status = DispatchStatus.PASTING
                )
                currentPages[freeIndex] = target
                assignments.add(target to code)
                newLogEntries.add(
                    DetectedCodeEntry(
                        code = code,
                        assignedPageNumber = target.pageNumber,
                        autoConfirmed = false
                    )
                )
            } else {
                newLogEntries.add(
                    DetectedCodeEntry(
                        code = code,
                        assignedPageNumber = null,
                        autoConfirmed = false
                    )
                )
            }
        }

        _webPages.value = currentPages
        _detectedCodes.update { existing -> (newLogEntries.reversed() + existing).take(50) }

        if (assignments.isNotEmpty()) {
            _lastStatusBanner.value = "Copied ${freshCodes.first()} · Dispatched ${assignments.size} code(s)"
        } else {
            _lastStatusBanner.value = "Copied ${freshCodes.first()} · All pages already used"
        }
        return assignments
    }

    fun markPageDispatchResult(pageId: String, code: String, confirmed: Boolean) {
        _webPages.update { list ->
            list.map { slot ->
                if (slot.id == pageId && slot.assignedCode == code) {
                    slot.copy(
                        status = if (confirmed) DispatchStatus.CONFIRMED else DispatchStatus.INPUT_NOT_FOUND
                    )
                } else {
                    slot
                }
            }
        }
        if (confirmed) {
            _detectedCodes.update { list ->
                list.map { entry ->
                    if (entry.code == code) entry.copy(autoConfirmed = true) else entry
                }
            }
        }
    }
}
