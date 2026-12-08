package com.bossleader.python.workspace

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class Entry(val path: String, val directory: Boolean)

internal class Workspace(private val context: Context) {
    val projects = File(context.filesDir.canonicalFile, "workspaces")
    private val history = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
    private val meta = context.getSharedPreferences("ide", Context.MODE_PRIVATE)

    fun initialize(): String {
        val starter = File(projects, "Workspace")
        val old = File(context.filesDir.canonicalFile, "projects")
        if (!meta.getBoolean("migratedProjects", false)) {
            starter.mkdirs()
            if (old.isDirectory) migrate(old, starter)
            val previousDraft = history.getString("draft", null)
            if (previousDraft != null) {
                val main = File(starter, "main.py")
                val recovered = File(starter, "Recovered draft.py")
                if (!main.exists()) {
                    write(main, previousDraft)
                } else if (main.readText() != previousDraft && !recovered.exists()) {
                    write(recovered, previousDraft)
                }
            }
            if (starter.listFiles().isNullOrEmpty()) {
                write(File(starter, "main.py"), "print(\"Hello, Python!\")\n")
            }
            check(meta.edit().putBoolean("migratedProjects", true).commit())
        }
        val previous = meta.getString("project", history.getString("project", null))
        return previous?.takeIf { it in names() } ?: names().firstOrNull()
            ?: "Workspace".also { createProject(it) }
    }

    private fun migrate(source: File, destination: File) {
        source.listFiles().orEmpty().filter { it.absoluteFile == it.canonicalFile }.forEach { item ->
            val target = File(destination, item.name)
            if (item.isDirectory) {
                if (!target.exists()) check(target.mkdir())
                if (target.isDirectory) migrate(item, target)
            } else if (item.isFile && !target.exists()) {
                atomic(target) { output -> item.inputStream().use { it.copyTo(output) } }
            }
        }
    }

    fun remember(project: String, tabs: List<String>, selected: String?) {
        meta.edit().putString("project", project)
            .putString("tabs:$project", org.json.JSONArray(tabs).toString())
            .putString("active:$project", selected).apply()
    }

    fun recent(project: String): Pair<List<String>, String?> {
        val stored = org.json.JSONArray(meta.getString("tabs:$project", "[]"))
        return List(stored.length()) { stored.getString(it) } to meta.getString("active:$project", null)
    }

    fun fontSize(): Int = meta.getInt("editorFontSize", 13)
    fun fontSize(value: Int) { meta.edit().putInt("editorFontSize", value).apply() }

    fun names(): List<String> = projects.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith(".") && it.absoluteFile == it.canonicalFile }
        .map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun root(project: String): File = resolve(projects, component(project))

    fun createProject(name: String) {
        require(!name.startsWith(".")) { "Choose a visible project name." }
        check(root(name).mkdir()) { "Project already exists or could not be created." }
    }

    fun entries(root: File, directory: String = ""): List<Entry> =
        (if (directory.isEmpty()) root else resolve(root, directory)).listFiles().orEmpty()
            .filter { it.absoluteFile == it.canonicalFile && visible(it.name) }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { Entry(it.relativeTo(root).invariantSeparatorsPath, it.isDirectory) }

    fun entryFor(root: File, source: String): String? {
        if (extension(source) in htmlExtensions) return source
        val folder = resolve(root, source).parentFile ?: root
        val candidates = mutableListOf<File>()
        var current: File? = folder
        while (current != null) {
            val directory = current
            candidates += listOf(File(directory, "index.html"), File(directory, "index.htm"))
            if (directory == root) break
            current = directory.parentFile
        }
        val html = root.walkTopDown()
            .onEnter { it == root || visible(it.name) && it.absoluteFile == it.canonicalFile }
            .filter { it.isFile && it.absoluteFile == it.canonicalFile && extension(it.name) in htmlExtensions }
            .take(256).toList()
        // Prefer pages which link the selected asset over a generic index page.
        val references = Regex("""(?:src|href)\s*=\s*["']([^"'#?]+)""", RegexOption.IGNORE_CASE)
        val asset = resolve(root, source)
        val linked = html.firstOrNull { file ->
            file.length() <= 2_000_000 && references.findAll(file.readText()).any { match ->
                val link = Uri.decode(match.groupValues[1])
                !link.contains(':') && !link.startsWith("//") &&
                    (if (link.startsWith('/')) File(root, link.drop(1)) else File(file.parentFile, link))
                        .canonicalFile == asset
            }
        }
        return (linked ?: candidates.firstOrNull { it.isFile && it.absoluteFile == it.canonicalFile }
            ?: html.firstOrNull())?.relativeTo(root)?.invariantSeparatorsPath
    }

    fun read(file: File): String {
        require(file.isFile && file.length() <= 12L * 1024 * 1024) {
            "The editor supports text files up to 12 MiB."
        }
        val buffer = file.readBytes()
        require(0.toByte() !in buffer) { "This is a binary file." }
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(buffer)).toString()
    }

    fun write(file: File, text: String) = atomic(file) { it.write(text.toByteArray()) }

    fun create(root: File, path: String, folder: Boolean) {
        val target = resolve(root, path)
        require(target.parentFile?.isDirectory == true) { "The parent folder does not exist." }
        check(if (folder) target.mkdir() else target.createNewFile()) { "That name is already in use." }
    }

    fun copyOrMove(root: File, path: String, destination: String, move: Boolean) {
        val source = resolve(root, path)
        val target = resolve(root, destination)
        require(source.exists() && target.parentFile?.isDirectory == true && !target.exists()) {
            "Choose an unused path in an existing folder."
        }
        require(!target.path.startsWith(source.path + File.separator)) { "The destination is inside the source." }
        if (move) {
            check(source.renameTo(target)) { "Could not move the item." }
        } else {
            val staging = File.createTempFile(".import-", ".tmp", target.parentFile)
            try {
                check(staging.delete())
                copyTree(source, staging)
                check(!target.exists() && staging.renameTo(target)) { "Could not finish the copy." }
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    fun delete(root: File, path: String) {
        // Rename first so a partial recursive cleanup can never damage a live tree.
        val item = resolve(root, path)
        val tombstone = File.createTempFile(".deleted-", ".tmp", root)
        check(tombstone.delete() && item.renameTo(tombstone)) { "Could not remove the item." }
        tombstone.deleteRecursively()
    }

    fun importFile(root: File, uri: Uri): String {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "imported.txt"
        val child = resolve(root, component(name))
        require(!child.exists()) { "A file with that name already exists." }
        atomic(child) { output ->
            resolver.openInputStream(uri)?.use { it.copyTo(output) } ?: error("Cannot read the selected file.")
        }
        return child.name
    }

    fun importProject(uri: Uri): String {
        val source = DocumentFile.fromTreeUri(context, uri) ?: error("Cannot open the selected folder.")
        val name = component(source.name?.trimStart('.')?.ifBlank { null } ?: "Imported")
        val target = root(name)
        require(!target.exists()) { "A project with that name already exists." }
        val staging = File.createTempFile(".import-", ".tmp", projects)
        check(staging.delete())
        try {
            fun copy(document: DocumentFile, destination: File, depth: Int) {
                require(depth <= 64) { "The folder is too deeply nested." }
                if (document.isDirectory) {
                    check(destination.mkdir())
                    for (child in document.listFiles()) {
                        val childName = component(child.name ?: error("A file has no name."))
                        copy(child, File(destination, childName), depth + 1)
                    }
                } else {
                    check(destination.createNewFile()) { "Duplicate filename in selected folder." }
                    context.contentResolver.openInputStream(document.uri)?.use { input ->
                        destination.outputStream().use { input.copyTo(it) }
                    } ?: error("Cannot read ${document.name}.")
                }
            }
            copy(source, staging, 0)
            check(!target.exists() && staging.renameTo(target)) { "Could not finish the import." }
            return name
        } finally {
            staging.deleteRecursively()
        }
    }

    fun export(root: File, destination: Uri) {
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("Cannot open the export.")
        ZipOutputStream(output.buffered()).use { zip ->
            for (file in root.walkTopDown().onEnter {
                it == root || it.absoluteFile == it.canonicalFile && exportable(it.name)
            }.drop(1)) {
                if (file.absoluteFile != file.canonicalFile || !exportable(file.name)) continue
                val path = file.relativeTo(root).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(if (file.isDirectory) "$path/" else path))
                if (file.isFile) file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    companion object {
        val htmlExtensions = setOf("html", "htm")
        fun extension(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

        fun component(name: String): String {
            require(name.isNotBlank() && name != "." && name != ".." &&
                '/' !in name && '\\' !in name && name.none { it.isISOControl() }) { "Invalid file or folder name." }
            return name
        }

        fun resolve(root: File, relative: String): File {
            relative.split('/').forEach(::component)
            val base = root.canonicalFile
            val file = File(base, relative).canonicalFile
            require(file.path.startsWith(base.path + File.separator) && file == File(base, relative)) {
                "The path must be inside the project and cannot use symbolic links."
            }
            return file
        }

        private fun atomic(file: File, writer: (OutputStream) -> Unit) {
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                writer(stream)
                atomic.finishWrite(stream)
            } catch (error: Throwable) {
                atomic.failWrite(stream)
                throw error
            }
        }

        private fun visible(name: String) = name != ".packages" && !name.startsWith(".deleted-") &&
            !name.startsWith(".import-") && name != "__pycache__"
        private fun exportable(name: String) = visible(name)

        private fun copyTree(source: File, target: File) {
            require(source.absoluteFile == source.canonicalFile) { "Symbolic links cannot be copied." }
            if (source.isDirectory) {
                check(target.mkdir())
                val children = source.listFiles() ?: throw IOException("Cannot read ${source.name}.")
                children.forEach { copyTree(it, File(target, it.name)) }
            } else {
                source.copyTo(target)
            }
        }
    }
}
