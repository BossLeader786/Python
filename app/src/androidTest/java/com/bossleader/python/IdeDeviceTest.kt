package com.bossleader.python

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bossleader.python.editor.EditorBuffer
import com.bossleader.python.editor.IdeEditor
import com.bossleader.python.editor.LanguageServices
import com.bossleader.python.preview.PreviewServer
import com.bossleader.python.preview.Resolution
import com.bossleader.python.terminal.ShellEnvironment
import com.bossleader.python.terminal.ShellSession
import com.bossleader.python.workspace.Workspace
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class IdeDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private lateinit var directory: File

    @Before fun before() {
        directory = File(context.cacheDir.canonicalFile, "test-${System.nanoTime()}")
        assertTrue(directory.mkdir())
    }

    @After fun after() { directory.deleteRecursively() }

    @Test fun projectMutationsAndAtomicEdits() {
        val workspace = Workspace(context)
        workspace.create(directory, "nested", true)
        workspace.create(directory, "nested/one.py", false)
        val source = File(directory, "nested/one.py")
        workspace.write(source, "print('one')\n")
        workspace.copyOrMove(directory, "nested/one.py", "nested/two.py", false)
        workspace.copyOrMove(directory, "nested/two.py", "two.py", true)
        assertEquals(workspace.read(source), workspace.read(File(directory, "two.py")))
        workspace.delete(directory, "nested")
        assertFalse(source.exists())
        assertTrue(File(directory, "two.py").isFile)
    }

    @Test fun independentEditorsUndoAndSearchOnLargeSource() {
        LanguageServices.setup(context)
        instrumentation.runOnMainSync {
            val font = android.graphics.Typeface.MONOSPACE
            val first = EditorBuffer(context, "a.py", "abcd\n" + "value = 7\n".repeat(20_000), font, 14, { false }, {})
            val second = EditorBuffer(context, "b.py", "two", font, 14, { false }, {})
            try {
                first.view.setSelection(0, 2)
                first.view.insertText("()", 1)
                assertEquals("ab()cd", first.view.text.getLineString(0))
                assertEquals(3, first.view.cursor.leftColumn)
                assertEquals("two", second.view.text.toString())
                first.view.undo()
                assertEquals("abcd", first.view.text.getLineString(0))
                first.view.redo()
                assertEquals("ab()cd", first.view.text.getLineString(0))
                first.view.searcher.search("value", EditorSearcher.SearchOptions(false, false))
                first.view.tag = second
            } catch (error: Throwable) {
                first.view.release()
                second.view.release()
                throw error
            }
            editor = first
        }
        val first = editor!!
        try {
            await { onMain { first.view.searcher.matchedPositionCount == 20_000 } }
            assertTrue(onMain { first.view.searcher.gotoNext() })
            assertEquals(1, onMain { first.view.cursor.leftLine })
        } finally {
            instrumentation.runOnMainSync {
                (first.view.tag as EditorBuffer).view.release()
                first.view.release()
            }
        }
    }

    private var editor: EditorBuffer? = null

    @Test fun touchPlacesCaretAndEditsSurviveRecreation() {
        val source = "print('touch here')\n"
        val store = Workspace(context)
        val name = store.initialize()
        val testFile = "touch-test-${System.nanoTime()}.py"
        val path = File(store.root(name), testFile)
        store.write(path, source)
        val previous = store.recent(name)
        store.remember(name, listOf(testFile), testFile)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                fun getEditor(): CodeEditor? {
                    var view: CodeEditor? = null
                    scenario.onActivity { view = findEditor(it.window.decorView)?.takeIf { editor -> editor.width > 0 } }
                    return view
                }
                await { getEditor() != null }
                val editor = getEditor()!!
                onMain {
                    val column = 9
                    val x = editor.getCharOffsetX(0, column) + .5f
                    val y = editor.getCharOffsetY(0, column) - editor.rowHeight / 2f
                    val now = android.os.SystemClock.uptimeMillis()
                    for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                        val event = android.view.MotionEvent.obtain(now, now, action, x, y, 0)
                        editor.dispatchTouchEvent(event)
                        event.recycle()
                    }
                }
                await { onMain { editor.hasFocus() && editor.cursor.leftColumn == 9 } }
                onMain { editor.insertText("X", 1) }
                scenario.recreate()
                val expected = source.substring(0, 9) + "X" + source.substring(9)
                await { getEditor()?.let { onMain { it.text.toString() == expected } } == true }
                assertEquals(expected, store.read(path))
                val restored = getEditor() as IdeEditor
                onMain {
                    restored.virtualCtrl = true
                    val connection = restored.onCreateInputConnection(android.view.inputmethod.EditorInfo())!!
                    if (android.os.Build.VERSION.SDK_INT >= 33) connection.commitText("a", 1, null)
                    else connection.commitText("a", 1)
                    assertTrue(restored.cursor.isSelected)
                    assertFalse(restored.virtualCtrl)
                    assertEquals(expected, restored.text.toString())
                }
            }
        } finally {
            path.delete()
            store.remember(name, previous.first, previous.second)
        }
    }

    private fun findEditor(view: android.view.View): CodeEditor? {
        if (view is CodeEditor) return view
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                findEditor(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    @Test fun shellExecutesCpythonWithInputAndInterrupt() = runBlocking {
        File(directory, "sample.py").writeText("print('RESULT', int(input('Enter value: ')) + 2)\n")
        File(directory, "failure.py").writeText("raise ValueError('real-error')\n")
        File(directory, "waiting.py").writeText("import time\nprint('RUNNING', flush=True)\ntime.sleep(60)\n")
        val environment = ShellEnvironment(context)
        environment.prepare()
        lateinit var terminal: ShellSession
        instrumentation.runOnMainSync {
            terminal = environment.start(directory, 1) { _, _ -> }
            terminal.updateSize(80, 30)
            terminal.send("mkdir shell-test && ls && python --version && python sample.py\n")
        }
        try {
            awaitOutput(terminal, "Enter value:")
            assertTrue(output(terminal).contains("Python 3.15.2"))
            assertTrue(File(directory, "shell-test").isDirectory)
            onMain { terminal.send("40\n") }
            awaitOutput(terminal, "RESULT 42")
            onMain { terminal.send("python failure.py\n") }
            awaitOutput(terminal, "ValueError: real-error")
            onMain { terminal.send("python waiting.py\n") }
            awaitOutput(terminal, "RUNNING")
            onMain { terminal.interrupt() }
            awaitOutput(terminal, "KeyboardInterrupt")
            onMain { terminal.send("pip list\n") }
            awaitOutput(terminal, "26.3")
        } finally {
            onMain { terminal.finish() }
        }
    }

    @Test fun installsFlaskAndServesLoopbackRequests() = runBlocking {
        File(directory, "requirements.txt").writeText("Flask==3.1.3\n")
        File(directory, "network.py").writeText(
            """
            from flask import Flask
            from werkzeug.serving import make_server
            from threading import Thread
            from urllib.request import urlopen

            app = Flask(__name__)
            app.add_url_rule("/", view_func=lambda: "local Flask")
            server = make_server("127.0.0.1", 0, app)
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                with urlopen(f"http://127.0.0.1:{server.server_port}", timeout=5) as reply:
                    print("FLASK_OK", reply.read().decode())
            finally:
                server.shutdown()
            """.trimIndent()
        )
        val environment = ShellEnvironment(context)
        environment.prepare()
        val terminal = onMain {
            environment.start(directory, 2) { _, _ -> }.apply {
                updateSize(100, 36)
                send("pip install --timeout 15 --retries 2 -r requirements.txt && python network.py\n")
            }
        }
        try {
            awaitOutput(terminal, "FLASK_OK local Flask", 120_000)
        } finally {
            onMain { terminal.finish() }
        }
    }

    @Test fun previewRequiresSessionCookieAndUsesRealViewport() {
        val assets = File(directory, "assets").apply { mkdir() }
        File(assets, "style.css").writeText("body{color:rgb(1,2,3)} @media(max-width:400px){body{color:rgb(4,5,6)}}")
        File(assets, "script.js").writeText("window.assetLoaded = true;")
        File(directory, "index.html").writeText(
            """<!doctype html><meta name="viewport" content="width=device-width">
            <link rel="stylesheet" href="/assets/style.css"><script src="assets/script.js"></script><body>Page</body>"""
        )
        PreviewServer(directory, "index.html").use { server ->
            val url = URL(server.browserUrl)
            val unauthorized = URL(url, "/index.html").openConnection() as HttpURLConnection
            assertEquals(403, unauthorized.responseCode)
            unauthorized.disconnect()
            val bootstrap = url.openConnection() as HttpURLConnection
            bootstrap.instanceFollowRedirects = false
            assertEquals(302, bootstrap.responseCode)
            assertEquals("/index.html", bootstrap.getHeaderField("Location"))
            bootstrap.disconnect()
            val web = onMain {
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.useWideViewPort = false
                }
            }
            try {
                for (size in Resolution.options.drop(1)) {
                    val finished = CountDownLatch(1)
                    onMain {
                        web.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) { finished.countDown() }
                        }
                        web.measure(1080, 1600)
                        web.layout(0, 0, 1080, 1600)
                        web.loadUrl(server.url(size))
                    }
                    assertTrue("Page timed out for ${size.title}", finished.await(20, TimeUnit.SECONDS))
                    val expectedColor = if (size.width <= 400) "rgb(4, 5, 6)" else "rgb(1, 2, 3)"
                    assertEquals(
                        "[${size.width},${size.height},true,\"$expectedColor\"]",
                        evaluate(web, "JSON.stringify([frames[0].innerWidth,frames[0].innerHeight,frames[0].assetLoaded,frames[0].getComputedStyle(frames[0].document.body).color])")
                            .let { org.json.JSONArray("[$it]").getString(0) }
                    )
                }
            } finally {
                onMain { web.destroy() }
            }
        }
    }

    private fun evaluate(web: WebView, javascript: String): String {
        val finished = CountDownLatch(1)
        var result = ""
        onMain { web.evaluateJavascript(javascript) { result = it; finished.countDown() } }
        assertTrue(finished.await(15, TimeUnit.SECONDS))
        return result
    }

    private fun output(terminal: ShellSession) = onMain { terminal.transcriptText }

    private fun awaitOutput(terminal: ShellSession, expected: String, timeoutMs: Long = 20_000) {
        try {
            await(timeoutMs) { output(terminal).contains(expected) }
        } catch (_: AssertionError) {
            fail("Terminal did not produce '$expected'. Transcript: ${output(terminal).takeLast(2400).replace("\n", " | ")}")
        }
    }
    private fun await(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        fail("Timed out waiting for the expected result")
    }

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }
}
