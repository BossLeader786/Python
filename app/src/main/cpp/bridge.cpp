#include <Python.h>
#include <jni.h>
#include <cstdlib>
#include <string>
#include <unistd.h>

static JavaVM* vm = nullptr;
struct ThreadEnv {
    JNIEnv* env = nullptr;
    bool attached = false;
    ThreadEnv() {
        if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
            if (vm->AttachCurrentThread(&env, nullptr) == JNI_OK) attached = true;
        }
    }
    ~ThreadEnv() { if (attached) vm->DetachCurrentThread(); }
};
static jobject service = nullptr;
static jmethodID writer = nullptr, reader = nullptr;
static bool initialized = false;

static PyObject* write_out(PyObject*, PyObject* args) {
    const char* data; Py_ssize_t size;
    if (!PyArg_ParseTuple(args, "s#", &data, &size)) return nullptr;
    ThreadEnv thread; JNIEnv* env = thread.env;
    if (!env) { PyErr_SetString(PyExc_OSError, "Java thread unavailable"); return nullptr; }
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(size));
    if (!bytes) return PyErr_NoMemory();
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte*>(data));
    env->CallVoidMethod(service, writer, bytes);
    env->DeleteLocalRef(bytes);
    if (env->ExceptionCheck()) { env->ExceptionClear(); PyErr_SetString(PyExc_OSError, "Output unavailable"); return nullptr; }
    Py_RETURN_NONE;
}
static PyObject* read_in(PyObject*, PyObject*) {
    ThreadEnv thread; JNIEnv* env = thread.env;
    if (!env) { PyErr_SetString(PyExc_OSError, "Java thread unavailable"); return nullptr; }
    jbyteArray bytes;
    Py_BEGIN_ALLOW_THREADS
    bytes = (jbyteArray)env->CallObjectMethod(service, reader);
    Py_END_ALLOW_THREADS
    if (env->ExceptionCheck()) { env->ExceptionClear(); PyErr_SetString(PyExc_EOFError, "Input closed"); return nullptr; }
    if (!bytes) return PyUnicode_FromString("");
    jsize size = env->GetArrayLength(bytes);
    std::string data(size, '\0');
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte*>(data.data()));
    env->DeleteLocalRef(bytes);
    return PyUnicode_DecodeUTF8(data.data(), size, "replace");
}
static PyMethodDef methods[] = {
    {"write", write_out, METH_VARARGS, nullptr},
    {"read", read_in, METH_NOARGS, nullptr},
    {nullptr, nullptr, 0, nullptr}
};
static PyModuleDef module = {PyModuleDef_HEAD_INIT, "_android_console", nullptr, -1, methods};
PyMODINIT_FUNC PyInit__android_console() { return PyModule_Create(&module); }

extern "C" JNIEXPORT jint JNICALL
Java_com_bossleader_python_RunnerService_execute(JNIEnv* e, jobject self, jstring home, jstring workspace, jstring filename, jbyteArray source) {
    e->GetJavaVM(&vm);
    if (!service) service = e->NewGlobalRef(self);
    jclass cls = e->GetObjectClass(self);
    writer = e->GetMethodID(cls, "writeOutput", "([B)V");
    reader = e->GetMethodID(cls, "readInput", "()[B");
    e->DeleteLocalRef(cls);
    const char* h = e->GetStringUTFChars(home, nullptr);
    const char* w = e->GetStringUTFChars(workspace, nullptr);
    bool first = !initialized;
    if (first) {
        setenv("HOME", w, 1);
        setenv("TMPDIR", w, 1);
        PyImport_AppendInittab("_android_console", PyInit__android_console);
        PyConfig cfg;
        PyConfig_InitIsolatedConfig(&cfg);
        cfg.install_signal_handlers = 0;
        cfg.write_bytecode = 0;
        PyStatus status = PyConfig_SetBytesString(&cfg, &cfg.home, h);
        if (!PyStatus_Exception(status)) status = PyConfig_SetBytesString(&cfg, &cfg.program_name, "python");
        if (!PyStatus_Exception(status)) {
            std::string lib = std::string(h) + "/lib/python3.15";
            cfg.module_search_paths_set = 1;
            for (const auto& path : {lib, lib + "/lib-dynload"}) {
                wchar_t* wide = Py_DecodeLocale(path.c_str(), nullptr);
                if (!wide) { status = PyStatus_NoMemory(); break; }
                status = PyWideStringList_Append(&cfg.module_search_paths, wide);
                PyMem_RawFree(wide);
                if (PyStatus_Exception(status)) break;
            }
        }
        if (!PyStatus_Exception(status)) status = Py_InitializeFromConfig(&cfg);
        if (PyStatus_Exception(status)) {
            std::string error = status.err_msg ? status.err_msg : "CPython initialization failed";
            PyConfig_Clear(&cfg);
            jbyteArray data = e->NewByteArray(error.size());
            e->SetByteArrayRegion(data, 0, error.size(), reinterpret_cast<const jbyte*>(error.data()));
            e->CallVoidMethod(self, writer, data);
            e->DeleteLocalRef(data);
            e->ReleaseStringUTFChars(home,h); e->ReleaseStringUTFChars(workspace,w);
            return 1;
        }
        PyConfig_Clear(&cfg);
        initialized = true;
    }
    PyGILState_STATE gil = PyGILState_Ensure();
    chdir(w);
    e->ReleaseStringUTFChars(home,h); e->ReleaseStringUTFChars(workspace,w);
    jsize len = e->GetArrayLength(source);
    std::string code(len, '\0');
    e->GetByteArrayRegion(source,0,len,reinterpret_cast<jbyte*>(code.data()));
    PyObject* globals = PyDict_New();
    PyObject* src = PyUnicode_DecodeUTF8(code.data(),len,"strict");
    if (!globals || !src) { Py_XDECREF(globals); Py_XDECREF(src); PyErr_Clear(); PyGILState_Release(gil); if(first) PyEval_SaveThread(); return 1; }
    PyDict_SetItemString(globals,"_source",src); Py_DECREF(src);
    const char* f = e->GetStringUTFChars(filename, nullptr);
    PyObject* name = PyUnicode_DecodeFSDefault(f);
    e->ReleaseStringUTFChars(filename,f);
    if (!name) { Py_DECREF(globals); PyErr_Clear(); PyGILState_Release(gil); if(first) PyEval_SaveThread(); return 1; }
    PyDict_SetItemString(globals,"_filename",name); Py_DECREF(name);
    PyObject* result = PyRun_String(
        "import sys, _android_console as _console\n"
        "class Output:\n"
        "    encoding = 'utf-8'\n"
        "    def write(self, s):\n"
        "        _console.write(s)\n"
        "        return len(s)\n"
        "    def flush(self): pass\n"
        "    def isatty(self): return False\n"
        "class Input:\n"
        "    encoding = 'utf-8'\n"
        "    def readline(self, size=-1): return _console.read()\n"
        "    def isatty(self): return False\n"
        "sys.stdout = sys.stderr = Output()\n"
        "sys.stdin = Input()\n"
        "import os, traceback\n"
        "if not hasattr(sys, '_android_original_path'): sys._android_original_path = sys.path[:]\n"
        "sys.path[:] = [os.path.dirname(_filename), os.getcwd(), os.path.join(os.getcwd(), '.packages'), os.path.join(sys.prefix, 'vendor')] + sys._android_original_path\n"
        "sys.argv = [_filename]\n"
        "_exit = 0\n"
        "try:\n"
        "    exec(compile(_source, _filename, 'exec'), {'__name__':'__main__', '__file__':_filename})\n"
        "except SystemExit as exc:\n"
        "    _exit = exc.code if isinstance(exc.code, int) else (0 if exc.code is None else 1)\n"
        "except BaseException:\n"
        "    traceback.print_exc()\n"
        "    _exit = 1\n",
        Py_file_input, globals, globals);
    int status = 1;
    if (result) { Py_DECREF(result); PyObject* exit = PyDict_GetItemString(globals,"_exit"); if(exit) status = (int)PyLong_AsLong(exit); }
    else { PyErr_Print(); }
    Py_DECREF(globals);
    PyGILState_Release(gil);
    if(first) PyEval_SaveThread();
    return status;
}
