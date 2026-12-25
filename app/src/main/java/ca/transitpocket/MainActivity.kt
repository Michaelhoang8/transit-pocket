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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
                primary = Color(0xFFFFC22E),
                onPrimary = Color(0xFF14213A),
                background = Color(0xFF16233C),
                surface = Color(0xFF16233C),
                surfaceContainer = Color(0xFF24365A),
                surfaceContainerLow = Color(0xFF1B2B4A),
                onSurface = Color(0xFFF2F7FB),
                onBackground = Color(0xFFF2F7FB),
                secondaryContainer = Color(0xFF3D5278),
                onSecondaryContainer = Color(0xFFF2F7FB),
                onSurfaceVariant = Color(0xFFC2D0E2),
                outlineVariant = Color(0xFF3D5278),
            )
        else
            lightColorScheme(
                primary = Color(0xFF0F4FC2),
                background = Color(0xFFDDEEF8),
                surface = Color(0xFFDDEEF8),
                surfaceContainer = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF4FAFD),
                onSurface = Color(0xFF14213A),
                onBackground = Color(0xFF14213A),
                secondaryContainer = Color(0xFFFFFFFF),
                onSecondaryContainer = Color(0xFF14213A),
                onSurfaceVariant = Color(0xFF3F5170),
                outlineVariant = Color(0xFFA9C3D6),
            )
    val base = Typography()
    val type =
        base.copy(
            bodyLarge = base.bodyLarge.copy(fontFamily = TextFont, fontWeight = FontWeight.Medium),
            bodyMedium =
                base.bodyMedium.copy(fontFamily = TextFont, fontWeight = FontWeight.Medium),
            bodySmall = base.bodySmall.copy(fontFamily = TextFont, fontWeight = FontWeight.Medium),
            labelLarge =
                base.labelLarge.copy(fontFamily = TextFont, fontWeight = FontWeight.ExtraBold),
        )
    MaterialTheme(colorScheme = colors, typography = type, content = content)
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
                    "Transit Pocket",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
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
                        if (screen == "data") "Close" else "About the timetable",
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
                fontFamily = SignFont,
                fontSize = 72.sp,
                lineHeight = 66.sp,
                fontWeight = FontWeight.Black,
            )
            Spacer(Modifier.height(6.dp))
            val previewLabel: @Composable () -> Unit = {
                Text(
                    if (state.preview != null) "Looking at another day" else "What's leaving soon",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            val currentTimeAction: @Composable () -> Unit = {
                if (state.preview != null)
                    TextButton(onClick = { vm.preview(null) }) { Text("Back to now") }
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
                    ServiceTime.clockLabel(state.at),
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            Spacer(Modifier.height(20.dp))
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
                StopSign(stop, state.saved.any { it.id == stop.id }) { vm.toggleSaved(stop) }
                TextButton(onClick = search, contentPadding = PaddingValues(0.dp)) {
                    Text("Change stop", fontSize = 16.sp)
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
                    fontFamily = SignFont,
                    fontWeight = FontWeight.Black,
                    fontSize = 44.sp,
                    lineHeight = 44.sp,
                    modifier = Modifier.padding(top = 38.dp, bottom = 8.dp),
                )
                Text(
                    "Type its name, or the number on the sign.",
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
                val day = ServiceTime.local(state.at).toLocalDate()
                val expired =
                    state.info?.let { day < it.firstDay || day > it.lastDay.plusDays(1) } ?: false
                Text(
                    if (expired) "This timetable has run out" else "Nothing for the next 6 hours",
                    fontSize = 23.sp,
                    modifier = Modifier.padding(vertical = 28.dp),
                )
                Text(
                    if (expired)
                        "Get a new one, or look at a day it does cover. Both are behind the i at the top."
                    else "Try another stop, or another day.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(
            state.departures,
            key = { _, it -> "${it.serviceDate}/${it.row.tripId}/${it.row.sequence}" },
        ) { order, departure ->
            DepartureRow(departure, order, ServiceTime.local(state.at).toLocalDate()) {
                vm.openTrip(departure)
            }
        }
        if (state.departures.isNotEmpty())
            item {
                Text(
                    "This is the timetable, so it can't tell you if a bus is running late.",
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
    }
}

/** A bus stop's flag: blue, with the name on it. */
@Composable
private fun StopSign(stop: Stop, saved: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color(0xFF0F4FC2), RoundedCornerShape(10.dp))
            .border(4.dp, Color.White, RoundedCornerShape(10.dp))
            .padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stop.name,
                fontFamily = SignFont,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                lineHeight = 31.sp,
                color = Color.White,
            )
            Text(
                "Stop ${stop.code.ifEmpty { stop.id }}",
                fontSize = 16.sp,
                color = Color.White,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        IconButton(onClick = toggle) {
            Icon(
                if (saved) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                if (saved) "Unsave stop" else "Save stop",
                tint = if (saved) Amber else Color.White,
            )
        }
    }
}

@Composable
private fun DepartureRow(
    departure: Departure,
    order: Int,
    boardDate: LocalDate,
    click: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clickable(onClick = click).padding(top = 20.dp)) {
        if (LocalDensity.current.fontScale > 1.3f) {
            DepartureTime(departure, boardDate)
            Vehicle(departure.row.route, departure.row.headsign, order, Modifier.fillMaxWidth())
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.widthIn(min = 92.dp).padding(end = 12.dp)) {
                    DepartureTime(departure, boardDate)
                }
                Vehicle(departure.row.route, departure.row.headsign, order, Modifier.weight(1f))
            }
        }
        Road(isTrain(departure.row.route))
    }
}

/** What it runs on: rails for a train, a road for a bus. */
@Composable
private fun Road(rails: Boolean) {
    val steel = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(13.dp)) {
        val middle = size.height / 2
        if (rails) {
            var x = 0f
            while (x < size.width) {
                drawRect(Color(0xFFA9793F), Offset(x, 3.dp.toPx()), Size(9.dp.toPx(), 7.dp.toPx()))
                x += 17.dp.toPx()
            }
            drawRect(steel, size = Size(size.width, 4.dp.toPx()))
        } else {
            drawRoundRect(Color(0xFF4B5B75), cornerRadius = CornerRadius(3.dp.toPx()))
            var x = 10.dp.toPx()
            while (x + 18.dp.toPx() < size.width) {
                val mark = Size(18.dp.toPx(), 2.dp.toPx())
                drawRect(Color.White, Offset(x, middle - 1.dp.toPx()), mark)
                x += 36.dp.toPx()
            }
        }
    }
}

@Composable
private fun DepartureTime(departure: Departure, boardDate: LocalDate) {
    Column {
        if (!departure.row.exact)
            Text("about", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            ServiceTime.local(departure.instant).format(DateTimeFormatter.ofPattern("HH:mm")),
            fontFamily = SignFont,
            fontWeight = FontWeight.Black,
            fontSize = 40.sp,
            lineHeight = 38.sp,
        )
        val marker = dateMarker(departure.instant, boardDate)
        if (marker.isNotEmpty())
            Text(marker, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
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
            Text(
                "Find a stop",
                fontFamily = SignFont,
                fontWeight = FontWeight.Black,
                fontSize = 44.sp,
                lineHeight = 44.sp,
            )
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
                Vehicle(departure.row.route, departure.row.headsign, 0, Modifier.fillMaxWidth())
                Road(isTrain(departure.row.route))
                Text(
                    "Every stop on ${departure.serviceDate}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 16.dp),
                )
            }
            items(stops, key = { it.sequence }) { row ->
                val here = row.sequence == departure.row.sequence
                val paint = lineColor(departure.row.route)
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            if (here) MaterialTheme.colorScheme.surfaceContainer
                            else Color.Transparent,
                            RoundedCornerShape(8.dp),
                        )
                        .drawBehind {
                            val at = Offset(16.dp.toPx(), size.height / 2)
                            drawLine(
                                paint,
                                at.copy(y = if (row == stops.first()) at.y else 0f),
                                at.copy(y = if (row == stops.last()) at.y else size.height),
                                9.dp.toPx(),
                            )
                            drawCircle(paint, if (here) 13.dp.toPx() else 9.dp.toPx(), at)
                            drawCircle(Color.White, if (here) 7.dp.toPx() else 5.dp.toPx(), at)
                        }
                        .padding(start = 42.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val instant = ServiceTime.instant(departure.serviceDate, row.seconds)
                    Column(Modifier.widthIn(min = 80.dp).padding(end = 12.dp)) {
                        Text(
                            ServiceTime.local(instant).format(DateTimeFormatter.ofPattern("HH:mm")),
                            fontSize = 26.sp,
                            fontFamily = SignFont,
                            fontWeight = FontWeight.Black,
                        )
                        val marker = dateMarker(instant, departure.serviceDate)
                        if (marker.isNotEmpty())
                            Text(
                                marker,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(row.stop.name, fontSize = 16.sp, lineHeight = 22.sp)
                        val restriction = boardingNote(row.pickup, row.dropoff)
                        val note =
                            listOf(if (row.exact) "" else "About then", restriction)
                                .filter { it.isNotEmpty() }
                                .joinToString(". ")
                        if (note.isNotEmpty())
                            Text(
                                note,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                    }
                }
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
            "The timetable",
            fontFamily = SignFont,
            fontSize = 60.sp,
            lineHeight = 56.sp,
            fontWeight = FontWeight.Black,
        )
        Spacer(Modifier.height(28.dp))
        Text("City of Calgary", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            "It's all on your phone, so it works with no signal.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, bottom = 24.dp),
        )
        state.info?.let { info ->
            DataRow("It covers", "${info.firstDay} to ${info.lastDay}")
            DataRow("Stops", "%,d".format(info.stops))
            DataRow("Routes", "%,d".format(info.routes))
            DataRow("Times a bus or train stops", "%,d".format(info.departures))
            DataRow("Time zone", "America/Edmonton")
            Text(
                "Fingerprint of the file it came from (SHA-256)",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 18.dp),
            )
            Text(
                info.sourceHash,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(26.dp))
        Button(
            onClick = vm::updateFeed,
            enabled = !state.updating && state.info != null,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(16.dp),
        ) {
            Text(if (state.updating) "Looking…" else "Get the newest timetable")
        }
        if (state.updating) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = vm::cancelUpdate) { Text("Stop") }
        }
        state.message?.let {
            Text(it, fontSize = 14.sp, modifier = Modifier.padding(vertical = 16.dp))
        }
        HorizontalDivider(Modifier.padding(vertical = 24.dp))
        Text("Look at another day", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            "Your phone's clock stays as it is.",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
        )
        OutlinedButton(
            onClick = {
                val date =
                    state.preview?.let { ServiceTime.local(it).toLocalDate() }
                        ?: LocalDate.of(2026, 11, 11)
                DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            TimePickerDialog(
                                    context,
                                    { _, hour, minute ->
                                        vm.preview(
                                            ServiceTime.fromLocal(
                                                LocalDate.of(year, month + 1, day)
                                                    .atTime(hour, minute)
                                            )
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
            Text("Pick a day and time")
        }
        if (state.preview != null)
            TextButton(onClick = { vm.preview(null) }) { Text("Back to now") }
        Spacer(Modifier.height(32.dp))
        Text(
            "Contains information licensed under the Open Government Licence – City of Calgary.",
            fontSize = 14.sp,
            lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "This isn't an official Calgary Transit app, and it doesn't know where the buses are right now.",
            fontSize = 14.sp,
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
