package com.bossleader.python

import android.app.Service
import android.content.Intent
import android.os.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

class RunnerService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val input = LinkedBlockingQueue<String>()
    private var client: Messenger? = null
    private var running = false
    private val main = Handler(Looper.getMainLooper())
    private val incoming = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                1 -> if (!running) {
                    client = msg.replyTo
                    running = true
                    input.clear()
                    val code = msg.data.getString("code").orEmpty()
                    worker.execute {
                        var status = 1
                        try {
                            val home = File(filesDir, "python-3.15.2")
                            if (!File(home, ".ready").exists()) {
                                home.deleteRecursively()
                                extract("python", home)
                                File(home, ".ready").writeText("3.15.2")
                            }
                            val workspace = File(filesDir, "projects").apply { mkdirs() }
                            File(workspace, "main.py").writeText(code)
                            System.loadLibrary("python_bridge")
                            status = execute(home.absolutePath, workspace.absolutePath, code.toByteArray())
                        } catch (t: Throwable) { writeOutput(("Runtime error: " + t.message + "\n").toByteArray()) }
                        main.post { running = false; send(3, status.toString()) }
                    }
                }
                2 -> input.offer(msg.data.getString("input").orEmpty() + "\n")
                4 -> android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    })
    override fun onBind(intent: Intent): IBinder = incoming.binder
    private fun extract(path: String, target: File) {
        val children = assets.list(path).orEmpty()
        if (children.isNotEmpty()) { target.mkdirs(); children.forEach { extract("$path/$it", File(target,it)) } }
        else { target.parentFile?.mkdirs(); assets.open(path).use { i -> target.outputStream().use { i.copyTo(it) } } }
    }
    private fun send(type: Int, value: String) {
        try { client?.send(Message.obtain(null,type).apply { data = Bundle().apply { putString("text",value) } }) } catch (_: RemoteException) {}
    }
    fun writeOutput(bytes: ByteArray) {
        val value = bytes.toString(Charsets.UTF_8)
        main.post { send(2,value) }
    }
    fun readInput(): ByteArray {
        main.post { send(5,"") }
        return input.take().toByteArray()
    }
    private external fun execute(home: String, workspace: String, code: ByteArray): Int
}
