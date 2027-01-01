package com.nuvio.app.core.diagnostics

/** Keeps a log readable: a line that comes back again and again is shown a few times and then only counted. */
internal object LogLines {
    private val time = Regex("""^(?:\d\d-\d\d )?\d\d:\d\d:\d\d(?:\.\d+)? """)

    fun collapse(lines: List<String>, show: Int = 2): List<String> {
        val times = HashMap<String, Int>()
        val last = HashMap<String, String>()
        val keys = lines.map { line -> line.replaceFirst(time, "") }
        lines.forEachIndexed { i, line ->
            times[keys[i]] = (times[keys[i]] ?: 0) + 1
            time.find(line)?.let { last[keys[i]] = it.value.trim() }
        }
        val seen = HashMap<String, Int>()
        return lines.mapIndexedNotNull { i, line ->
            val key = keys[i]
            val n = (seen[key] ?: 0) + 1
            seen[key] = n
            val more = times.getValue(key) - show
            when {
                n < show || key.isBlank() -> line
                n > show -> null
                more > 0 -> "$line   (and $more more times, last at ${last[key].orEmpty()})"
                else -> line
            }
        }
    }
}
