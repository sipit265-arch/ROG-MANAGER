package android.content
open class Context {
    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences = SharedPreferences()
    companion object { const val MODE_PRIVATE: Int = 0 }
}
class SharedPreferences(private val lang: String = "id") {
    fun getString(key: String, def: String?): String? = lang
}
