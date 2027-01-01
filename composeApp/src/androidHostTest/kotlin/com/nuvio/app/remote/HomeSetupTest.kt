package com.nuvio.app.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeSetupTest {
    private val service = "com.nuvio.tv.launcher.HomeButtonService"

    /** A pretend Fire TV's shell, with answers in the shape a real one gives. */
    private class Tv(var listed: String = "null", val maker: String = "Amazon", val chosen: Boolean = true, val old: Boolean = false, val keeps: Boolean = true, val sdk: Int = 28, var waits: String = "null", val keepsWait: Boolean = true, val helper: Boolean = true, val allowsOver: Boolean = true) {
        var over = "No operations."
        var newer = "null"
        var grants = false
        val changes = mutableListOf<String>()
        fun shell(c: String): String = when {
            c == "getprop ro.product.manufacturer" -> "$maker\n"
            c == "pm list packages" -> "package:com.amazon.tv.settings\npackage:app.onetube.tv\npackage:com.nuvio.music.test\n"
            c == "dumpsys package app.onetube.tv" -> "Packages:\n  Package [app.onetube.tv]\n"
            c == "dumpsys package com.nuvio.music.test" -> if (old) "" else """
Service Resolver Table:
        c0edd6b com.nuvio.music.test/com.nuvio.tv.launcher.HomeButtonService filter 1222f9
${if (helper) "        d1edd6b com.nuvio.music.test/com.nuvio.tv.launcher.HomeWatchService filter 2222f9" else ""}
    User 0: installed=true
      disabledComponents:
        com.example.Other
${if (chosen) "      enabledComponents:\n        com.nuvio.tv.launcher.HomeEntryActivity" else "        com.nuvio.tv.launcher.HomeEntryActivity"}

"""
            c == "settings get secure enabled_accessibility_services" -> "$listed\n"
            c.startsWith("settings put secure enabled_accessibility_services '") -> { changes += c; if (keeps) listed = c.substringAfter("'").removeSuffix("'"); "" }
            c == "settings put secure accessibility_enabled 1" -> { changes += c; "" }
            c == "settings delete secure enabled_accessibility_services" -> { changes += c; listed = "null"; "Deleted 1 rows" }
            c == "appops get app.onetube.tv SYSTEM_ALERT_WINDOW" -> "No operations.\n"
            c == "appops get com.nuvio.music.test SYSTEM_ALERT_WINDOW" -> "$over\n"
            c == "appops set com.nuvio.music.test SYSTEM_ALERT_WINDOW allow" -> { changes += c; if (allowsOver) over = "SYSTEM_ALERT_WINDOW: allow; time=+2m1s ago"; "" }
            c == "appops set com.nuvio.music.test SYSTEM_ALERT_WINDOW default" -> { changes += c; over = "No operations."; "" }
            c == "appops set com.nuvio.music.test ACCESS_RESTRICTED_SETTINGS allow" -> { changes += c; "" }
            c == "pm grant com.nuvio.music.test android.permission.WRITE_SECURE_SETTINGS" -> { grants = true; "" }
            c == "pm revoke com.nuvio.music.test android.permission.WRITE_SECURE_SETTINGS" -> { grants = false; "" }
            c == "getprop ro.build.version.sdk" -> "$sdk\n"
            c == "settings get global alarm_manager_constants" -> "$waits\n"
            c.startsWith("settings put global alarm_manager_constants '") -> { changes += c; if (keepsWait) waits = c.substringAfter("'").removeSuffix("'"); "" }
            c == "settings delete global alarm_manager_constants" -> { changes += c; waits = "null"; "" }
            c == "device_config put alarm_manager min_futurity 0" -> { changes += c; newer = "0"; "" }
            c == "device_config delete alarm_manager min_futurity" -> { changes += c; newer = "null"; "" }
            c == "device_config get alarm_manager min_futurity" -> "$newer\n"
            else -> error("Not expected: $c")
        }
    }

    @Test fun turnsItOnAndKeepsOtherServices() {
        val tv = Tv(listed = "com.other/.Reader:com.more/com.more.Inner\$Service")
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
        assertEquals("com.other/.Reader:com.more/com.more.Inner\$Service:com.nuvio.music.test/$service", tv.listed)
        // Doing it again changes nothing in the list.
        tv.changes.clear()
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
        assertEquals(listOf("settings put secure accessibility_enabled 1"), tv.changes)
    }

    @Test fun takesTheWaitOffAndPutsEverythingBack() {
        val tv = Tv(listed = "com.other/.Reader", waits = "min_interval=1m,min_futurity=9000")
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
        assertEquals("min_interval=1m,min_futurity=0", tv.waits)
        assertEquals(HomeSetup.End.UNDONE, HomeSetup.undo(tv::shell))
        assertEquals("com.other/.Reader" to "min_interval=1m", tv.listed to tv.waits)
        tv.changes.clear()
        assertEquals(HomeSetup.End.UNDONE, HomeSetup.undo(tv::shell))
        assertEquals(emptyList(), tv.changes)

        for (sdk in listOf(28, 34)) Tv(sdk = sdk).let {
            assertEquals(HomeSetup.End.DONE, HomeSetup.run(it::shell))
            assertEquals(if (sdk == 28) "min_futurity=0" to "null" else "null" to "0", it.waits to it.newer)
            assertEquals(HomeSetup.End.UNDONE, HomeSetup.undo(it::shell))
            assertEquals(listOf("null", "null", "null"), listOf(it.waits, it.newer, it.listed))
        }
    }

    @Test fun homeStillWorksWhereTheWaitStays() {
        assertEquals(HomeSetup.End.DONE_SLOWER, HomeSetup.run(Tv(keepsWait = false)::shell))
        val odd = Tv(waits = "a='b; reboot")
        assertEquals(HomeSetup.End.DONE_SLOWER, HomeSetup.run(odd::shell))
        assertEquals("a='b; reboot", odd.waits)
    }

    @Test fun startsAnEmptyList() {
        for (empty in listOf("null", "")) Tv(listed = empty).let { tv ->
            assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
            assertEquals("com.nuvio.music.test/$service", tv.listed)
        }
    }

    @Test fun changesNothingWhenItShouldNot() {
        for ((tv, end) in listOf(Tv(old = true) to HomeSetup.End.NO_APP, Tv(chosen = false) to HomeSetup.End.NOT_CHOSEN)) {
            assertEquals(end, HomeSetup.run(tv::shell))
            assertEquals(emptyList(), tv.changes)
        }
        val odd = Tv(listed = "a/b'; reboot '")
        assertFailsWith<IOException> { HomeSetup.run(odd::shell) }
        assertEquals(emptyList(), odd.changes)
    }

    @Test fun liftsTheBlockOnOtherTvs() {
        val tv = Tv(listed = "com.other/.Reader", maker = "XGIMI", sdk = 34)
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
        // First the block, or the TV takes the service off the list again. Nothing about alarms.
        assertEquals(listOf(
            "appops set com.nuvio.music.test ACCESS_RESTRICTED_SETTINGS allow",
            "settings put secure enabled_accessibility_services 'com.other/.Reader:com.nuvio.music.test/$service'",
            "settings put secure accessibility_enabled 1"
        ), tv.changes)
        assertTrue(tv.grants)
        assertEquals(HomeSetup.End.UNDONE, HomeSetup.undo(tv::shell))
        assertFalse(tv.grants)
        assertEquals("com.other/.Reader", tv.listed)
        assertEquals(HomeSetup.End.NOT_KEPT, HomeSetup.run(Tv(maker = "XGIMI", keeps = false)::shell))
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(Tv(maker = "XGIMI")::shell, only = "com.nuvio.music.test"))
        assertEquals(HomeSetup.End.NO_APP, HomeSetup.run(Tv(maker = "XGIMI")::shell, only = "app.onetube.tv"))
    }

    @Test fun usesTheHelperWhereTheTvDropsTheChange() {
        val tv = Tv(keeps = false, sdk = 25)
        assertEquals(HomeSetup.End.DONE, HomeSetup.run(tv::shell))
        assertEquals(true, tv.over.contains("allow"))
        assertEquals(false, "settings put secure accessibility_enabled 1" in tv.changes)
        assertEquals(HomeSetup.End.UNDONE, HomeSetup.undo(tv::shell))
        assertEquals("No operations." to "null", tv.over to tv.waits)
    }

    @Test fun saysWhenTheTvDidNotKeepIt() {
        assertEquals(HomeSetup.End.NOT_KEPT, HomeSetup.run(Tv(keeps = false, allowsOver = false)::shell))
        assertEquals(HomeSetup.End.NO_APP, HomeSetup.run(Tv(keeps = false, helper = false)::shell))
    }

    /** ADB's side, written from its description: checks the numbers, the signature and the key. */
    private class FakeAdb(private val knows: Boolean, private val allows: Boolean = true) : AutoCloseable {
        val server = ServerSocket(0)
        val failure = AtomicReference<Throwable>()
        private val token = ByteArray(20) { (it * 7).toByte() }
        private var signature = ByteArray(0)
        var askedBy = ""

        private val run = thread {
            try {
                server.accept().use { s ->
                    val i = DataInputStream(s.getInputStream())
                    fun read(): Triple<Int, IntArray, ByteArray> {
                        val h = ByteBuffer.wrap(ByteArray(24).also(i::readFully)).order(ByteOrder.LITTLE_ENDIAN)
                        val v = IntArray(6) { h.getInt() }
                        val d = ByteArray(v[3]).also(i::readFully)
                        check(v[5] == v[0].inv() && v[4] == d.sumOf { it.toInt() and 0xff })
                        return Triple(v[0], v, d)
                    }
                    fun write(c: String, a: Int, b: Int, d: ByteArray = byteArrayOf()) {
                        val n = ByteBuffer.wrap(c.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getInt()
                        s.getOutputStream().write(ByteBuffer.allocate(24 + d.size).order(ByteOrder.LITTLE_ENDIAN).putInt(n).putInt(a).putInt(b).putInt(d.size).putInt(d.sumOf { it.toInt() and 0xff }).putInt(n.inv()).put(d).array())
                    }
                    fun name(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array().decodeToString()
                    check(name(read().first) == "CNXN")
                    write("AUTH", 1, 0, token)
                    read().let { (c, v, d) -> check(name(c) == "AUTH" && v[1] == 2); signature = d }
                    if (!knows) {
                        write("AUTH", 1, 0, token)
                        val (c, v, d) = read()
                        check(name(c) == "AUTH" && v[1] == 3)
                        check(d.last() == 0.toByte())
                        val (key, who) = d.decodeToString().trimEnd('\u0000').split(' ')
                        askedBy = who
                        verify(Base64.getDecoder().decode(key))
                        if (!allows) { i.read(); return@use }
                    }
                    write("CNXN", 0x01000000, 4096, "device::".toByteArray())
                    while (true) {
                        val (c, v, d) = try { read() } catch (_: java.io.EOFException) { return@use }
                        if (name(c) != "OPEN") continue
                        write("OKAY", 9, v[1])
                        val said = d.decodeToString().trimEnd('\u0000').removePrefix("shell:")
                        for (part in listOf("you said ", said, "\r\n")) {
                            write("WRTE", 9, v[1], part.toByteArray())
                            check(name(read().first) == "OKAY")
                        }
                        write("CLSE", 9, v[1])
                    }
                }
            } catch (_: java.net.SocketException) { } catch (e: Throwable) { failure.set(e) }
        }

        private fun verify(b: ByteArray) {
            check(b.size == 524)
            val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            check(n.getInt() == 64)
            val inverse = n.getInt()
            fun number() = BigInteger(1, ByteArray(256).also(n::get).reversedArray())
            val modulus = number()
            val rr = number()
            val exponent = n.getInt()
            check(modulus.toInt() * inverse == -1)
            check(rr == BigInteger.TWO.pow(4096).mod(modulus))
            val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent.toBigInteger()))
            val plain = Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.DECRYPT_MODE, public); doFinal(signature) }
            check(plain.size == 35 && plain.takeLast(20) == token.toList())
        }

        override fun close() { server.close(); run.join(3000); failure.get()?.let { throw it } }
    }

    @Test fun aNewPhoneIsAskedAboutThenLetIn() = runBlocking {
        FakeAdb(knows = false).use { tv ->
            var asked = 0
            val said = TvAdb.use("127.0.0.1", AdbKey(AdbKey.make()), port = tv.server.localPort, asking = { asked++ }) { it.shell("one") + it.shell("two") }
            assertEquals("you said one\nyou said two\n", said)
            assertEquals(1, asked)
            assertEquals("NuvioOne@phone", tv.askedBy)
        }
    }

    /** An older Fire TV hangs up at once while something else is connected. */
    @Test fun aTvThatIsTakenSaysSo() = runBlocking<Unit> {
        ServerSocket(0).use { server ->
            val tv = thread { runCatching { server.accept().use { s -> s.getInputStream().read(ByteArray(64)) } } }
            assertFailsWith<TvBusy> { TvAdb.use("127.0.0.1", AdbKey(AdbKey.make()), port = server.localPort) { it.shell("one") } }
            tv.join(3000)
        }
    }

    @Test fun aKnownPhoneIsLetStraightIn() = runBlocking {
        FakeAdb(knows = true).use { tv ->
            assertEquals("you said x\n", TvAdb.use("127.0.0.1", AdbKey(AdbKey.make()), port = tv.server.localPort, asking = { error("Asked") }) { it.shell("x") })
        }
    }

    @Test fun cancelEndsTheWaitForAllow() = runBlocking {
        FakeAdb(knows = false, allows = false).use { tv ->
            val waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = launch(Dispatchers.IO) { TvAdb.use("127.0.0.1", AdbKey(AdbKey.make()), port = tv.server.localPort, asking = { waiting.complete(Unit) }) { it.shell("x") } }
            withTimeout(5000) { waiting.await(); job.cancel(); job.join() }
        }
    }

    @Test fun nothingThereIsAnError() {
        val port = ServerSocket(0).use { it.localPort }
        assertFailsWith<IOException> { runBlocking { TvAdb.use("127.0.0.1", AdbKey(AdbKey.make()), port = port) { } } }
    }

    @Test fun theKeyIsKept() {
        val file = File.createTempFile("adb", ".key")
        try {
            val first = AdbKey.load(file).public("a").toList()
            assertEquals(first, AdbKey.load(file).public("a").toList())
        } finally { file.delete() }
    }

    /** Android's own key code isn't the JVM's. These are the two it is made of. */
    @Test fun theKeyWorksWithAndroidsCrypto() {
        for (name in listOf("org.conscrypt.OpenSSLProvider", "org.bouncycastle.jce.provider.BouncyCastleProvider")) {
            val provider = Class.forName(name).getDeclaredConstructor().newInstance() as java.security.Provider
            val had = java.security.Security.getProvider(provider.name) != null
            java.security.Security.removeProvider(provider.name)
            java.security.Security.insertProviderAt(provider, 1)
            try {
                theKeyIsKept()
                aNewPhoneIsAskedAboutThenLetIn()
                matchesTheRealTool()
            } finally {
                java.security.Security.removeProvider(provider.name)
                if (had) java.security.Security.addProvider(provider)
            }
        }
    }

    /** Against the real tool, where its place is given: both must write the same public key. */
    @Test fun matchesTheRealTool() {
        val tool = System.getenv("ADB_TOOL") ?: return
        val made = AdbKey.make()
        val file = File.createTempFile("adb", ".pem")
        try {
            file.writeText("-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(made.encoded) + "\n-----END PRIVATE KEY-----\n")
            val said = ProcessBuilder(tool, "pubkey", file.path).start().inputStream.bufferedReader().readText()
            assertEquals(said.trim().substringBefore(' '), AdbKey(made).public("x").decodeToString().substringBefore(' '))
        } finally { file.delete() }
    }
}
