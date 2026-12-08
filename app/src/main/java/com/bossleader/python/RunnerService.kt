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
                    val project=msg.data.getString("project").orEmpty()
                    val path=msg.data.getString("path")
                    val command=msg.data.getString("command")
                    worker.execute {
                        main.post { send(6,"Preparing runtime") }
                        var status = 1
                        try {
                            val home = File(filesDir, "python-3.15.2")
                            if (!File(home, ".ready-v2").exists()) {
                                home.deleteRecursively()
                                extract("python", home)
                                File(home, ".ready-v2").writeText("3.15.2")
                            }
                            val roots=File(filesDir,"workspaces").canonicalFile
                            val workspace=File(roots,project).canonicalFile
                            require(workspace.path.startsWith(roots.path+File.separator)&&workspace.isDirectory)
                            val entry=if(path!=null)File(workspace,path).canonicalFile else File(workspace,".terminal.py")
                            require(entry.path.startsWith(workspace.path+File.separator))
                            val code=if(command==null) entry.readText() else terminalCode(command)
                            main.post { send(6,"Loading CPython") }
                            System.loadLibrary("python_bridge")
                            main.post { send(6,"Running") }
                            status=execute(home.absolutePath,workspace.absolutePath,entry.absolutePath,code.toByteArray())
                        } catch (t: Throwable) { writeOutput(("Runtime error: " + t.javaClass.simpleName + ": " + t.message + "\n").toByteArray()) }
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
        value.chunked(16000).forEach { part -> main.post { send(2,part) } }
    }
    fun readInput(): ByteArray {
        main.post { send(5,"") }
        return input.take().toByteArray()
    }
    private fun terminalCode(command:String):String{
        if(command=="version")return "import sys; print(sys.version)"
        val args=command.split(Regex("\\s+")).drop(1)
        require(args.firstOrNull() in listOf("install","list"))
        val payload=android.util.Base64.encodeToString(org.json.JSONArray(args).toString().toByteArray(),android.util.Base64.NO_WRAP)
        return """
            import base64, json, os, sys
            from pip._internal.cli.main import main
            args=json.loads(base64.b64decode('$payload'))
            if args[0]=='install':
                args += ['--only-binary=:all:', '--no-input', '--disable-pip-version-check', '--target', os.path.join(os.getcwd(), '.packages')]
            elif args[0]=='list':
                args += ['--path', os.path.join(os.getcwd(), '.packages'), '--disable-pip-version-check']
            raise SystemExit(main(args))
        """.trimIndent()
    }
    private external fun execute(home:String, workspace:String, filename:String, code:ByteArray):Int
}
