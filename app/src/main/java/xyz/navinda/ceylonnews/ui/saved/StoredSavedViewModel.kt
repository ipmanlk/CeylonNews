package xyz.navinda.ceylonnews.ui.saved

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.data.library.MenuArticle
import xyz.navinda.ceylonnews.data.library.StoredCardMenuState
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/** How long an unsave can be undone. */
internal const val UNSAVE_UNDO_MILLIS = 5_000L

/**
 * Saved stories and folders over the stored library. Removals wait out one undo
 * window while the original row stays intact, and undo also restores saved
 * snapshots and restarts a missing picture download.
 */
@HiltViewModel
class StoredSavedViewModel @Inject constructor(
    private val libraryRepository: StoredLibraryRepository,
    private val settingsRepository: SettingsRepository,
    private val clock: Clock
) : ViewModel() {
    private val removingIds = MutableStateFlow(emptySet<String>())
    private val pendingIds = MutableStateFlow(emptySet<String>())
    private val selectionIds = MutableStateFlow(emptySet<String>())
    private val selectAllFailed = MutableStateFlow(false)
    private var selectAllJob: Job? = null
    private val removalJobs = mutableMapOf<String, Job>()
    private val removalGenerations = mutableMapOf<String, Long>()
    private val removalSnapshots = mutableMapOf<String, SavedEntity>()
    private var nextRemovalGeneration = 0L

    /** The long-press menu, ready for the shared menu in ticket 45. */
    val menu = StoredCardMenuState(libraryRepository, viewModelScope)

    /** Ids that are animating out and have not been deleted yet. */
    val removing: StateFlow<Set<String>> = removingIds.asStateFlow()

    /** Ids waiting out the undo window before their deletion runs. */
    val pendingRemoval: StateFlow<Set<String>> = pendingIds.asStateFlow()

    private val activeFolderId = MutableStateFlow<String?>(null)

    /** The folder filtering the list, or null for everything. */
    val activeFolder: StateFlow<String?> = activeFolderId.asStateFlow()

    /** Ids picked for a bulk action; empty means no selection mode. */
    val selection: StateFlow<Set<String>> = selectionIds.asStateFlow()

    /** A failed bulk selection read, shown once by the screen. */
    val selectAllError: StateFlow<Boolean> = selectAllFailed.asStateFlow()

    private val sort = MutableStateFlow(SavedSort.NewestSaved)

    /** The persisted list order. */
    val savedSort: StateFlow<SavedSort> = sort.asStateFlow()

    /**
     * The saved list in the chosen order. A new sort builds a new pager, so
     * the list restarts from its top.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sorted: Flow<PagingData<SavedEntity>> =
        combine(sort, activeFolderId) { order, folder -> order to folder }
            .flatMapLatest { (order, folder) ->
                Pager(
                    PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)
                ) {
                    libraryRepository.savedPaging(order, folder)
                }.flow
            }.cachedIn(viewModelScope)

    /** All folders oldest first. */
    val folders: StateFlow<List<FolderEntity>> = libraryRepository.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val query = MutableStateFlow("")

    /** The current local filter text. */
    val searchQuery: StateFlow<String> = query.asStateFlow()

    init {
        viewModelScope.launch {
            sort.value = settingsRepository.current().savedSort
        }
    }

    /**
     * The saved list narrowed by the local query. A blank query returns every
     * row, so clearing restores the full list.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val filtered: Flow<PagingData<SavedEntity>> = sorted.combine(query) { paging, text ->
        if (text.isBlank()) paging else paging.filter { it.matches(text) }
    }

    /** Stores the list order. */
    fun setSort(order: SavedSort) {
        sort.value = order
        viewModelScope.launch {
            settingsRepository.setSavedSort(order)
        }
    }

    fun unsave(articleId: String) {
        if (articleId in removingIds.value) return
        selectAllJob?.cancel()
        selectionIds.update { it - articleId }
        scheduleRemoval(listOf(articleId))
    }

    /** Restores every removal still waiting out its undo window. */
    fun undoUnsave() {
        removalJobs.values.toSet().forEach { it.cancel() }
        removalJobs.clear()
        removalGenerations.clear()
        pendingIds.value = emptySet()
        removingIds.value = emptySet()
        val snapshots = removalSnapshots.values.toList()
        removalSnapshots.clear()
        if (snapshots.isEmpty()) return
        viewModelScope.launch {
            restoreSnapshots(snapshots)
        }
    }

    /** Restores captured rows while keeping a failed image restart from losing the row. */
    private suspend fun restoreSnapshots(snapshots: List<SavedEntity>) {
        try {
            libraryRepository.restoreSaved(snapshots)
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The saved rows are restored in the store before image work starts.
        }
    }

    /** Toggles one row in the bulk selection. */
    fun toggleSelection(articleId: String) {
        selectAllJob?.cancel()
        selectionIds.update { current ->
            if (articleId in current) current - articleId else current + articleId
        }
    }

    /** Selects every saved row matching the active folder and query. */
    fun selectAllMatching() {
        selectAllJob?.cancel()
        val folder = activeFolderId.value
        val text = query.value
        selectAllJob = viewModelScope.launch {
            val ids = try {
                libraryRepository.savedInFolder(folder)
                    .filter { it.matches(text) }
                    .mapTo(mutableSetOf()) { it.articleId }
            } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                selectAllFailed.value = true
                return@launch
            }
            if (activeFolderId.value == folder && query.value == text) {
                selectionIds.value = ids
            }
        }
    }

    /** Acknowledges a failed bulk selection read. */
    fun acknowledgeSelectAllError() {
        selectAllFailed.value = false
    }

    /** Leaves selection mode with nothing picked. */
    fun clearSelection() {
        selectAllJob?.cancel()
        selectionIds.value = emptySet()
    }

    /**
     * Removes the selection through one shared undo window, so one Undo
     * brings back a bulk remove exactly like a single unsave.
     */
    fun removeSelected() {
        val ids = selectionIds.value.toList()
        if (ids.isEmpty()) return
        selectAllJob?.cancel()
        selectionIds.value = emptySet()
        scheduleRemoval(ids)
    }

    /**
     * Starts one undo window for the given rows. Each window carries a fresh
     * generation, so an older cancelled window can never delete a row that was
     * removed again after an undo.
     */
    private fun scheduleRemoval(ids: List<String>) {
        val targets = ids.toSet()
        if (targets.isEmpty()) return
        val generation = ++nextRemovalGeneration
        targets.forEach { id ->
            removalJobs.remove(id)?.cancel()
            removalGenerations[id] = generation
        }
        removingIds.update { it + targets }
        pendingIds.update { it + targets }
        val job = viewModelScope.launch {
            captureSnapshots(targets, generation)
            delay(UNSAVE_UNDO_MILLIS)
            val doomed = targets.filter {
                removalGenerations[it] == generation && it in pendingIds.value
            }
            if (doomed.isEmpty()) return@launch
            libraryRepository.unsave(doomed)
            doomed.forEach { id ->
                removalJobs.remove(id)
                removalGenerations.remove(id)
                removalSnapshots.remove(id)
            }
            removingIds.update { it - doomed.toSet() }
            pendingIds.update { it - doomed.toSet() }
        }
        targets.forEach { id -> removalJobs[id] = job }
    }

    private suspend fun captureSnapshots(targets: Set<String>, generation: Long) {
        val snapshots = try {
            libraryRepository.savedSnapshots(targets)
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        snapshots.forEach { snapshot ->
            if (removalGenerations[snapshot.articleId] == generation) {
                removalSnapshots[snapshot.articleId] = snapshot
            }
        }
    }

    /** Files the selection into a folder, or unfiles it with null. */
    fun moveSelected(folderId: String?) {
        val ids = selectionIds.value.toList()
        if (ids.isEmpty()) return
        selectAllJob?.cancel()
        selectionIds.value = emptySet()
        viewModelScope.launch {
            libraryRepository.moveToFolder(ids, folderId)
        }
    }

    /** Filters the list to one folder, or shows everything with null. */
    fun selectFolder(folderId: String?) {
        selectAllJob?.cancel()
        selectionIds.value = emptySet()
        activeFolderId.value = folderId
    }

    /** Creates a folder unless the name is blank. */
    fun createFolder(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.createFolder(
                FolderEntity(
                    folderId = UUID.randomUUID().toString(),
                    name = trimmed,
                    createdAt = clock.nowMillis()
                )
            )
        }
    }

    /** Renames a folder unless the name is blank. */
    fun renameFolder(folderId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.renameFolder(folderId, trimmed)
        }
    }

    /** Deletes a folder and unfiles its rows; showing it resets to everything. */
    fun deleteFolder(folderId: String) {
        if (activeFolderId.value == folderId) {
            selectFolder(null)
        } else {
            selectAllJob?.cancel()
            selectionIds.value = emptySet()
        }
        viewModelScope.launch {
            libraryRepository.deleteFolder(folderId)
        }
    }

    /** Narrows the list to locally matching rows. */
    fun setQuery(value: String) {
        if (value != query.value) {
            selectAllJob?.cancel()
            selectionIds.value = emptySet()
        }
        query.value = value
    }

    /** Clears the filter and restores the full list. */
    fun clearQuery() {
        selectAllJob?.cancel()
        selectionIds.value = emptySet()
        query.value = ""
    }

    /** Opens the long-press menu, resolving the link and read state first. */
    fun openMenu(saved: SavedEntity) {
        viewModelScope.launch {
            val url = runCatching { libraryRepository.articleUrl(saved.articleId) }.getOrNull()
            val isRead = runCatching { libraryRepository.isRead(saved.articleId) }
                .getOrDefault(false)
            menu.open(
                MenuArticle(
                    id = saved.articleId,
                    title = saved.title,
                    url = url,
                    sourceName = saved.sourceName,
                    isRead = isRead
                )
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
