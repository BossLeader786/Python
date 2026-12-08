package com.bossleader.python.terminal

import android.content.Context
import android.graphics.Typeface
import android.os.ParcelFileDescriptor
import jackpal.androidterm.emulatorview.ColorScheme
import jackpal.androidterm.emulatorview.EmulatorView
import jackpal.androidterm.emulatorview.TermSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.concurrent.thread

internal object Pty {
    init { System.loadLibrary("pty") }
    external fun spawn(directory: ByteArray, variables: Array<ByteArray>): Long
    external fun resize(master: Int, columns: Int, rows: Int)
    external fun closeProcess(master: Int, process: Int)
    external fun waitFor(process: Int): Int
    external fun foreground(master: Int): Int
}

internal class ShellEnvironment(context: Context, private val abiVersion: String = "3.15.2") {
    private val assets = context.assets
    private val native = File(context.applicationInfo.nativeLibraryDir)
    private val cache = File(context.cacheDir, "terminal")
    private val home = File(context.filesDir, "cpython-$abiVersion")
    private val shellState = File(context.filesDir, "terminal-state")
    private val profile = File(shellState, "profile")
    private val python = File(native, "libpython_exec.so")

    suspend fun prepare() = withContext(Dispatchers.IO) {
        synchronized(extractionLock) {
            if (!File(home, ".ready-pip-assets-v2").isFile) {
                val partial = File(home.parentFile, ".${home.name}.partial")
                partial.deleteRecursively()
                try {
                    extract("python", partial)
                    check(File(partial, ".ready-pip-assets-v2").createNewFile())
                    home.deleteRecursively()
                    check(partial.renameTo(home)) { "Could not finish preparing CPython." }
                } finally {
                    partial.deleteRecursively()
                }
            }
            shellState.mkdirs()
            cache.mkdirs()
            profile.writeText(
                """
                python() { "${'$'}PYTHON_EXEC" "$@"; }
                python3() { python "$@"; }
                pip() {
                    if [ "$1" = install ]; then
                        shift
                        "${'$'}PYTHON_EXEC" -m pip install --only-binary=:all: --target "${'$'}PYTHON_PACKAGES" "$@"
                    else
                        "${'$'}PYTHON_EXEC" -m pip "$@"
                    fi
                }
                clear() { printf '\033[H\033[2J\033[3J'; }
                ide_prompt() {
                    case "${'$'}PWD" in
                        "${'$'}HOME") printf '~' ;;
                        "${'$'}HOME"/*) printf '~/%s' "${'$'}{PWD#"${'$'}HOME"/}" ;;
                        *) printf '%s' "${'$'}PWD" ;;
                    esac
                }
                PS1='$(ide_prompt) $ '
                """.trimIndent()
            )
        }
    }

    fun start(project: File, id: Int, onExit: (ShellSession, Int) -> Unit): ShellSession {
        val env = System.getenv().filterKeys {
            it.startsWith("ANDROID_") || it in setOf("BOOTCLASSPATH", "DEX2OATBOOTCLASSPATH",
                "EXTERNAL_STORAGE", "SYSTEMSERVERCLASSPATH", "ASEC_MOUNTPOINT")
        }.toMutableMap()
        val packages = File(project, ".packages")
        env.putAll(
            mapOf(
                "HOME" to project.parentFile!!.path,
                "PATH" to "/system/bin:/system/xbin",
                "TERM" to "xterm-256color",
                "LANG" to "C.UTF-8",
                "SHELL" to "/system/bin/sh",
                "TMPDIR" to cache.path,
                "ENV" to profile.path,
                "HISTFILE" to File(shellState, "${project.name}.history").path,
                "HISTSIZE" to "500",
                "PYTHONHOME" to home.path,
                "PYTHONPATH" to File(home, "vendor").path + ":" + packages.path,
                "PYTHON_PACKAGES" to packages.path,
                "PYTHON_EXEC" to python.path,
                "LD_LIBRARY_PATH" to native.path,
                "PYTHONUTF8" to "1",
                "SSL_CERT_FILE" to File(home, "vendor/pip/_vendor/certifi/cacert.pem").path,
                "PIP_DISABLE_PIP_VERSION_CHECK" to "1",
                "PIP_CONFIG_FILE" to "/dev/null"
            )
        )
        val result = Pty.spawn(project.path.toByteArray(), env.map { "${it.key}=${it.value}".toByteArray() }.toTypedArray())
        return ShellSession(id, (result ushr 32).toInt(), (result and 0xffffffffL).toInt(), onExit)
    }

    private fun extract(path: String, target: File) {
        val children = assets.list(path).orEmpty()
        if (children.isNotEmpty()) {
            check(target.mkdirs() || target.isDirectory)
            children.forEach { extract("$path/$it", File(target, it)) }
        } else {
            assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }

    companion object {
        private val extractionLock = Any()
        fun quote(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"
    }
}

internal class ShellSession(
    val id: Int,
    private val pid: Int,
    descriptor: Int,
    onExit: (ShellSession, Int) -> Unit
) : TermSession(false) {
    private val master = ParcelFileDescriptor.adoptFd(descriptor)
    private var ended = false
    val hasForegroundProcess: Boolean get() = !ended && Pty.foreground(master.fd).let { it > 0 && it != pid }
    var pendingCommand: String? = null

    init {
        setTermIn(ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(master.fileDescriptor)))
        setTermOut(ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(master.fileDescriptor)))
        setDefaultUTF8Mode(true)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        thread(name = "Wait for shell $id", isDaemon = true) {
            val result = Pty.waitFor(pid)
            main.post { if (!ended) onExit(this, result) }
        }
    }

    override fun initializeEmulator(columns: Int, rows: Int) {
        super.initializeEmulator(columns, rows)
        pendingCommand?.let(::write)
        pendingCommand = null
    }

    override fun updateSize(columns: Int, rows: Int) {
        if (ended) return
        Pty.resize(master.fd, columns, rows)
        super.updateSize(columns, rows)
    }

    fun send(command: String) {
        if (isRunning) write(command) else pendingCommand = command
    }

    fun interrupt() = send("\u0003")

    override fun finish() {
        if (ended) return
        ended = true
        Pty.closeProcess(master.fd, pid)
        master.close()
        super.finish()
    }
}

internal fun terminalView(context: Context, session: ShellSession, font: Typeface): EmulatorView =
    object : EmulatorView(context, session, context.resources.displayMetrics) {
        override fun onSingleTapUp(event: android.view.MotionEvent): Boolean {
            val handled = super.onSingleTapUp(event)
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            return handled
        }
    }.apply {
        setColorScheme(ColorScheme(0xffcccccc.toInt(), 0xff181818.toInt()))
        setTypeface(font)
        setTextSize(12)
        setTermType("xterm-256color")
        setUseCookedIME(false)
        isFocusableInTouchMode = true
    }
