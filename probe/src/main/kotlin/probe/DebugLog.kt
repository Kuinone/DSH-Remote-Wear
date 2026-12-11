package probe

object DebugLog {
    fun d(tag: String, msg: String) = println("[$tag] $msg")
    fun i(tag: String, msg: String) = println("[$tag] $msg")
    fun w(tag: String, msg: String) = println("[$tag] WARN $msg")
    fun e(tag: String, msg: String) = println("[$tag] ERROR $msg")
}
