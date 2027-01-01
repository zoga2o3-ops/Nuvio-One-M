package com.nuvio.app.remote

import java.io.IOException

/** What the phone does on a TV so its Home button opens Nuvio One. Fire TV and Google TV only let ADB Debugging change this. */
internal object HomeSetup {
    enum class End {
        DONE,
        /** It works, but this TV keeps its wait before another app may open. */ DONE_SLOWER,
        /** The TV's own Home answers the button again. */ UNDONE,
        /** Nuvio One isn't there, or is too old for this. */ NO_APP,
        /** "Use Nuvio One as my Home screen" is off on the TV. */ NOT_CHOSEN,
        /** The TV didn't keep the change. */ NOT_KEPT
    }

    private const val SERVICE = "com.nuvio.tv.launcher.HomeButtonService"
    /** What does it on a TV that refuses the service above: it has to draw over other apps instead. */
    private const val HELPER = "com.nuvio.tv.launcher.HomeWatchService"
    private const val OVER = "SYSTEM_ALERT_WINDOW"
    /** Android 13 and later refuse the service to an app from a downloaded file until this is allowed. Older ones don't know it, which does no harm. */
    private const val BLOCK = "ACCESS_RESTRICTED_SETTINGS"
    private const val KEEP = "android.permission.WRITE_SECURE_SETTINGS"
    private const val ENTRY = "com.nuvio.tv.launcher.HomeEntryActivity"
    private const val LISTED = "enabled_accessibility_services"
    /** A TV holds every app back for 5 seconds after Home, except one opened by an alarm. Alarms have a shortest wait of their own, taken off here. */
    private const val WAITS = "alarm_manager_constants"
    private const val NO_WAIT = "min_futurity=0"
    private val waitList = Regex("[A-Za-z0-9_.,=+-]*")
    private val app = Regex("[A-Za-z0-9_.]+")
    private val services = Regex("[A-Za-z0-9_.:/$-]*")

    private fun isFire(shell: (String) -> String) = shell("getprop ro.product.manufacturer").trim().equals("Amazon", ignoreCase = true)

    /** [shell] runs one command on the TV. Nothing is changed before the last step. [only]: the one app to do this for. */
    fun run(shell: (String) -> String, only: String? = null): End {
        val fire = isFire(shell)
        val ours = shell("pm list packages").lines().map { it.trim().removePrefix("package:") }
            .filter { app.matches(it) && (it.contains("nuvio") || it.contains("onetube")) && (only == null || it == only) }
            .map { it to shell("dumpsys package $it") }
            .filter { (name, about) -> about.contains("$name/$SERVICE") }
        if (ours.isEmpty()) return End.NO_APP
        val (name, about) = ours.firstOrNull { (_, about) -> isChosen(about) } ?: return End.NOT_CHOSEN
        val entry = "$name/$SERVICE"
        val now = listed(shell)
        // Other apps' services stay on. One this can't read safely is better left alone.
        if (!services.matches(now)) throw IOException("Can't read the list")
        if (!fire) shell("appops set $name $BLOCK allow")
        // Some TVs take the service off the list when the app is updated. With this the app puts itself back.
        shell("pm grant $name $KEEP")
        if (entry !in now.split(':')) shell("settings put secure $LISTED '${(now.split(':').filter { it.isNotEmpty() } + entry).joinToString(":")}'")
        if (entry in listed(shell).split(':')) shell("settings put secure accessibility_enabled 1")
        else if (!fire) return End.NOT_KEPT
        else {
            // Fire OS 6 drops that change without a word. An app from before the helper has to be updated first.
            if (!about.contains("$name/$HELPER")) return End.NO_APP
            shell("appops set $name $OVER allow")
            if (!drawsOver(shell, name)) return End.NOT_KEPT
        }
        // Only a Fire TV holds other apps back after Home.
        if (!fire) return End.DONE
        // Home already works at this point, so nothing here may turn that into a failure.
        return if (runCatching { noWait(shell, true) }.getOrDefault(false)) End.DONE else End.DONE_SLOWER
    }

    /** Puts back everything [run] changed. */
    fun undo(shell: (String) -> String): End {
        val now = listed(shell)
        if (!services.matches(now)) throw IOException("Can't read the list")
        // Or the app would switch it on again.
        shell("pm list packages").lines().map { it.trim().removePrefix("package:") }
            .filter { app.matches(it) && "$it/$SERVICE" in now.split(':') }.forEach { shell("pm revoke $it $KEEP") }
        val all = now.split(':').filter { it.isNotEmpty() }
        val others = all.filter { !it.endsWith("/$SERVICE") }
        if (others.size != all.size) {
            if (others.isEmpty()) shell("settings delete secure $LISTED")
            else shell("settings put secure $LISTED '${others.joinToString(":")}'")
        }
        if (!isFire(shell)) return if (listed(shell).split(':').none { it.endsWith("/$SERVICE") }) End.UNDONE else End.NOT_KEPT
        val helped = shell("pm list packages").lines().map { it.trim().removePrefix("package:") }
            .filter { app.matches(it) && (it.contains("nuvio") || it.contains("onetube")) && drawsOver(shell, it) }
            .filter { shell("dumpsys package $it").contains("$it/$HELPER") }
        helped.forEach { shell("appops set $it $OVER default") }
        val gone = listed(shell).split(':').none { it.endsWith("/$SERVICE") } && helped.none { drawsOver(shell, it) }
        return if (noWait(shell, false) && gone) End.UNDONE else End.NOT_KEPT
    }

    /** Android 12 and later keep this somewhere else. Anything the TV or another app set beside it stays. */
    private fun noWait(shell: (String) -> String, on: Boolean): Boolean {
        if ((shell("getprop ro.build.version.sdk").trim().toIntOrNull() ?: 0) >= 31) {
            shell(if (on) "device_config put alarm_manager min_futurity 0" else "device_config delete alarm_manager min_futurity")
            return (shell("device_config get alarm_manager min_futurity").trim() == "0") == on
        }
        fun read() = shell("settings get global $WAITS").trim().let { if (it == "null") "" else it }
        val now = read()
        if (!waitList.matches(now)) return false
        val rest = now.split(',').filter { it.isNotEmpty() && !it.startsWith("min_futurity=") }
        when {
            on && NO_WAIT !in now.split(',') -> shell("settings put global $WAITS '${(rest + NO_WAIT).joinToString(",")}'")
            !on && NO_WAIT in now.split(',') -> shell(if (rest.isEmpty()) "settings delete global $WAITS" else "settings put global $WAITS '${rest.joinToString(",")}'")
        }
        return (NO_WAIT in read().split(',')) == on
    }

    private fun drawsOver(shell: (String) -> String, name: String) = shell("appops get $name $OVER").contains("$OVER: allow")

    private fun listed(shell: (String) -> String) = shell("settings get secure $LISTED").trim().let { if (it == "null") "" else it }

    /** The TV app switches its Home entry on when the person chooses it as their Home screen. */
    internal fun isChosen(about: String): Boolean = about.lines().map { it.trim() }.let { lines ->
        val at = lines.indexOf("enabledComponents:")
        at >= 0 && lines.drop(at + 1).takeWhile { it.isNotEmpty() && !it.endsWith(":") }.contains(ENTRY)
    }
}
