package ca.transitpocket

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import ca.transitpocket.core.*
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class BoardState(
    val loading: Boolean = true,
    val stop: Stop? = null,
    val departures: List<Departure> = emptyList(),
    val saved: List<Stop> = emptyList(),
    val search: List<Stop> = emptyList(),
    val searchLoading: Boolean = false,
    val info: FeedInfo? = null,
    val at: Instant = Instant.EPOCH,
    val preview: Instant? = null,
    val message: String? = null,
    val error: String? = null,
    val updating: Boolean = false,
    val trip: Pair<Departure, List<TripStop>>? = null,
)

class TransitViewModel(application: Application, private val savedState: SavedStateHandle) :
    AndroidViewModel(application) {
    private val app = application as TransitApplication
    private val mutable = MutableStateFlow(BoardState())
    val state = mutable.asStateFlow()
    private val boardRequests = LatestRequest(viewModelScope)
    private val searchRequests = LatestRequest(viewModelScope)
    private val tripRequests = LatestRequest(viewModelScope)
    private val clock = ScheduleClock()
    private var selectedId: String? = null
    private var updateJob: Job? = null
    private val choices = Mutex()
    private var searchText: String? = null

    init {
        viewModelScope.launch {
            try {
                app.schedules.initialize()
                val restoredStop = savedState.get<String>("stop")
                val restoredPreview = savedState.get<String>("preview")
                val persisted =
                    withContext(Dispatchers.IO) {
                        Triple(
                            app.users.value("selected"),
                            app.users.value("preview"),
                            app.users.saved(),
                        )
                    }
                selectedId = restoredStop ?: persisted.first
                val preview = (restoredPreview ?: persisted.second)?.let(Instant::parse)
                mutable.update { it.copy(saved = persisted.third, preview = preview) }
                refreshBoard()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                mutable.update {
                    it.copy(loading = false, error = failure.message ?: "Schedule unavailable")
                }
            }
        }
    }

    fun refreshBoard() {
        val id = selectedId
        val preview = mutable.value.preview
        val at = clock.now(preview)
        mutable.update { it.copy(loading = true, error = null) }
        boardRequests.launch(
            work = {
                withContext(Dispatchers.IO) {
                    try {
                        app.schedules.acquire().use { read ->
                            val stop = id?.let(read::stop)
                            BoardResult(
                                stop,
                                if (stop != null) DepartureQuery().run(read, stop.id, at)
                                else emptyList(),
                                read.info,
                                null,
                            )
                        }
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        BoardResult(null, emptyList(), null, failure.message)
                    }
                }
            },
            publish = { result ->
                mutable.update {
                    it.copy(
                        loading = false,
                        stop = result.stop,
                        departures = result.departures,
                        info = result.info,
                        at = at,
                        error = result.error,
                    )
                }
            },
        )
    }

    fun select(stop: Stop) {
        persist({ app.users.set("selected", stop.id) }) {
            selectedId = stop.id
            savedState["stop"] = stop.id
            mutable.update { it.copy(trip = null) }
            tripRequests.cancel()
            refreshBoard()
        }
    }

    fun preview(instant: Instant?) {
        persist({ app.users.set("preview", instant?.toString()) }) {
            savedState["preview"] = instant?.toString()
            mutable.update { it.copy(preview = instant, trip = null) }
            tripRequests.cancel()
            refreshBoard()
        }
    }

    fun search(text: String) {
        searchText = text
        mutable.update { it.copy(searchLoading = true) }
        searchRequests.launch(
            work = {
                delay(150)
                withContext(Dispatchers.IO) {
                    guarded { app.schedules.acquire().use { it.search(text.take(160)) } }
                }
            },
            publish = { result ->
                mutable.update {
                    it.copy(
                        search = result.getOrDefault(emptyList()),
                        searchLoading = false,
                        message = result.exceptionOrNull()?.message,
                    )
                }
            },
        )
    }

    fun cancelSearch() {
        searchText = null
        searchRequests.cancel()
        mutable.update { it.copy(searchLoading = false) }
    }

    fun toggleSaved(stop: Stop) {
        persist({
            if (app.users.saved().any { it.id == stop.id }) app.users.remove(stop.id)
            else app.users.save(stop)
            app.users.saved()
        }) { next ->
            mutable.update { it.copy(saved = next) }
        }
    }

    fun openTrip(departure: Departure) {
        tripRequests.launch(
            work = {
                withContext(Dispatchers.IO) {
                    guarded { app.schedules.acquire().use { tripForDeparture(it, departure) } }
                }
            },
            publish = { result ->
                mutable.update {
                    it.copy(
                        trip = result.getOrNull()?.let { rows -> departure to rows },
                        message = result.exceptionOrNull()?.message,
                    )
                }
            },
        )
    }

    fun closeTrip() {
        tripRequests.cancel()
        mutable.update { it.copy(trip = null) }
    }

    fun updateFeed() {
        if (updateJob?.isActive == true) return
        mutable.update { it.copy(updating = true, message = null) }
        updateJob =
            viewModelScope.launch {
                val before = app.schedules.sourceHash()
                try {
                    val message = app.updater.refresh()
                    tripRequests.cancel()
                    searchRequests.cancel()
                    mutable.update {
                        it.copy(
                            message = message,
                            trip = null,
                            search = emptyList(),
                            searchLoading = false,
                        )
                    }
                    refreshBoard()
                    searchText?.let(::search)
                } catch (failure: Exception) {
                    val changed = app.schedules.sourceHash() != before
                    if (changed) {
                        tripRequests.cancel()
                        searchRequests.cancel()
                        mutable.update {
                            it.copy(trip = null, search = emptyList(), searchLoading = false)
                        }
                        refreshBoard()
                        searchText?.let(::search)
                    }
                    mutable.update {
                        it.copy(
                            message =
                                when {
                                    changed -> "New schedule installed. Completion was interrupted."
                                    failure is CancellationException ->
                                        "Update stopped · saved schedule retained"
                                    else ->
                                        "Update failed · saved schedule retained. ${failure.message}"
                                }
                        )
                    }
                    if (failure is CancellationException) throw failure
                } finally {
                    mutable.update { it.copy(updating = false) }
                }
            }
    }

    fun cancelUpdate() {
        updateJob?.cancel()
        mutable.update { it.copy(message = "Stopping update…") }
    }

    fun clearMessage(message: String) {
        mutable.update { if (it.message == message) it.copy(message = null) else it }
    }

    private fun <T> persist(work: () -> T, after: (T) -> Unit) {
        viewModelScope.launch {
            choices.withLock {
                try {
                    after(withContext(Dispatchers.IO) { work() })
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    mutable.update {
                        it.copy(message = "Could not save choice: ${failure.message}")
                    }
                }
            }
        }
    }

    private inline fun <T> guarded(work: () -> T): Result<T> =
        try {
            Result.success(work())
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            Result.failure(failure)
        }

    private data class BoardResult(
        val stop: Stop?,
        val departures: List<Departure>,
        val info: FeedInfo?,
        val error: String?,
    )
}
