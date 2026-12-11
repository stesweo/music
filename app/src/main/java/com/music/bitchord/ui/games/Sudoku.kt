package com.music.bitchord.ui.games

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object SudokuHost {
    val open = MutableStateFlow(false)
}

private const val PLAYING = 0
private const val WON = 1
private const val LOST = 2
private const val MAX_MISTAKES = 3
private const val MAX_HINTS = 3

private class GameState(
    val difficulty: SudokuDifficulty,
    val puzzle: IntArray,
    val solution: IntArray,
    val values: IntArray,
    val notes: IntArray,
    val mistakes: Int = 0,
    val hints: Int = 0,
    val elapsed: Int = 0,
    val status: Int = PLAYING,
    val score: Int = 0,
) {
    fun copy(
        values: IntArray = this.values,
        notes: IntArray = this.notes,
        mistakes: Int = this.mistakes,
        hints: Int = this.hints,
        elapsed: Int = this.elapsed,
        status: Int = this.status,
        score: Int = this.score,
    ) = GameState(difficulty, puzzle, solution, values, notes, mistakes, hints, elapsed, status, score)

    fun encode(): String = listOf(
        difficulty.name, elapsed, mistakes, hints, status,
        puzzle.joinToString(""), solution.joinToString(""), values.joinToString(""),
        notes.joinToString(","), score,
    ).joinToString("|")

    companion object {
        fun decode(s: String?): GameState? = try {
            val p = s!!.split("|")
            val digits = { t: String -> IntArray(81) { t[it] - '0' } }
            GameState(
                SudokuDifficulty.valueOf(p[0]), digits(p[5]), digits(p[6]), digits(p[7]),
                p[8].split(",").map { it.toInt() }.toIntArray(),
                p[2].toInt(), p[3].toInt(), p[1].toInt(), p[4].toInt(),
                p.getOrNull(9)?.toIntOrNull() ?: 0,
            ).takeIf { it.notes.size == 81 }
        } catch (_: Exception) {
            null
        }
    }
}

private class SudokuStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("sudoku", Context.MODE_PRIVATE)
    fun load(): GameState? = GameState.decode(prefs.getString("game", null))
    fun save(g: GameState) = prefs.edit().putString("game", g.encode()).apply()
    fun best(d: SudokuDifficulty): Int = prefs.getInt("best_${d.name}", 0)
    fun setBest(d: SudokuDifficulty, t: Int) = prefs.edit().putInt("best_${d.name}", t).apply()
    fun bestScore(): Int = prefs.getInt("best_score", 0)
    fun setBestScore(v: Int) = prefs.edit().putInt("best_score", v).apply()
    fun started(d: SudokuDifficulty) = prefs.getInt("started_${d.name}", 0)
    fun wins(d: SudokuDifficulty) = prefs.getInt("wins_${d.name}", 0)
    fun total(d: SudokuDifficulty) = prefs.getLong("total_${d.name}", 0L)
    fun noteStart(d: SudokuDifficulty) = prefs.edit().putInt("started_${d.name}", started(d) + 1).apply()
    fun noteWin(d: SudokuDifficulty, t: Int) = prefs.edit()
        .putInt("wins_${d.name}", wins(d) + 1).putLong("total_${d.name}", total(d) + t).apply()
}

private fun clock(s: Int) = "%d:%02d".format(s / 60, s % 60)

private class SudokuModel(val store: SudokuStore) {
    var game by mutableStateOf<GameState?>(store.load())
    var loading by mutableStateOf(false)
    var selected by mutableStateOf(-1)
    var notesMode by mutableStateOf(false)
    var newBest by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var flash by mutableStateOf(emptySet<Int>())
    var flashId by mutableStateOf(0)
    var bestScore by mutableStateOf(store.bestScore())
    private val history = ArrayList<Pair<IntArray, IntArray>>()

    suspend fun start(d: SudokuDifficulty) {
        loading = true
        paused = false
        val (puzzle, solution) = withContext(Dispatchers.Default) { SudokuEngine.generate(d) }
        history.clear()
        selected = -1
        newBest = false
        store.noteStart(d)
        game = GameState(d, puzzle, solution, puzzle.copyOf(), IntArray(81))
        loading = false
        save()
    }

    fun save() { game?.let(store::save) }

    fun tick() {
        val g = game ?: return
        if (g.status == PLAYING && !paused) game = g.copy(elapsed = g.elapsed + 1)
    }

    private fun finishIfWon(g: GameState): GameState {
        if (g.status != PLAYING) return g
        if (g.values.indices.all { g.values[it] == g.solution[it] }) {
            store.noteWin(g.difficulty, g.elapsed)
            val best = store.best(g.difficulty)
            if (best == 0 || g.elapsed < best) {
                store.setBest(g.difficulty, g.elapsed)
                newBest = true
            }
            return g.copy(status = WON)
        }
        return g
    }

    fun place(d: Int) {
        val g = game ?: return
        val i = selected
        if (i < 0 || g.status != PLAYING || g.puzzle[i] != 0 || g.values[i] == g.solution[i]) return
        val values = g.values.copyOf()
        val notes = g.notes.copyOf()
        if (notesMode) {
            if (values[i] != 0) return
            history.add(g.values to g.notes)
            notes[i] = notes[i] xor (1 shl d)
            game = g.copy(notes = notes)
        } else {
            history.add(g.values to g.notes)
            values[i] = d
            notes[i] = 0
            var mistakes = g.mistakes
            var score = g.score
            if (d == g.solution[i]) {
                for (j in 0 until 81) if (SudokuEngine.peers(i, j)) notes[j] = notes[j] and (1 shl d).inv()
                val base = 100 + 35 * g.difficulty.ordinal
                score += base
                val done = HashSet<Int>()
                val units = listOf(
                    (0 until 81).filter { SudokuEngine.row(it) == SudokuEngine.row(i) },
                    (0 until 81).filter { SudokuEngine.col(it) == SudokuEngine.col(i) },
                    (0 until 81).filter { SudokuEngine.box(it) == SudokuEngine.box(i) },
                )
                for (u in units) if (u.all { values[it] == g.solution[it] }) { score += base * 3; done.addAll(u) }
                if (done.isNotEmpty()) { flash = done; flashId++ }
            } else {
                mistakes++
            }
            if (score > bestScore) { bestScore = score; store.setBestScore(score) }
            game = finishIfWon(g.copy(values = values, notes = notes, mistakes = mistakes, score = score,
                status = if (mistakes >= MAX_MISTAKES) LOST else PLAYING))
        }
        save()
    }

    fun erase() {
        val g = game ?: return
        val i = selected
        if (i < 0 || g.status != PLAYING || g.puzzle[i] != 0 || g.values[i] == g.solution[i]) return
        if (g.values[i] == 0 && g.notes[i] == 0) return
        history.add(g.values to g.notes)
        val values = g.values.copyOf().also { it[i] = 0 }
        val notes = g.notes.copyOf().also { it[i] = 0 }
        game = g.copy(values = values, notes = notes)
        save()
    }

    fun undo() {
        val g = game ?: return
        if (g.status != PLAYING || history.isEmpty()) return
        val (v, n) = history.removeAt(history.lastIndex)
        game = g.copy(values = v, notes = n)
        save()
    }

    fun hint() {
        val g = game ?: return
        if (g.status != PLAYING || g.hints >= MAX_HINTS) return
        var i = selected
        if (i < 0 || g.puzzle[i] != 0 || g.values[i] == g.solution[i]) {
            i = (0 until 81).firstOrNull { g.values[it] != g.solution[it] } ?: return
        }
        history.add(g.values to g.notes)
        val values = g.values.copyOf().also { it[i] = g.solution[i] }
        val notes = g.notes.copyOf()
        notes[i] = 0
        for (j in 0 until 81) if (SudokuEngine.peers(i, j)) notes[j] = notes[j] and (1 shl g.solution[i]).inv()
        selected = i
        game = finishIfWon(g.copy(values = values, notes = notes, hints = g.hints + 1))
        save()
    }

    /** After three mistakes: take the last one back and carry on from just before it. */
    fun secondChance() {
        val g = game ?: return
        if (g.status != LOST) return
        if (history.isNotEmpty()) {
            val (v, n) = history.removeAt(history.lastIndex)
            game = g.copy(values = v, notes = n, mistakes = MAX_MISTAKES - 1, status = PLAYING)
        } else {
            val v = g.values.copyOf()
            for (k in 0 until 81) if (v[k] != g.solution[k]) v[k] = 0
            game = g.copy(values = v, mistakes = MAX_MISTAKES - 1, status = PLAYING)
        }
        selected = -1
        save()
    }
}

private val Bg = Color(0xFF000000)
private val Ink = Color(0xFFE6EAF2)
private val Blue = Color(0xFF6EA8FF)
private val Soft = Color(0xFF161B26)
private val Pick = Color(0xFF22406E)
private val Pink = Color(0xFF4A1C28)
private val Red = Color(0xFFFF6B7D)
private val Muted = Color(0xFF8A97AB)
private val ThinLine = Color(0xFF4A5468)
private val Button = Color(0xFF2F4F8F)
private val Panel = Color(0xFF12151C)
private val FlashBlue = Color(0xFF2F5FC4)

@Composable
fun SudokuHostOverlay() {
    val open by SudokuHost.open.collectAsState()
    if (!open) return
    Dialog(
        onDismissRequest = { SudokuHost.open.value = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
            SudokuScreen(onClose = { SudokuHost.open.value = false })
        }
    }
}

/** The library tile that opens the game, the size of the other tiles. */
@Composable
fun SudokuLibraryEntry() {
    Column(
        Modifier.padding(start = 20.dp, end = 20.dp, bottom = 26.dp).width(150.dp)
            .clip(RoundedCornerShape(12.dp)).clickable { SudokuHost.open.value = true },
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                .background(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Color(0xFF1E3C72), Color(0xFF2A5298)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.GridView, null, tint = Color.White, modifier = Modifier.size(40.dp)) }
        Spacer(Modifier.height(10.dp))
        Text(
            "sudoku", color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium, maxLines = 1,
        )
    }
}

@Composable
private fun SudokuScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val model = remember { SudokuModel(SudokuStore(ctx)) }
    val scope = rememberCoroutineScope()
    val g = model.game
    var showStats by remember { mutableStateOf(false) }
    if (showStats) {
        StatsPage(model.store) { showStats = false }
        return
    }

    LaunchedEffect(Unit) {
        if (model.game == null) model.start(SudokuDifficulty.EASY)
    }
    LaunchedEffect(g?.status, model.loading, model.paused) {
        var n = 0
        while (g?.status == PLAYING && !model.loading && !model.paused) {
            delay(1000)
            model.tick()
            if (++n % 5 == 0) model.save()
        }
    }
    DisposableEffect(Unit) { onDispose { model.save() } }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        var menu by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, contentDescription = "close", tint = Ink) }
            Text("sudoku", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 8.dp))
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable { showStats = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.BarChart, "stats", tint = Ink) }
            Spacer(Modifier.width(8.dp))
            Box {
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Button).clickable { menu = true }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) { Text("new game", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    SudokuDifficulty.entries.forEach { d ->
                        val best = model.store.best(d)
                        DropdownMenuItem(
                            text = { Text(d.label + if (best > 0) "  ·  best " + clock(best) else "") },
                            onClick = {
                                menu = false
                                scope.launch { model.start(d) }
                            },
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Soft))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("best score", color = Muted, fontSize = 13.sp)
                Text("%,d".format(model.bestScore), color = Muted, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
            Text("%,d".format(g?.score ?: 0), color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Box(Modifier.weight(1f))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Stat("difficulty", g?.difficulty?.label ?: "", Modifier.weight(1.2f))
            Stat("mistakes", "${g?.mistakes ?: 0}/$MAX_MISTAKES", Modifier.weight(1f))
            Stat("time", clock(g?.elapsed ?: 0), Modifier.weight(1f))
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(Soft)
                    .clickable { model.paused = !model.paused },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (model.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, "pause", tint = Muted)
            }
        }

        Box(Modifier.padding(horizontal = 16.dp)) {
            if (g == null || model.loading) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    Text("making a puzzle…", color = Muted)
                }
            } else if (model.paused) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).background(Soft).clickable { model.paused = false },
                    contentAlignment = Alignment.Center,
                ) { Text("paused, tap to resume", color = Ink, fontSize = 18.sp) }
            } else {
                Board(model, g)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tool(null, { Icon(Icons.AutoMirrored.Rounded.Undo, "undo", tint = Muted, modifier = Modifier.size(40.dp)) }) { model.undo() }
            Tool(null, { Icon(Icons.AutoMirrored.Rounded.Backspace, "erase", tint = Muted, modifier = Modifier.size(40.dp)) }) { model.erase() }
            Tool(if (model.notesMode) "on" else "off", { Icon(Icons.Rounded.Edit, "notes", tint = Muted, modifier = Modifier.size(40.dp)) }, model.notesMode) { model.notesMode = !model.notesMode }
            Tool("${MAX_HINTS - (g?.hints ?: 0)}", { Icon(Icons.Rounded.Lightbulb, "hint", tint = Muted, modifier = Modifier.size(40.dp)) }, true) { model.hint() }
        }

        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (d in 1..9) {
                val left = if (g == null) 9 else 9 - (0 until 81).count { g.values[it] == d && g.solution[it] == d }
                Text(
                    d.toString(), fontSize = 48.sp, fontWeight = FontWeight.Light, color = Blue,
                    modifier = Modifier.weight(1f).alpha(if (left > 0) 1f else 0.2f)
                        .clickable(enabled = left > 0) { model.place(d) },
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.weight(1f))
    }

    if (g != null && g.status != PLAYING) {
        val won = g.status == WON
        SudokuAlert(
            title = if (won) "solved" else "game over",
            big = if (won) clock(g.elapsed) else "$MAX_MISTAKES/$MAX_MISTAKES",
            message = if (won) {
                g.difficulty.label + " · score %,d".format(g.score) +
                    (if (model.newBest) "\nnew best time" else "") +
                    (if (g.hints > 0) "\n${g.hints} hint" + (if (g.hints > 1) "s" else "") + " used" else "")
            } else "three mistakes. take the last one back and carry on, or start fresh.",
            primary = if (won) "new game" else "second chance",
            onPrimary = { if (won) scope.launch { model.start(g.difficulty) } else model.secondChance() },
            secondary = if (won) "close" else "new game",
            onSecondary = { if (won) onClose() else scope.launch { model.start(g.difficulty) } },
        )
    }
}

@Composable
private fun StatsPage(store: SudokuStore, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "back", tint = Ink) }
            Text("sudoku stats", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
        var wins = 0
        var started = 0
        SudokuDifficulty.entries.forEach { wins += store.wins(it); started += store.started(it) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Stat("played", started.toString(), Modifier.weight(1f))
            Stat("won", wins.toString(), Modifier.weight(1f))
            Stat("win rate", if (started > 0) "${wins * 100 / started}%" else "-", Modifier.weight(1f))
        }
        SudokuDifficulty.entries.forEach { d ->
            val w = store.wins(d)
            val best = store.best(d)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp)).background(Panel).padding(16.dp),
            ) {
                Text(d.label, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    Stat("won", "$w/${store.started(d)}", Modifier.weight(1f))
                    Stat("best", if (best > 0) clock(best) else "-", Modifier.weight(1f))
                    Stat("average", if (w > 0) clock((store.total(d) / w).toInt()) else "-", Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 15.sp)
        Text(value, color = Muted, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Tool(badge: String?, icon: @Composable () -> Unit, badgeOn: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(10.dp)) {
        icon()
        if (badge != null) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-6).dp)
                    .clip(RoundedCornerShape(50)).background(if (badgeOn) Blue else Muted)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) { Text(badge, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun Board(model: SudokuModel, g: GameState) {
    val sel = model.selected
    val selValue = if (sel >= 0) g.values[sel] else 0
    val flashAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(model.flashId) {
        if (model.flashId > 0) {
            flashAlpha.snapTo(1f)
            flashAlpha.animateTo(0f, androidx.compose.animation.core.tween(900))
        }
    }
    Column(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .background(Bg)
            .drawWithContent {
                drawContent()
                val ow = 3.dp.toPx()
                drawRect(
                    Ink, topLeft = Offset(ow / 2, ow / 2),
                    size = Size(size.width - ow, size.height - ow), style = Stroke(ow),
                )
            }
            .padding(3.dp)
            .drawWithContent {
                drawContent()
                val cell = size.width / 9f
                for (k in 1..8) {
                    val thick = k % 3 == 0
                    val color = if (thick) Ink else ThinLine
                    val w = if (thick) 2.dp.toPx() else 1.dp.toPx()
                    drawLine(color, Offset(k * cell, 0f), Offset(k * cell, size.height), w)
                    drawLine(color, Offset(0f, k * cell), Offset(size.width, k * cell), w)
                }
            },
    ) {
        for (r in 0 until 9) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                for (c in 0 until 9) {
                    val i = r * 9 + c
                    val v = g.values[i]
                    val wrong = v != 0 && v != g.solution[i]
                    val conflict = v != 0 && (0 until 81).any { SudokuEngine.peers(i, it) && g.values[it] == v }
                    val bg: Color = when {
                        wrong || conflict -> Pink
                        i == sel -> Pick
                        selValue != 0 && v == selValue -> Pick
                        sel >= 0 && SudokuEngine.peers(sel, i) -> Soft
                        else -> Color.Transparent
                    }
                    val shown = if (i in model.flash && flashAlpha.value > 0f)
                        androidx.compose.ui.graphics.lerp(bg.takeIf { it != Color.Transparent } ?: Bg, FlashBlue, flashAlpha.value)
                    else bg
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(shown).clickable { model.selected = i },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (v != 0) {
                            Text(
                                v.toString(), fontSize = 30.sp, fontWeight = FontWeight.Normal,
                                fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                                textAlign = TextAlign.Center,
                                style = androidx.compose.ui.text.TextStyle(
                                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                                    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                                    ),
                                ),
                                color = when {
                                    wrong -> Red
                                    g.puzzle[i] != 0 -> Ink
                                    else -> Blue
                                },
                            )
                        } else if (g.notes[i] != 0) {
                            Column(Modifier.fillMaxSize().padding(3.dp)) {
                                for (nr in 0 until 3) {
                                    Row(Modifier.weight(1f).fillMaxWidth()) {
                                        for (nc in 0 until 3) {
                                            val d = nr * 3 + nc + 1
                                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                                if (g.notes[i] and (1 shl d) != 0) {
                                                    Text(d.toString(), fontSize = 10.sp, color = Muted)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** An Apple Music style alert: a rounded dark card, centred text, stacked pill buttons. */
@Composable
private fun SudokuAlert(
    title: String,
    big: String,
    message: String,
    primary: String,
    onPrimary: () -> Unit,
    secondary: String,
    onSecondary: () -> Unit,
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(0xFF1C1C1E)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Text(
                big, color = if (title == "solved") Blue else Red,
                fontSize = 46.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(message, color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Button).clickable { onPrimary() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(primary, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF2C2C2E)).clickable { onSecondary() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(secondary, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
        }
    }
}
