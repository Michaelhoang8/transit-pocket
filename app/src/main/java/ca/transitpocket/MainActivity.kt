package ca.transitpocket

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ca.transitpocket.core.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TransitTheme { TransitApp() } }
    }
}

@Composable
private fun TransitTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val activity = LocalContext.current as Activity
    SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val colors =
        if (dark)
            darkColorScheme(
                primary = Color(0xFFADC6FF),
                background = Color(0xFF131720),
                surface = Color(0xFF131720),
                surfaceContainer = Color(0xFF202632),
            )
        else
            lightColorScheme(
                primary = Color(0xFF174FDB),
                background = Color(0xFFF6F5F0),
                surface = Color(0xFFF6F5F0),
                surfaceContainer = Color(0xFFECEBE5),
                onSurface = Color(0xFF171C24),
            )
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransitApp(vm: TransitViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf("board") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { message ->
            snackbar.showSnackbar(message)
            vm.clearMessage(message)
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(30000)
                if (!state.loading && state.info != null) vm.refreshBoard()
            }
        }
    }
    BackHandler(screen != "board" && !searching && state.trip == null) { screen = "board" }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        )
                    )
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "CALGARY",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        searching = true
                        vm.search("")
                    },
                    enabled = state.info != null,
                ) {
                    Icon(Icons.Outlined.Search, "Find stop")
                }
                IconButton(onClick = { screen = if (screen == "data") "board" else "data" }) {
                    Icon(
                        if (screen == "data") Icons.Outlined.Close else Icons.Outlined.Info,
                        if (screen == "data") "Close data" else "Schedule data",
                    )
                }
            }
        },
    ) { padding ->
        if (screen == "data") DataScreen(state, vm, Modifier.padding(padding))
        else
            Board(
                state,
                vm,
                {
                    searching = true
                    vm.search("")
                },
                Modifier.padding(padding),
            )
    }
    if (searching)
        SearchSheet(state, vm) {
            searching = false
            vm.cancelSearch()
        }
    state.trip?.let { TripSheet(it.first, it.second, vm::closeTrip) }
}

@Composable
private fun Board(state: BoardState, vm: TransitViewModel, search: () -> Unit, modifier: Modifier) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 32.dp),
    ) {
        item {
            Text(
                "Departures",
                fontSize = 44.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-1.5).sp,
            )
            Spacer(Modifier.height(20.dp))
            val previewLabel: @Composable () -> Unit = {
                Text(
                    if (state.preview != null) "HISTORICAL PREVIEW" else "SCHEDULED SERVICE",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val currentTimeAction: @Composable () -> Unit = {
                if (state.preview != null)
                    TextButton(onClick = { vm.preview(null) }) { Text("Use current time") }
            }
            if (LocalDensity.current.fontScale > 1.3f) {
                Column(Modifier.fillMaxWidth()) {
                    previewLabel()
                    currentTimeAction()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    previewLabel()
                    currentTimeAction()
                }
            }
            if (state.at != java.time.Instant.EPOCH)
                Text(
                    state.at
                        .atZone(ServiceTime.zone)
                        .format(DateTimeFormatter.ofPattern("EEE d MMM · HH:mm z")),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            Spacer(Modifier.height(24.dp))
            if (state.saved.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.saved.forEach { stop ->
                        FilterChip(
                            selected = state.stop?.id == stop.id,
                            onClick = { vm.select(stop) },
                            label = { Text(stop.code.ifEmpty { stop.id }) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Favorite, null, Modifier.size(16.dp))
                            },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            val stop = state.stop
            if (stop != null) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stop.name,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 29.sp,
                        )
                        Text(
                            "Stop ${stop.code.ifEmpty { stop.id }} · ID ${stop.id}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    IconButton(onClick = { vm.toggleSaved(stop) }) {
                        Icon(
                            if (state.saved.any { it.id == stop.id }) Icons.Outlined.Favorite
                            else Icons.Outlined.FavoriteBorder,
                            if (state.saved.any { it.id == stop.id }) "Unsave stop" else "Save stop",
                        )
                    }
                }
                TextButton(onClick = search, contentPadding = PaddingValues(0.dp)) {
                    Text("Change stop")
                }
            }
            if (state.loading)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
            if (state.error != null) {
                Text(
                    state.error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
                Button(onClick = vm::refreshBoard) { Text("Try again") }
            } else if (!state.loading && stop == null) {
                Text(
                    "Choose a stop",
                    fontSize = 28.sp,
                    modifier = Modifier.padding(top = 38.dp, bottom = 12.dp),
                )
                Text(
                    "Search by name or stop number.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = search,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(17.dp),
                ) {
                    Text("Find a stop", fontSize = 16.sp)
                }
            }
            if (!state.loading && stop != null && state.departures.isEmpty()) {
                val day = state.at.atZone(ServiceTime.zone).toLocalDate()
                val expired =
                    state.info?.let { day < it.firstDay || day > it.lastDay.plusDays(1) } ?: false
                Text(
                    if (expired) "Outside this schedule" else "No departures in the next 6 hours",
                    fontSize = 23.sp,
                    modifier = Modifier.padding(vertical = 28.dp),
                )
                Text(
                    if (expired)
                        "Update the feed or choose a labelled historical preview in Schedule data."
                    else "Try another stop or check the schedule date.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(
            state.departures,
            key = { "${it.serviceDate}/${it.row.tripId}/${it.row.sequence}" },
        ) { departure ->
            DepartureRow(departure, state.at.atZone(ServiceTime.zone).toLocalDate()) {
                vm.openTrip(departure)
            }
        }
        if (state.departures.isNotEmpty())
            item {
                Text(
                    "Timetable only · no live arrivals\nEstimated times are provided by the publisher.",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
    }
}

@Composable
private fun DepartureRow(departure: Departure, boardDate: LocalDate, click: () -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    val large = LocalDensity.current.fontScale > 1.3f
    if (large) {
        Column(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 22.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    departure.row.route,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
                DepartureTime(departure, boardDate)
            }
            Text(
                departure.row.headsign,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                if (departure.row.exact) "Exact timepoint" else "Estimated",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            departure.row.route,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = (-2).sp,
            modifier = Modifier.widthIn(min = 76.dp),
        )
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                departure.row.headsign,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 21.sp,
            )
            Text(
                if (departure.row.exact) "Exact timepoint" else "Estimated",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
        DepartureTime(departure, boardDate)
    }
}

@Composable
private fun DepartureTime(departure: Departure, boardDate: LocalDate) {
    Column(horizontalAlignment = Alignment.End) {
        Text(
            departure.instant.atZone(ServiceTime.zone).format(DateTimeFormatter.ofPattern("HH:mm")),
            fontSize = 29.sp,
            fontFamily = FontFamily.Monospace,
            letterSpacing = (-1.5).sp,
        )
        val marker = dateMarker(departure.instant, boardDate)
        if (marker.isNotEmpty())
            Text(marker, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(state: BoardState, vm: TransitViewModel, close: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Text("Find a stop", fontSize = 28.sp, fontWeight = FontWeight.Medium)
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it.take(160)
                    vm.search(query)
                },
                label = { Text("Name or stop number") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
            )
            if (state.searchLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                items(state.search, key = { it.id }) { stop ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable {
                                vm.select(stop)
                                close()
                            }
                            .padding(vertical = 16.dp)
                    ) {
                        Text(stop.name, fontSize = 18.sp, lineHeight = 24.sp)
                        Text(
                            "Stop ${stop.code.ifEmpty { stop.id }} · ID ${stop.id}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 5.dp),
                        )
                    }
                    HorizontalDivider()
                }
                if (!state.searchLoading && state.search.isEmpty())
                    item { Text("No matching stops", Modifier.padding(vertical = 24.dp)) }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripSheet(departure: Departure, stops: List<TripStop>, close: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        ) {
            item {
                Text(
                    "${departure.row.route}  ${departure.row.headsign}",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "Scheduled trip · ${departure.serviceDate}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
                )
            }
            items(stops, key = { it.sequence }) { row ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            if (row.sequence == departure.row.sequence)
                                MaterialTheme.colorScheme.surfaceContainer
                            else Color.Transparent
                        )
                        .padding(vertical = 17.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val instant = ServiceTime.instant(departure.serviceDate, row.seconds)
                    Column(Modifier.widthIn(min = 80.dp).padding(end = 12.dp)) {
                        Text(
                            instant
                                .atZone(ServiceTime.zone)
                                .format(DateTimeFormatter.ofPattern("HH:mm")),
                            fontSize = 21.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        val marker = dateMarker(instant, departure.serviceDate)
                        if (marker.isNotEmpty())
                            Text(
                                marker,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(row.stop.name, fontSize = 16.sp, lineHeight = 22.sp)
                        val restriction = boardingNote(row.pickup, row.dropoff)
                        Text(
                            "${if(row.exact) "Exact" else "Estimated"}${if(restriction.isEmpty()) "" else " · $restriction"}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun DataScreen(state: BoardState, vm: TransitViewModel, modifier: Modifier) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)
    ) {
        Text(
            "Schedule data",
            fontSize = 36.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1).sp,
        )
        Spacer(Modifier.height(28.dp))
        Text("City of Calgary", fontSize = 23.sp, fontWeight = FontWeight.Medium)
        Text(
            "Offline GTFS timetable",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, bottom = 24.dp),
        )
        state.info?.let { info ->
            DataRow("Service dates", "${info.firstDay} — ${info.lastDay}")
            DataRow("Stops", "%,d".format(info.stops))
            DataRow("Routes", "%,d".format(info.routes))
            DataRow("Stop-times", "%,d".format(info.departures))
            DataRow("Timezone", "America/Edmonton")
            Text(
                "Source SHA-256",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 18.dp),
            )
            Text(
                info.sourceHash,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(26.dp))
        Button(
            onClick = vm::updateFeed,
            enabled = !state.updating && state.info != null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(16.dp),
        ) {
            Text(if (state.updating) "Checking publisher…" else "Check for a new schedule")
        }
        if (state.updating) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = vm::cancelUpdate) { Text("Cancel update") }
        }
        state.message?.let {
            Text(it, fontSize = 14.sp, modifier = Modifier.padding(vertical = 16.dp))
        }
        HorizontalDivider(Modifier.padding(vertical = 24.dp))
        Text("Historical preview", fontSize = 23.sp, fontWeight = FontWeight.Medium)
        Text(
            "Inspect a chosen date without changing the device clock.",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
        )
        OutlinedButton(
            onClick = {
                val date =
                    state.preview?.atZone(ServiceTime.zone)?.toLocalDate()
                        ?: LocalDate.of(2026, 11, 11)
                DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            TimePickerDialog(
                                    context,
                                    { _, hour, minute ->
                                        vm.preview(
                                            LocalDate.of(year, month + 1, day)
                                                .atTime(hour, minute)
                                                .atZone(ServiceTime.zone)
                                                .toInstant()
                                        )
                                    },
                                    8,
                                    0,
                                    true,
                                )
                                .show()
                        },
                        date.year,
                        date.monthValue - 1,
                        date.dayOfMonth,
                    )
                    .show()
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text("Choose preview date and time")
        }
        if (state.preview != null)
            TextButton(onClick = { vm.preview(null) }) { Text("Return to current time") }
        Spacer(Modifier.height(32.dp))
        Text(
            "Contains information licensed under the Open Government Licence – City of Calgary.",
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Independent project. No live vehicle locations, arrival predictions or Calgary Transit affiliation.",
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp, bottom = 32.dp),
        )
    }
}

@Composable
private fun DataRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1.5f))
    }
    HorizontalDivider()
}
