package com.bossleader.python

import android.net.Uri
import android.os.Bundle
import android.graphics.Typeface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import com.bossleader.python.editor.EditorBuffer
import com.bossleader.python.editor.LanguageServices
import com.bossleader.python.editor.SourceLanguage
import com.bossleader.python.preview.PreviewServer
import com.bossleader.python.terminal.ShellEnvironment
import com.bossleader.python.terminal.ShellSession
import com.bossleader.python.ui.Studio
import com.bossleader.python.workspace.Entry
import com.bossleader.python.workspace.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var studio: StudioState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        studio = StudioState(this, lifecycleScope)
        setContent { Studio(studio) }
        studio.start()
    }

    override fun onStop() {
        studio.saveOnStop()
        super.onStop()
    }

    override fun onDestroy() {
        studio.dispose()
        super.onDestroy()
    }
}

internal class StudioState(private val activity: MainActivity, private val scope: CoroutineScope) {
    private val workspace = Workspace(activity.applicationContext)
    private val shell = ShellEnvironment(activity.applicationContext)
    private val editsByProject = mutableMapOf<String, MutableList<EditorBuffer>>()
    private val selectedByProject = mutableMapOf<String, EditorBuffer?>()
    private val drafts = mutableMapOf<EditorBuffer, Job>()
    private val savedText = mutableMapOf<EditorBuffer, String>()
    private val disk = processDiskLock
    private var shellPrepared = false
    private var nextShellId = 1
    private val shellProject = mutableMapOf<ShellSession, String>()
    private val allSessions = mutableStateListOf<ShellSession>()
    private val selectedShell = mutableStateMapOf<String, ShellSession>()
    val font: Typeface = Typeface.createFromAsset(activity.assets, "fonts/JetBrainsMono-Regular.ttf")

    var project by mutableStateOf("")
        private set
    var projects by mutableStateOf(emptyList<String>())
        private set
    var tabs by mutableStateOf<List<EditorBuffer>>(emptyList())
        private set
    var active by mutableStateOf<EditorBuffer?>(null)
        private set
    val directories = mutableStateMapOf<String, List<Entry>>()
    val expanded = mutableStateMapOf<String, Boolean>()
    var drawer by mutableStateOf(false)
    var search by mutableStateOf(false)
    var miniTools by mutableStateOf(false)
    var terminal by mutableStateOf(false)
    var maximized by mutableStateOf(false)
    var preview by mutableStateOf<PreviewServer?>(null)
        private set
    var fontSize by mutableIntStateOf(workspace.fontSize())
        private set
    var notice by mutableStateOf<String?>(null)
    var operating by mutableStateOf(false)
        private set
    val sessions get() = allSessions.filter { shellProject[it] == project }
    val session get() = selectedShell[project]

    fun start() = task {
        val target = io {
            LanguageServices.setup(activity)
            workspace.initialize()
        }
        activate(target)
    }

    private fun task(block: suspend () -> Unit) {
        if (operating) return
        operating = true
        scope.launch {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notice = error.message ?: "The operation failed."
            } finally {
                operating = false
            }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { disk.withLock { block() } }

    private fun list() = editsByProject.getOrPut(project) { mutableListOf() }
    private fun remember() = workspace.remember(project, tabs.map { it.path }, active?.path)

    fun switchProject(name: String) = task { saveAll(); activate(name); drawer = false }
    fun newProject(name: String) = task {
        saveAll()
        io { workspace.createProject(name) }
        activate(name)
        drawer = false
    }

    private suspend fun activate(name: String) {
        project = name
        directories.clear()
        expanded.clear()
        search = false
        if (session == null) { terminal = false; maximized = false }
        val listed = io { workspace.names() }
        projects = listed
        refresh()
        if (name !in editsByProject) {
            val (recent, focused) = workspace.recent(name)
            val files = recent.ifEmpty {
                directories[""].orEmpty().filter { !it.directory }.let { entries ->
                    listOfNotNull(entries.firstOrNull { it.path == "main.py" }?.path
                        ?: entries.firstOrNull { SourceLanguage.forFile(it.path) != SourceLanguage.TEXT }?.path)
                }
            }
            val root = workspace.root(name)
            val buffers = list()
            for (path in files) {
                val text = io { runCatching { workspace.read(Workspace.resolve(root, path)) }.getOrNull() } ?: continue
                buffers.add(buffer(name, path, text))
            }
            selectedByProject[name] = buffers.firstOrNull { it.path == focused } ?: buffers.firstOrNull()
        }
        tabs = list().toList()
        active = selectedByProject[name]
        remember()
    }

    private suspend fun refresh() {
        val opened = expanded.filterValues { it }.keys.toList()
        val root = workspace.root(project)
        val tree = io { (listOf("") + opened).associateWith { workspace.entries(root, it) } }
        directories.clear()
        directories.putAll(tree)
    }

    fun openDrawer() {
        drawer = true
        if (project.isNotEmpty()) task { refresh() }
    }

    fun toggleDirectory(path: String) = task {
        if (expanded[path] == true) expanded[path] = false
        else {
            val root = workspace.root(project)
            directories[path] = io { workspace.entries(root, path) }
            expanded[path] = true
        }
    }

    private fun buffer(name: String, path: String, text: String): EditorBuffer =
        EditorBuffer(activity, path, text, font, fontSize, { key ->
            when (key) {
                's' -> { save(); true }
                'f' -> { search = true; true }
                else -> false
            }
        }) { buffer -> scheduleSave(name, buffer) }.also { savedText[it] = text }

    private suspend fun open(path: String) {
        val existing = list().firstOrNull { it.path == path }
        val opened = if (existing != null) existing else {
            val name = project
            val value = io { workspace.read(Workspace.resolve(workspace.root(name), path)) }
            buffer(name, path, value).also { list().add(it); tabs = list().toList() }
        }
        select(opened)
        drawer = false
    }

    fun openFile(path: String) = task { open(path) }

    fun select(tab: EditorBuffer?) {
        if (active !== tab) {
            active?.view?.searcher?.stopSearch()
            active?.view?.virtualCtrl = false
        }
        active = tab
        selectedByProject[project] = tab
        remember()
    }

    fun closeTab(tab: EditorBuffer) = task {
        tab.view.setEditable(false)
        try {
            saveBuffer(project, tab)
        } catch (error: Exception) {
            tab.view.setEditable(true)
            throw error
        }
        val index = tabs.indexOf(tab)
        list().remove(tab)
        drafts.remove(tab)?.cancel()
        tabs = list().toList()
        if (active === tab) select(tabs.getOrNull(index.coerceAtMost(tabs.lastIndex)))
        savedText.remove(tab)
        tab.view.release()
        remember()
    }

    fun createPath(path: String, folder: Boolean) = task {
        val root = workspace.root(project)
        io { workspace.create(root, path, folder) }
        refresh()
        if (!folder) open(path)
    }

    fun transfer(path: String, target: String, move: Boolean) = task {
        val affected = tabs.filter { it.path == path || it.path.startsWith("$path/") }
        affected.forEach { it.view.setEditable(false) }
        val root = workspace.root(project)
        try {
            saveAll()
            io { workspace.copyOrMove(root, path, target, move) }
        } finally {
            affected.forEach { it.view.setEditable(true) }
        }
        if (move) {
            list().filter { it.path == path || it.path.startsWith("$path/") }.forEach {
                drafts.remove(it)?.cancel()
                it.move(target + it.path.removePrefix(path))
            }
            expanded.keys.filter { it == path || it.startsWith("$path/") }.toList().forEach {
                if (expanded.remove(it) == true) expanded[target + it.removePrefix(path)] = true
            }
        }
        refresh()
        remember()
    }

    fun delete(path: String) = task {
        val root = workspace.root(project)
        val closing = tabs.filter { it.path == path || it.path.startsWith("$path/") }
        closing.forEach { it.view.setEditable(false); drafts.remove(it)?.cancel() }
        try {
            io { workspace.delete(root, path) }
        } catch (error: Exception) {
            closing.forEach {
                it.view.setEditable(true)
                if (it.dirty) scheduleSave(project, it)
            }
            throw error
        }
        list().removeAll(closing.toSet())
        tabs = list().toList()
        if (active in closing) select(tabs.lastOrNull())
        closing.forEach { savedText.remove(it); it.view.release() }
        expanded.keys.filter { it == path || it.startsWith("$path/") }.toList().forEach { expanded.remove(it) }
        refresh()
        remember()
    }

    fun importFiles(uris: List<Uri>) = task {
        val root = workspace.root(project)
        val successes = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (uri in uris) {
            try {
                successes.add(io { workspace.importFile(root, uri) })
            } catch (error: java.io.IOException) {
                failures.add(error.message ?: "Cannot import file.")
            } catch (error: IllegalArgumentException) {
                failures.add(error.message ?: "Cannot import file.")
            }
        }
        refresh()
        if (failures.isNotEmpty()) notice = failures.joinToString("\n")
        if (successes.size == 1 && SourceLanguage.forFile(successes.single()) != SourceLanguage.TEXT) open(successes.single())
    }

    fun importProject(uri: Uri) = task {
        saveAll()
        activate(io { workspace.importProject(uri) })
        drawer = false
    }

    fun export(uri: Uri) = task {
        saveAll()
        val root = workspace.root(project)
        io { workspace.export(root, uri) }
        notice = "Project exported."
    }

    private fun scheduleSave(name: String, buffer: EditorBuffer) {
        drafts.remove(buffer)?.cancel()
        drafts[buffer] = scope.launch {
            delay(150)
            try {
                saveBuffer(name, buffer)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notice = "Could not save ${buffer.path}: ${error.message}"
            }
        }
    }

    private suspend fun saveBuffer(name: String, buffer: EditorBuffer) {
        if (!buffer.dirty) return
        val version = buffer.generation
        val path = buffer.path
        val text = buffer.view.text.toString()
        val previous = savedText[buffer]
        io {
            val file = Workspace.resolve(workspace.root(name), path)
            check(file.isFile && workspace.read(file) == previous) {
                "File changed outside the editor. Copy your edits before reopening $path."
            }
            workspace.write(file, text)
        }
        savedText[buffer] = text
        buffer.markSaved(version)
    }

    private suspend fun saveAll() {
        editsByProject.forEach { (name, buffers) ->
            buffers.forEach {
                drafts.remove(it)?.cancel()
                saveBuffer(name, it)
            }
        }
    }

    fun save() = task { saveAll() }

    fun saveOnStop() {
        val changes = editsByProject.flatMap { (name, buffers) ->
            buffers.filter { it.dirty }.map { buffer ->
                drafts.remove(buffer)?.cancel()
                Triple(name, buffer.path, buffer.view.text.toString()) to savedText[buffer]
            }
        }
        if (changes.isNotEmpty()) background.launch {
            disk.withLock {
                for ((change, previous) in changes) {
                    val (name, path, text) = change
                    runCatching {
                        val file = Workspace.resolve(workspace.root(name), path)
                        if (file.isFile && workspace.read(file) == previous) workspace.write(file, text)
                    }
                        .onFailure { android.util.Log.e("Python", "Could not save $path", it) }
                }
            }
        }
    }

    fun resizeFont(value: Int) {
        fontSize = value
        workspace.fontSize(value)
        editsByProject.values.flatten().forEach { it.view.setTextSize(value.toFloat()) }
    }

    private suspend fun createShell(): ShellSession {
        require(allSessions.size < 8) { "Close a terminal before opening another." }
        if (!shellPrepared) { shell.prepare(); shellPrepared = true }
        val name = project
        val opened = shell.start(workspace.root(name), nextShellId++) { exited, status ->
            closeSession(exited)
            if (status != 0) notice = "Shell exited with status $status."
        }
        shellProject[opened] = name
        allSessions.add(opened)
        selectedShell[name] = opened
        return opened
    }

    fun toggleTerminal() {
        if (terminal) { terminal = false; maximized = false }
        else task { if (session == null) createShell(); terminal = true }
    }

    fun newSession() = task { createShell(); terminal = true }

    fun selectSession(session: ShellSession) { selectedShell[project] = session }

    fun closeSession(session: ShellSession) {
        session.finish()
        allSessions.remove(session)
        val name = shellProject.remove(session)
        if (name != null && selectedShell[name] === session) {
            selectedShell.remove(name)
            allSessions.firstOrNull { shellProject[it] == name }?.let { selectedShell[name] = it }
        }
        if (this.session == null) { terminal = false; maximized = false }
    }

    fun run() = task {
        val path = active?.path ?: return@task
        saveAll()
        val root = workspace.root(project)
        when (SourceLanguage.forFile(path)) {
            SourceLanguage.PYTHON -> {
                val shell = session?.takeUnless { it.hasForegroundProcess || it.pendingCommand != null } ?: createShell()
                terminal = true
                shell.send("cd ${ShellEnvironment.quote(root.path)} && python ${ShellEnvironment.quote("./$path")}\n")
            }
            SourceLanguage.HTML, SourceLanguage.CSS, SourceLanguage.JAVASCRIPT -> {
                val entry = io { workspace.entryFor(root, path) }
                    ?: error("Open an HTML page that loads this file.")
                preview?.close()
                preview = io { PreviewServer(root, entry) }
            }
            else -> notice = "Open a Python or web source file to run it."
        }
    }

    fun closePreview() {
        preview?.close()
        preview = null
    }

    fun dispose() {
        closePreview()
        allSessions.toList().forEach(::closeSession)
        drafts.values.forEach(Job::cancel)
        editsByProject.values.flatten().forEach { it.view.release() }
    }

    companion object {
        private val processDiskLock = Mutex()
        private val background = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }
}
