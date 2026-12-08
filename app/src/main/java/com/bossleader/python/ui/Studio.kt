package com.bossleader.python.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bossleader.python.R
import com.bossleader.python.StudioState
import com.bossleader.python.editor.EditorBuffer
import com.bossleader.python.editor.SourceLanguage
import com.bossleader.python.terminal.terminalView
import com.bossleader.python.workspace.Entry
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.SelectionMovement

internal val EditorBg = Color(0xff1f1f1f)
internal val Header = Color(0xff181818)
internal val Panel = Color(0xff252526)
internal val Active = Color(0xff262626)
internal val Line = Color(0xff303030)
internal val TextColor = Color(0xffcccccc)
internal val Muted = Color(0xff858585)
internal val Blue = Color(0xff0078d4)
internal val Green = Color(0xff89d185)
internal val Selected = Color(0xff25364a)
internal const val Motion = 170
private val theme = darkColorScheme(
    primary = Blue, onPrimary = Color.White, surface = Panel, onSurface = TextColor,
    surfaceVariant = Active, onSurfaceVariant = TextColor, background = EditorBg, onBackground = TextColor,
    outline = Muted, outlineVariant = Line
)

@Composable
internal fun Action(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    tint: Color = TextColor,
    size: Int = 42,
    modifier: Modifier = Modifier,
    click: () -> Unit
) {
    IconButton(onClick = click, enabled = enabled, modifier = modifier.size(size.dp)) {
        Icon(icon, label, Modifier.size(20.dp), tint = if (enabled) tint else Muted.copy(alpha = .55f))
    }
}

private data class NamePrompt(val title: String, val initial: String = "", val handle: (String) -> Unit)

@Composable
internal fun Studio(state: StudioState) {
    MaterialTheme(colorScheme = theme) {
        var namePrompt by remember { mutableStateOf<NamePrompt?>(null) }
        var deleting by remember { mutableStateOf<String?>(null) }
        var pickProject by remember { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val snackbar = remember { SnackbarHostState() }
        val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            if (it.isNotEmpty()) state.importFiles(it)
        }
        val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
            if (it != null) state.importProject(it)
        }
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
            if (it != null) state.export(it)
        }
        val preview = state.preview
        LaunchedEffect(state.notice) {
            val message = state.notice ?: return@LaunchedEffect
            snackbar.showSnackbar(message, withDismissAction = true)
            if (state.notice == message) state.notice = null
        }
        LaunchedEffect(preview) {
            if (preview != null) {
                state.active?.view?.clearFocus()
                focus.clearFocus()
                keyboard?.hide()
            }
        }
        BackHandler(preview != null || state.drawer || state.search || state.miniTools || state.terminal) {
            when {
                preview != null -> state.closePreview()
                state.drawer -> state.drawer = false
                state.search -> { state.search = false; state.active?.view?.searcher?.stopSearch() }
                state.miniTools -> state.miniTools = false
                state.maximized -> state.maximized = false
                state.terminal -> state.toggleTerminal()
            }
        }

        Box(Modifier.fillMaxSize().background(Header).safeDrawingPadding().imePadding()) {
            if (preview == null) {
                EditorScreen(state) {
                    state.active?.view?.clearFocus()
                    keyboard?.hide()
                    state.openDrawer()
                }
            }
            AnimatedVisibility(preview != null, enter = fadeIn(tween(Motion)), exit = fadeOut(tween(Motion))) {
                if (preview != null) WebPreview(preview, state::closePreview)
            }
            AnimatedVisibility(state.drawer && preview == null, enter = fadeIn(tween(Motion)), exit = fadeOut(tween(Motion))) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)).clickable { state.drawer = false })
            }
            AnimatedVisibility(
                state.drawer && preview == null,
                enter = slideInHorizontally(tween(Motion)) { -it },
                exit = slideOutHorizontally(tween(Motion)) { -it }
            ) {
                Explorer(
                    state,
                    create = { folder -> namePrompt = NamePrompt(if (folder) "New folder" else "New file") { state.createPath(it, folder) } },
                    fileAction = { action, entry ->
                        val path = entry.path
                        when (action) {
                            "New file", "New folder" -> namePrompt = NamePrompt(action, "$path/") {
                                state.createPath(it, action == "New folder")
                            }
                            "Rename" -> namePrompt = NamePrompt("Rename", path) { state.transfer(path, it, true) }
                            "Copy" -> namePrompt = NamePrompt("Copy to", path) { state.transfer(path, it, false) }
                            "Move" -> namePrompt = NamePrompt("Move to", path) { state.transfer(path, it, true) }
                            "Delete" -> deleting = path
                        }
                    },
                    chooseProject = { pickProject = true },
                    newProject = { namePrompt = NamePrompt("New project", handle = state::newProject) },
                    importFiles = { importFiles.launch(arrayOf("*/*")) },
                    importFolder = { importFolder.launch(null) },
                    export = { export.launch("${state.project}.zip") },
                    settings = { settings = true }
                )
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 50.dp))
        }

        namePrompt?.let { prompt ->
            var text by remember(prompt) { mutableStateOf(prompt.initial) }
            AlertDialog(
                onDismissRequest = { namePrompt = null },
                title = { Text(prompt.title) },
                text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name or path") }) },
                confirmButton = {
                    TextButton(enabled = text.isNotBlank() && !state.operating, onClick = {
                        namePrompt = null
                        prompt.handle(text.trim())
                    }) { Text("Confirm") }
                },
                dismissButton = { TextButton(onClick = { namePrompt = null }) { Text("Cancel") } }
            )
        }
        deleting?.let { path ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete ${path.substringAfterLast('/')}?") },
                confirmButton = { TextButton(onClick = { deleting = null; state.delete(path) }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
            )
        }
        if (pickProject) {
            AlertDialog(
                onDismissRequest = { pickProject = false },
                title = { Text("Open project") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(state.projects) { name ->
                            Text(
                                name, Modifier.fillMaxWidth()
                                    .clickable { pickProject = false; state.switchProject(name) }
                                    .padding(vertical = 12.dp),
                                color = if (state.project == name) Green else TextColor
                            )
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { pickProject = false }) { Text("Cancel") } }
            )
        }
        if (settings) {
            AlertDialog(
                onDismissRequest = { settings = false },
                title = { Text("Settings") },
                text = {
                    Column {
                        Text("Editor font size · ${state.fontSize}")
                        Slider(state.fontSize.toFloat(), { state.resizeFont(it.toInt()) }, valueRange = 10f..26f, steps = 15)
                    }
                },
                confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } }
            )
        }
    }
}

@Composable
private fun EditorScreen(state: StudioState, openExplorer: () -> Unit) {
    val file = state.active
    BoxWithConstraints(Modifier.fillMaxSize().background(EditorBg)) {
        val terminalHeight = (maxHeight * .42f).coerceAtMost(143.dp)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(57.dp).background(Header)) {
                Action(Icons.Outlined.Menu, "Explorer", modifier = Modifier.align(Alignment.CenterStart), size = 48, click = openExplorer)
                Text(
                    file?.path?.substringAfterLast('/').orEmpty(),
                    Modifier.align(Alignment.Center).padding(start = 88.dp, end = 88.dp),
                    color = TextColor, fontWeight = FontWeight.Medium, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Row(Modifier.align(Alignment.CenterEnd)) {
                    Action(Icons.Outlined.Search, "Find", file != null, click = { state.search = !state.search })
                    Action(Icons.Outlined.PlayArrow, "Run", file != null && !state.operating, Green, click = state::run)
                }
            }
            HorizontalDivider(color = Line)
            if (state.tabs.isNotEmpty()) Tabs(state)
            if (state.maximized && state.terminal) {
                Terminal(state, Modifier.weight(1f))
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (file != null) {
                        AndroidView(
                            factory = { FrameLayout(it) },
                            modifier = Modifier.fillMaxSize().padding(top = 12.dp),
                            update = { host ->
                                if (host.getChildAt(0) !== file.view) {
                                    host.removeAllViews()
                                    (file.view.parent as? ViewGroup)?.removeView(file.view)
                                    host.addView(file.view, FrameLayout.LayoutParams(-1, -1))
                                }
                            },
                            onRelease = { it.removeAllViews() }
                        )
                    }
                    if (file != null && state.search && !file.view.isReleased) {
                        key(file) { Search(file) { state.search = false } }
                    }
                }
                AnimatedVisibility(
                    state.terminal, enter = expandVertically(tween(Motion), expandFrom = Alignment.Bottom),
                    exit = shrinkVertically(tween(Motion), shrinkTowards = Alignment.Bottom)
                ) { Terminal(state, Modifier.fillMaxWidth().height(terminalHeight)) }
            }
            AnimatedVisibility(
                state.miniTools && file != null && !state.maximized,
                enter = expandVertically(tween(Motion), expandFrom = Alignment.Bottom),
                exit = shrinkVertically(tween(Motion), shrinkTowards = Alignment.Bottom)
            ) {
                if (file != null) MiniTools(file) { state.miniTools = false }
            }
            HorizontalDivider(color = Line)
            Row(Modifier.fillMaxWidth().height(49.dp).background(Header), horizontalArrangement = Arrangement.SpaceEvenly) {
                Action(Icons.Outlined.Terminal, "Terminal", state.project.isNotEmpty(), if (state.terminal) Green else TextColor, click = state::toggleTerminal)
                Action(Icons.Outlined.Code, "Coding tools", file != null && !state.maximized, if (state.miniTools) Green else TextColor) { state.miniTools = !state.miniTools }
                Action(Icons.AutoMirrored.Outlined.Undo, "Undo", file != null && !state.maximized) { file?.view?.undo() }
                Action(Icons.AutoMirrored.Outlined.Redo, "Redo", file != null && !state.maximized) { file?.view?.redo() }
                Action(Icons.Outlined.ContentCopy, "Copy", file != null && !state.maximized) { file?.view?.copyText(false) }
                Action(Icons.Outlined.ContentCut, "Cut", file != null && !state.maximized) { file?.view?.let { if (it.cursor.isSelected) it.cutText() } }
                Action(Icons.Outlined.ContentPaste, "Paste", file != null && !state.maximized) { file?.view?.pasteText() }
            }
        }
    }
}

@Composable
private fun Tabs(state: StudioState) {
    Row(Modifier.fillMaxWidth().background(Header).horizontalScroll(rememberScrollState())) {
        state.tabs.forEach { buffer ->
            key(buffer) {
                val selected = state.active === buffer
                val background by animateColorAsState(if (selected) Active else Header, tween(Motion), label = "tab color")
                val indicator by animateColorAsState(if (selected) Blue else Color.Transparent, tween(Motion), label = "tab indicator")
                Column(Modifier.width(IntrinsicSize.Max).background(background).clickable { state.select(buffer) }) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(indicator))
                    Row(Modifier.height(35.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        FileMark(buffer.path)
                        Spacer(Modifier.width(7.dp))
                        Text(buffer.path.substringAfterLast('/'), color = TextColor, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
                        if (buffer.dirty) {
                            Box(Modifier.padding(start = 6.dp).size(5.dp).clip(RoundedCornerShape(4.dp))
                                .background(TextColor).semantics { contentDescription = "Unsaved" })
                        }
                        Action(Icons.Outlined.Close, "Close ${buffer.path}", size = 33) { state.closeTab(buffer) }
                    }
                }
                VerticalDivider(Modifier.height(37.dp), color = Line)
            }
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun FileMark(path: String) {
    when (SourceLanguage.forFile(path)) {
        SourceLanguage.PYTHON -> Icon(painterResource(R.drawable.ic_python), null, Modifier.size(16.dp), tint = Color.Unspecified)
        SourceLanguage.HTML -> Icon(painterResource(R.drawable.ic_html5), null, Modifier.size(16.dp), tint = Color.Unspecified)
        SourceLanguage.CSS -> Icon(painterResource(R.drawable.ic_css), null, Modifier.size(16.dp), tint = Color.Unspecified)
        SourceLanguage.JAVASCRIPT -> Icon(painterResource(R.drawable.ic_javascript), null, Modifier.size(16.dp), tint = Color.Unspecified)
        SourceLanguage.JSON -> Icon(Icons.Outlined.DataObject, null, Modifier.size(15.dp), tint = Color(0xffd7ba7d))
        SourceLanguage.TEXT -> Icon(Icons.Outlined.Description, null, Modifier.size(15.dp), tint = Muted)
    }
}

@Composable
private fun Search(file: EditorBuffer, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val searcher = file.view.searcher
    val revision = file.searchRevision
    val count = remember(revision) { searcher.matchedPositionCount }
    val active = remember(revision) { searcher.currentMatchedPositionIndex }
    LaunchedEffect(Unit) { requester.requestFocus(); keyboard?.show() }
    LaunchedEffect(query) {
        if (query.isEmpty()) searcher.stopSearch()
        else searcher.search(query, EditorSearcher.SearchOptions(true, false))
    }
    DisposableEffect(Unit) { onDispose { if (!file.view.isReleased) searcher.stopSearch() } }
    Box(Modifier.fillMaxWidth().background(EditorBg).padding(end = 6.dp, top = 3.dp), contentAlignment = Alignment.TopEnd) {
        Surface(color = Panel, shape = RoundedCornerShape(5.dp), shadowElevation = 4.dp) {
            Column(Modifier.widthIn(max = 380.dp)) {
                Row(Modifier.height(38.dp), verticalAlignment = Alignment.CenterVertically) {
                    Action(if (replacing) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, "Replace options", size = 28) { replacing = !replacing }
                    SearchInput(query, { query = it }, "Find", Modifier.weight(1f).focusRequester(requester))
                    Text(if (query.isEmpty()) "" else if (count == 0) "0 matches" else if (active < 0) "$count matches" else "${active + 1} of $count",
                        color = TextColor, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    Action(Icons.Outlined.KeyboardArrowUp, "Previous match", count > 0, size = 31) { searcher.gotoPrevious() }
                    Action(Icons.Outlined.KeyboardArrowDown, "Next match", count > 0, size = 31) { searcher.gotoNext() }
                    Action(Icons.Outlined.Close, "Close find", size = 32) { close() }
                }
                if (replacing) Row(Modifier.height(37.dp).padding(start = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchInput(replacement, { replacement = it }, "Replace", Modifier.weight(1f))
                    Action(Icons.Outlined.FindReplace, "Replace current match", count > 0) { searcher.replaceCurrentMatch(replacement) }
                    Action(Icons.Outlined.DoneAll, "Replace all matches", count > 0) { searcher.replaceAll(replacement) }
                }
            }
        }
    }
}

@Composable
private fun SearchInput(text: String, set: (String) -> Unit, hint: String, modifier: Modifier) {
    BasicTextField(
        text, set,
        modifier.background(Header, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 5.dp)
            .semantics { contentDescription = hint },
        singleLine = true, textStyle = TextStyle(color = TextColor, fontSize = 13.sp),
        cursorBrush = SolidColor(TextColor),
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) Text(hint, color = Muted, fontSize = 13.sp)
                inner()
            }
        }
    )
}

@Composable
private fun MiniTools(file: EditorBuffer, collapse: () -> Unit) {
    val view = file.view
    val type = SourceLanguage.forFile(file.path)
    Column(Modifier.fillMaxWidth().background(Panel)) {
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth()) {
            for (symbol in type.symbols) Shortcut(symbol, Modifier.weight(1f)) {
                view.requestFocus()
                view.insertText(symbol, if (symbol in setOf("()", "[]", "{}", "<>", "\"\"")) 1 else symbol.length)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Shortcut("Tab", Modifier.weight(1f)) {
                view.requestFocus()
                view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_TAB))
                view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_TAB))
            }
            for ((label, direction) in listOf("↑" to SelectionMovement.UP, "↓" to SelectionMovement.DOWN,
                "←" to SelectionMovement.LEFT, "→" to SelectionMovement.RIGHT)) {
                Shortcut(label, Modifier.weight(1f)) { view.requestFocus(); view.moveSelection(direction) }
            }
            Shortcut("Ctrl", Modifier.weight(1f), view.virtualCtrl) {
                view.virtualCtrl = !view.virtualCtrl
                if (view.virtualCtrl) { view.requestFocus(); view.showSoftInput() }
            }
            Shortcut("⌄", Modifier.weight(1f), description = "Collapse coding tools", click = collapse)
        }
    }
}

@Composable
private fun Shortcut(label: String, modifier: Modifier, selected: Boolean = false, description: String = label, click: () -> Unit) {
    Box(modifier.height(33.dp).padding(2.dp).clip(RoundedCornerShape(3.dp))
        .background(if (selected) Selected else Active).clickable(onClick = click)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Text(label, fontSize = 12.sp, color = if (selected) Green else TextColor)
    }
}

@Composable
private fun Terminal(state: StudioState, modifier: Modifier) {
    val session = state.session ?: return
    Column(modifier.fillMaxWidth().background(Header)) {
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth().height(33.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TERMINAL", Modifier.padding(start = 9.dp, end = 6.dp), color = TextColor, fontSize = 10.sp)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                for (item in state.sessions) {
                    Text(
                        "Shell ${item.id}",
                        Modifier.background(if (item === session) Selected else Header)
                            .clickable { state.selectSession(item) }.padding(horizontal = 7.dp, vertical = 5.dp),
                        color = TextColor, fontSize = 11.sp, maxLines = 1
                    )
                }
            }
            Text("Ctrl+C", Modifier.clickable { session.interrupt() }.padding(5.dp), fontSize = 11.sp, color = TextColor)
            Action(Icons.Outlined.Add, "New terminal session", size = 32, click = state::newSession)
            Action(
                if (state.maximized) Icons.Outlined.CloseFullscreen else Icons.Outlined.OpenInFull,
                if (state.maximized) "Restore terminal" else "Maximize terminal", size = 32
            ) { state.maximized = !state.maximized }
            Action(Icons.Outlined.Close, "Close terminal session", size = 32) { state.closeSession(session) }
        }
        key(session) {
            AndroidView(
                factory = { terminalView(it, session, state.font) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onRelease = { session.setUpdateCallback(null) }
            )
        }
    }
}

@Composable
private fun Explorer(
    state: StudioState,
    create: (Boolean) -> Unit,
    fileAction: (String, Entry) -> Unit,
    chooseProject: () -> Unit,
    newProject: () -> Unit,
    importFiles: () -> Unit,
    importFolder: () -> Unit,
    export: () -> Unit,
    settings: () -> Unit
) {
    val tree = buildList {
        fun addFolder(folder: String, depth: Int) {
            for (entry in state.directories[folder].orEmpty()) {
                add(entry to depth)
                if (entry.directory && state.expanded[entry.path] == true) addFolder(entry.path, depth + 1)
            }
        }
        addFolder("", 0)
    }
    Column(Modifier.fillMaxHeight().fillMaxWidth(.86f).background(Header)) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Explorer", Modifier.weight(1f), color = TextColor, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Action(Icons.AutoMirrored.Outlined.NoteAdd, "New file", state.project.isNotEmpty()) { create(false) }
            Action(Icons.Outlined.CreateNewFolder, "New folder", state.project.isNotEmpty()) { create(true) }
        }
        HorizontalDivider(color = Line)
        Text(state.project, Modifier.fillMaxWidth().background(Panel).padding(horizontal = 13.dp, vertical = 9.dp),
            color = TextColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        LazyColumn(Modifier.weight(1f)) {
            items(tree, key = { it.first.path }) { (entry, depth) ->
                var actions by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().height(38.dp)
                        .background(if (state.active?.path == entry.path) Selected else Header)
                        .clickable { if (entry.directory) state.toggleDirectory(entry.path) else state.openFile(entry.path) }
                        .padding(start = (8 + depth.coerceAtMost(14) * 11).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (entry.directory) {
                        Icon(if (state.expanded[entry.path] == true) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
                            null, Modifier.size(15.dp), tint = Muted)
                        Icon(Icons.Outlined.Folder, null, Modifier.size(17.dp), tint = Color(0xffd7ba7d))
                    } else {
                        Spacer(Modifier.width(15.dp))
                        FileMark(entry.path)
                    }
                    Text(entry.path.substringAfterLast('/'), Modifier.weight(1f).padding(start = 7.dp), color = TextColor,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box {
                        Action(Icons.Outlined.MoreVert, "Actions for ${entry.path}", size = 34) { actions = true }
                        DropdownMenu(actions, { actions = false }, containerColor = Panel) {
                            val options = (if (entry.directory) listOf("New file", "New folder") else emptyList()) +
                                listOf("Rename", "Copy", "Move", "Delete")
                            options.forEach { action ->
                                DropdownMenuItem(text = { Text(action) }, onClick = { actions = false; fileAction(action, entry) })
                            }
                        }
                    }
                }
            }
            item {
                HorizontalDivider(color = Line)
                ExplorerAction(Icons.Outlined.FolderOpen, "Open project", chooseProject)
                ExplorerAction(Icons.Outlined.CreateNewFolder, "New project", newProject)
                ExplorerAction(Icons.Outlined.FileOpen, "Import files", importFiles)
                ExplorerAction(Icons.Outlined.DriveFolderUpload, "Import folder", importFolder)
                ExplorerAction(Icons.Outlined.FileDownload, "Export project", export)
                ExplorerAction(Icons.Outlined.Settings, "Settings", settings)
            }
        }
    }
}

@Composable
private fun ExplorerAction(icon: ImageVector, title: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(39.dp).clickable(onClick = action).padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(19.dp), tint = Muted)
        Text(title, Modifier.padding(start = 10.dp), color = TextColor, fontSize = 13.sp)
    }
}
