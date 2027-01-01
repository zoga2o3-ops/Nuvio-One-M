package com.nuvio.one.link

/** A remote the TV knows. */
data class KnownRemote(val id: String, val name: String, val kind: String, val key: String)

/**
 * The TV's side of connecting, for one socket. Give it every message until [remote] is set; after that the
 * messages are for the remote service. Made for the TV app to use as it is.
 */
class TvDoor(
    private val tvId: String,
    private val tvName: String,
    private val known: (id: String) -> KnownRemote?,
    /** Shows the code on the TV, with the device's name; null takes it away again. */
    private val showCode: (name: String, code: String?) -> Unit,
    private val save: (KnownRemote) -> Unit,
    private val makeCode: () -> String = Keys::code
) {
    var remote: KnownRemote? = null; private set
    /** The socket should be closed once the answer is sent. */
    var finished = false; private set

    private var asking: KnownRemote? = null
    private var code = ""
    private var left = TRIES
    private var login: KnownRemote? = null
    private var nonces = ""

    fun take(m: Msg): Msg? {
        if (remote != null || finished) return null
        return when (m) {
            is Pair -> {
                if (asking != null) return end(Denied)
                val mine = Keys.fresh(); val pub = Keys.public(mine)
                val key = Keys.shared(mine, m.pub, m.pub, pub) ?: return end(Denied)
                val name = m.name.filter { !it.isISOControl() }.trim().take(40).ifBlank { "Watch" }
                asking = KnownRemote(m.id.take(64), name, m.kind.take(16), key); code = makeCode()
                showCode(name, code)
                PairStart(tvId, tvName, pub)
            }
            is PairCode -> {
                val a = asking ?: return end(Denied)
                if (Keys.same(m.proof, Keys.proof(a.key, "remote", code))) {
                    showCode(a.name, null); save(a); remote = a; PairOk(Keys.proof(a.key, "tv", code))
                } else if (--left > 0) PairNo(left)
                else { showCode(a.name, null); end(PairNo(0)) }
            }
            is Login -> {
                val k = known(m.id) ?: return end(Denied)
                login = k; val n = Keys.nonce(); nonces = m.nonce + "|" + n
                Challenge(n, Keys.proof(k.key, "tv", nonces))
            }
            is Proof -> {
                val k = login ?: return end(Denied)
                if (Keys.same(m.proof, Keys.proof(k.key, "remote", nonces))) { remote = k; null } else end(Denied)
            }
            else -> end(Denied)
        }
    }
    /** The socket closed, or Back was pressed on the TV. */
    fun gone() { asking?.takeIf { remote == null && !finished }?.let { showCode(it.name, null) }; finished = true }
    private fun end(m: Msg): Msg { finished = true; return m }
    companion object { const val TRIES = 3 }
}

/** The remote's side of typing a code. */
class PairingRemote(private val id: String, private val name: String, private val kind: String) {
    private val mine = Keys.fresh()
    private val pub = Keys.public(mine)
    private var key: String? = null
    private var typed = ""
    fun start() = Pair(LINK_VERSION, id, name, kind, pub)
    fun started(m: PairStart): Boolean { key = Keys.shared(mine, m.pub, pub, m.pub); return key != null }
    fun code(c: String): PairCode? = key?.let { typed = c; PairCode(Keys.proof(it, "remote", c)) }
    /** The key to keep, once the TV has proved it has the same one. */
    fun done(m: PairOk): String? = key?.takeIf { Keys.same(m.proof, Keys.proof(it, "tv", typed)) }
}

/** The remote's side of connecting with a key it already has. */
class LoginRemote(private val id: String, private val key: String) {
    private val nonce = Keys.nonce()
    fun start() = Login(LINK_VERSION, id, nonce)
    /** Null when the other side isn't the TV this key was made with. */
    fun answer(m: Challenge): Proof? {
        val n = nonce + "|" + m.nonce
        return if (Keys.same(m.proof, Keys.proof(key, "tv", n))) Proof(Keys.proof(key, "remote", n)) else null
    }
}
