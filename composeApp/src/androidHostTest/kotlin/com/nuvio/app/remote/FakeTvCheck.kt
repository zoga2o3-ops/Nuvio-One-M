package com.nuvio.app.remote

import com.nuvio.one.link.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.UUID

// Run as a JVM main with the pretend TV's runtime classpath in FAKE_TV_CP.
fun main() = runBlocking {
    val pin = Keys.code()
    val process = ProcessBuilder("java", "-cp", requireNotNull(System.getenv("FAKE_TV_CP")),
        "FakeTvKt", LINK_PORT.toString(), pin).redirectErrorStream(true).start()
    val input = process.outputStream.bufferedWriter()
    fun command(value: String) { input.write(value + "\n"); input.flush() }
    val host = "127.0.0.1"
    val id = UUID.randomUUID().toString()
    var key: String? = null
    try {
        withTimeout(30000) {
            val output = process.inputStream.bufferedReader()
            check(output.readLine()?.startsWith("ready") == true)
            val tv = checkNotNull(hello(tvClient, host))
            val events = Channel<Msg>(64)
            suspend fun state() = events.receive() as State
            var prompts = 0
            fun connect() = TvSession(id, "Phone").let { session ->
                session to launch {
                    session.run(tvClient, host, tv, key, { key = it }, { bad ->
                        check(bad == (prompts++ == 1))
                        session.type(if (bad) pin else if (pin == "0000") "0001" else "0000")
                    }) { if (it !is Picks) events.trySend(it) }
                }
            }
            val (first, job) = connect()
            state()
            check(prompts == 2 && key != null)
            first.send(Play("s1"))
            check(state().play?.loading == true)
            val show = checkNotNull(state().play)
            check(!show.loading)
            first.send(Art(show.art, 960))
            check((events.receive() as Picture).jpeg.isNotEmpty())
            first.send(Key("pp"))
            val paused = checkNotNull(state().play)
            check(paused.paused)
            first.send(Key("ff"))
            check(state().play?.pos == paused.pos + 10_000)
            first.send(Key("rew"))
            check(state().play?.pos == paused.pos)
            first.send(Track("audio", show.audio.last().id))
            check(state().play?.audio?.last()?.on == true)
            first.send(Track("subtitles", show.subtitles.last().id))
            check(state().play?.subtitles?.last()?.on == true)
            first.send(NextEpisode)
            check(state().play?.next == "")
            first.send(Stop)
            check(state().play == null)
            first.send(Play("c0"))
            state()
            val channel = checkNotNull(state().play)
            first.send(com.nuvio.one.link.Channel(1))
            state()
            check(state().play?.channel != channel.channel)
            first.send(Play("u1"))
            state()
            val song = checkNotNull(state().play)
            first.send(Song(1))
            state()
            check(state().play?.id != song.id)
            command("sound none")
            check(state().sound.mode == "none")
            command("sound app")
            check(state().sound.low)
            first.send(Volume(1))
            check(state().sound.level == 7)
            first.send(Volume(-1))
            check(state().sound.level == 6)
            check(Sound("app", 30).low && !Sound("app", 31).low && !Sound("tv", 0).low)
            first.send(Volume(full = true))
            check(state().sound.share == 1f)
            first.send(Volume(mute = true))
            check(state().sound.low)
            command("theme e53935 ffffff")
            check(state().theme.accent == "#e53935")
            command("drop")
            job.join()
            val second = connect().second
            state()
            command("off")
            second.join()
            check(hello(tvClient, host) == null)
            command("on")
            while (hello(tvClient, host) == null) delay(50)
            val third = connect().second
            state()
            command("forget")
            check(events.receive() == Denied)
            third.join()
            val fourth = connect().second
            check(events.receive() == Denied)
            fourth.join()
            check(prompts == 2)
            println("PASS playback, pictures, tracks, channels, songs, pairing, wrong code, sound, theme, reconnect, offline, removal, denied login")
        }
    } finally {
        process.destroyForcibly()
        tvClient.dispatcher.executorService.shutdown()
        tvClient.connectionPool.evictAll()
    }
}
