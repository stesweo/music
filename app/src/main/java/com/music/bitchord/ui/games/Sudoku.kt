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
) {
    fun copy(
        values: IntArray = this.values,
        notes: IntArray = this.notes,
        mistakes: Int = this.mistakes,
        hints: Int = this.hints,
        elapsed: Int = this.elapsed,
        status: Int = this.status,
    ) = GameState(difficulty, puzzle, solution, values, notes, mistakes, hints, elapsed, status)

    fun encode(): String = listOf(
        difficulty.name, elapsed, mistakes, hints, status,
        puzzle.joinToString(""), solution.joinToString(""), values.joinToString(""),
        notes.joinToString(","),
    ).joinToString("|")

    companion object {
        fun decode(s: String?): GameState? = try {
            val p = s!!.split("|")
            val digits = { t: String -> IntArray(81) { t[it] - '0' } }
            GameState(
                SudokuDifficulty.valueOf(p[0]), digits(p[5]), digits(p[6]), digits(p[7]),
                p[8].split(",").map { it.toInt() }.toIntArray(),
                p[2].toInt(), p[3].toInt(), p[1].toInt(), p[4].toInt(),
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
}

private fun clock(s: Int) = "%d:%02d".format(s / 60, s % 60)

private class SudokuModel(val store: SudokuStore) {
    var game by mutableStateOf<GameState?>(store.load())
    var loading by mutableStateOf(false)
    var selected by mutableStateOf(-1)
    var notesMode by mutableStateOf(false)
    var newBest by mutableStateOf(false)
    private val history = ArrayList<Pair<IntArray, IntArray>>()

    suspend fun start(d: SudokuDifficulty) {
        loading = true
        val (puzzle, solution) = withContext(Dispatchers.Default) { SudokuEngine.generate(d) }
        history.clear()
        selected = -1
        newBest = false
        game = GameState(d, puzzle, solution, puzzle.copyOf(), IntArray(81))
        loading = false
        save()
    }

    fun save() { game?.let(store::save) }

    fun tick() {
        val g = game ?: return
        if (g.status == PLAYING) game = g.copy(elapsed = g.elapsed + 1)
    }

    private fun finishIfWon(g: GameState): GameState {
        if (g.status != PLAYING) return g
        if (g.values.indices.all { g.values[it] == g.solution[it] }) {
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
            if (d == g.solution[i]) {
                for (j in 0 until 81) if (SudokuEngine.peers(i, j)) notes[j] = notes[j] and (1 shl d).inv()
            } else {
                mistakes++
            }
            game = finishIfWon(g.copy(values = values, notes = notes, mistakes = mistakes,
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

    fun retry() {
        val g = game ?: return
        history.clear()
        newBest = false
        game = GameState(g.difficulty, g.puzzle, g.solution, g.puzzle.copyOf(), IntArray(81))
        save()
    }
}

@Composable
fun SudokuHostOverlay() {
    val open by SudokuHost.open.collectAsState()
    if (!open) return
    Dialog(
        onDismissRequest = { SudokuHost.open.value = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            SudokuScreen(onClose = { SudokuHost.open.value = false })
        }
    }
}

@Composable
private fun SudokuScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val model = remember { SudokuModel(SudokuStore(ctx)) }
    val scope = rememberCoroutineScope()
    val g = model.game
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        if (model.game == null) model.start(SudokuDifficulty.EASY)
    }
    LaunchedEffect(g?.status, model.loading) {
        var n = 0
        while (g?.status == PLAYING && !model.loading) {
            delay(1000)
            model.tick()
            if (++n % 5 == 0) model.save()
        }
    }
    DisposableEffect(Unit) { onDispose { model.save() } }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, contentDescription = "close", tint = cs.onSurface) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                TextButton(onClick = { menu = true }) {
                    Text(
                        (g?.difficulty?.label ?: "sudoku") + "  ▾",
                        color = cs.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    SudokuDifficulty.entries.forEach { d ->
                        val best = model.store.best(d)
                        DropdownMenuItem(
                            text = { Text("new " + d.label + if (best > 0) "  ·  best " + clock(best) else "") },
                            onClick = {
                                menu = false
                                scope.launch { model.start(d) }
                            },
                        )
                    }
                }
            }
            Text(clock(g?.elapsed ?: 0), color = cs.onSurface, fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
        }
        Text(
            "mistakes ${g?.mistakes ?: 0}/$MAX_MISTAKES",
            color = if ((g?.mistakes ?: 0) > 0) cs.error else cs.onSurfaceVariant,
            fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        )

        if (g == null || model.loading) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                Text("making a puzzle…", color = cs.onSurfaceVariant)
            }
        } else {
            Board(model, g)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Tool("undo", { Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = cs.onSurface) }) { model.undo() }
            Tool("erase", { Icon(Icons.AutoMirrored.Rounded.Backspace, null, tint = cs.onSurface) }) { model.erase() }
            Tool(
                if (model.notesMode) "notes on" else "notes off",
                { Icon(Icons.Rounded.Edit, null, tint = if (model.notesMode) cs.primary else cs.onSurface) },
            ) { model.notesMode = !model.notesMode }
            Tool("hint ${MAX_HINTS - (g?.hints ?: 0)}", { Icon(Icons.Rounded.Lightbulb, null, tint = cs.onSurface) }) { model.hint() }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (d in 1..9) {
                val left = if (g == null) 9 else 9 - (0 until 81).count { g.values[it] == d && g.solution[it] == d }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = left > 0) { model.place(d) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        d.toString(), fontSize = 30.sp, fontWeight = FontWeight.Light,
                        color = if (left > 0) cs.primary else cs.onSurface.copy(alpha = 0.2f),
                    )
                    Text(if (left > 0) left.toString() else " ", fontSize = 11.sp, color = cs.onSurfaceVariant)
                }
            }
        }
    }

    if (g != null && g.status != PLAYING) {
        val won = g.status == WON
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (won) "solved" else "game over") },
            text = {
                Text(
                    if (won) "${g.difficulty.label} in ${clock(g.elapsed)}" +
                        (if (model.newBest) "\nnew best time" else "") +
                        (if (g.hints > 0) "\n${g.hints} hint" + (if (g.hints > 1) "s" else "") + " used" else "")
                    else "three mistakes. try the same puzzle again or start a new one.",
                )
            },
            confirmButton = {
                TextButton(onClick = { scope.launch { model.start(g.difficulty) } }) { Text("new game") }
            },
            dismissButton = {
                if (won) TextButton(onClick = onClose) { Text("close") }
                else TextButton(onClick = { model.retry() }) { Text("retry") }
            },
        )
    }
}

@Composable
private fun Tool(label: String, icon: @Composable () -> Unit, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Board(model: SudokuModel, g: GameState) {
    val cs = MaterialTheme.colorScheme
    val sel = model.selected
    val selValue = if (sel >= 0) g.values[sel] else 0
    val thin = cs.onSurface.copy(alpha = 0.18f)
    val thick = cs.onSurface.copy(alpha = 0.7f)
    Column(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.25f))
            .drawBehind {
                val w = 3.dp.toPx()
                drawLine(thick, Offset(0f, 0f), Offset(size.width, 0f), w)
                drawLine(thick, Offset(0f, size.height), Offset(size.width, size.height), w)
                drawLine(thick, Offset(0f, 0f), Offset(0f, size.height), w)
                drawLine(thick, Offset(size.width, 0f), Offset(size.width, size.height), w)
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
                        i == sel -> cs.primary.copy(alpha = 0.35f)
                        wrong || conflict -> cs.error.copy(alpha = 0.22f)
                        selValue != 0 && v == selValue -> cs.primary.copy(alpha = 0.2f)
                        sel >= 0 && SudokuEngine.peers(sel, i) -> cs.onSurface.copy(alpha = 0.08f)
                        else -> Color.Transparent
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(bg)
                            .drawBehind {
                                val rw = if (c % 3 == 2) 2.dp.toPx() else 0.5.dp.toPx()
                                val bw = if (r % 3 == 2) 2.dp.toPx() else 0.5.dp.toPx()
                                drawLine(if (c % 3 == 2) thick else thin, Offset(size.width, 0f), Offset(size.width, size.height), rw)
                                drawLine(if (r % 3 == 2) thick else thin, Offset(0f, size.height), Offset(size.width, size.height), bw)
                            }
                            .clickable { model.selected = i },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (v != 0) {
                            Text(
                                v.toString(), fontSize = 26.sp,
                                fontWeight = if (g.puzzle[i] != 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    wrong -> cs.error
                                    g.puzzle[i] != 0 -> cs.onSurface
                                    else -> cs.primary
                                },
                            )
                        } else if (g.notes[i] != 0) {
                            Column(Modifier.fillMaxSize().padding(2.dp)) {
                                for (nr in 0 until 3) {
                                    Row(Modifier.weight(1f).fillMaxWidth()) {
                                        for (nc in 0 until 3) {
                                            val d = nr * 3 + nc + 1
                                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                                if (g.notes[i] and (1 shl d) != 0) {
                                                    Text(d.toString(), fontSize = 9.sp, color = cs.onSurfaceVariant)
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
