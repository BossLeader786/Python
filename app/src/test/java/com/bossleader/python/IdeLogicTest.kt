package com.bossleader.python

import com.bossleader.python.editor.LanguageServices
import com.bossleader.python.editor.SourceLanguage
import com.bossleader.python.preview.Resolution
import com.bossleader.python.terminal.ShellEnvironment
import com.bossleader.python.workspace.Workspace
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class IdeLogicTest {
    @Test fun snippetsPlaceTheCaretInEditableText() {
        val python = LanguageServices.matching(SourceLanguage.PYTHON, "p", "")
        assertTrue(python.map { it.trigger }.containsAll(listOf("print", "pass", "pow", "property")))
        val print = python.first { it.trigger == "print" }
        assertEquals("print()", print.insertion)
        assertEquals(6, print.cursor)
        assertEquals("console.log()", LanguageServices.matching(SourceLanguage.JAVASCRIPT, "log", "").single().insertion)
        assertEquals("log()", LanguageServices.matching(SourceLanguage.JAVASCRIPT, "log", "console.").single().insertion)
        assertEquals("display", LanguageServices.matching(SourceLanguage.CSS, "dis", "main{").single().insertion)
        assertEquals("grid", LanguageServices.matching(SourceLanguage.CSS, "gr", "main{display: ").single().insertion)
    }

    @Test fun htmlBoilerplateHasTheRequestedBodyIndentation() {
        val snippet = LanguageServices.matching(SourceLanguage.HTML, "!", "").single()
        assertTrue(snippet.insertion.startsWith("<!DOCTYPE html>\n<html lang=\"en\">"))
        assertEquals("<body>\n  ", snippet.insertion.substring(0, snippet.cursor).takeLast(9))
        assertEquals("\n</body>\n</html>", snippet.insertion.substring(snippet.cursor))
    }

    @Test fun pathsStayInsideTheWorkspaceAndShellArgumentsStayQuoted() {
        val base = File("/tmp/workspace")
        assertEquals("/tmp/workspace/one/two.py", Workspace.resolve(base, "one/two.py").path)
        for (unsafe in listOf("../outside", "/absolute", "folder/../outside", "foo\\bar", "one\ntwo")) {
            assertThrows(IllegalArgumentException::class.java) { Workspace.resolve(base, unsafe) }
        }
        assertEquals("'my'\"'\"' file.py'", ShellEnvironment.quote("my' file.py"))
    }

    @Test fun presetsHaveExactCssPixelDimensions() {
        assertEquals(listOf(0 to 0, 1366 to 768, 1440 to 900, 360 to 640, 393 to 851, 800 to 1280, 810 to 1080),
            Resolution.options.map { it.width to it.height })
    }
}
