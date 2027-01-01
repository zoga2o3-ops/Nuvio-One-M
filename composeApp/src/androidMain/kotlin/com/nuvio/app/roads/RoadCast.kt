package com.nuvio.app.roads

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the maker changed about who a road map introduces. Everybody else is worked out from the
 * titles' casts on each device, so no names or pictures travel along that the app didn't look up itself.
 */
@Immutable
data class RoadCastChoice(
    /** Nobody is introduced on this road. */
    val off: Boolean = false,
    /** Taken out, and put in, by [RoadCasting.key]. */
    val out: Set<String> = emptySet(),
    val into: Set<String> = emptySet()
) {
    val isDefault: Boolean get() = !off && out.isEmpty() && into.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        if (off) put("off", true)
        if (out.isNotEmpty()) put("out", JSONArray(out))
        if (into.isNotEmpty()) put("in", JSONArray(into))
    }

    companion object {
        private const val MAX = 500

        /** Whatever isn't valid is left out: it only decides which faces are shown. */
        fun of(o: JSONObject?): RoadCastChoice {
            fun keys(name: String): Set<String> = o?.optJSONArray(name)
                ?.let { a -> (0 until minOf(a.length(), MAX)).mapNotNullTo(LinkedHashSet()) { a.optString(it).takeIf { k -> k.isNotBlank() && k.length <= RoadCasting.MAX_KEY } } }.orEmpty()
            return if (o == null) RoadCastChoice() else RoadCastChoice(o.optBoolean("off"), keys("out"), keys("in"))
        }
    }
}

/** A title's characters: the ones it introduces unless somebody changes that, and who else there is to choose from. */
@Immutable
data class TitleCast(val auto: List<FranchiseCharacter>, val spare: List<FranchiseCharacter> = emptyList())

/** Somebody a chapter can introduce, where the road first meets them. */
@Immutable
data class RoadFace(val who: FranchiseCharacter, val key: String, val node: FranchiseNode, val auto: Boolean, val on: Boolean)

@Immutable
data class RoadIntro(val title: String, val faces: List<RoadFace>) {
    val chosen: Int get() = faces.count { it.on }
}

/** Works out who each chapter of a road map introduces. */
internal object RoadCasting {
    /** A chapter's card has room for this many. */
    const val MAX = 9
    /** The main cast of one title. */
    const val BILLED = 12
    const val MAX_KEY = 300
    /** How many a chapter offers beside the chosen ones. */
    private const val OFFERED = 40

    private val notes = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val spaces = Regex("\\s+")
    private val marks = Regex("[^\\p{L}\\p{N}]+")
    private val nobody = Regex("(?i)(self|himself|herself|themselves|narrator|host|various|additional voices?)\\b.*")

    fun key(c: FranchiseCharacter): String = "${c.name}|${c.actor}".lowercase().take(MAX_KEY)

    /** A name as TMDB writes it, or null when it is no character: "Marlin (voice)" is Marlin, and "Self" is nobody. */
    fun character(name: String?, actor: String?, image: String?): FranchiseCharacter? {
        if (name == null || actor.isNullOrBlank() || name.contains("uncredited", ignoreCase = true)) return null
        val clean = name.replace(notes, "").replace(spaces, " ").trim()
        if (clean.isEmpty() || nobody.matches(clean)) return null
        return FranchiseCharacter(clean.take(120), actor.replace(spaces, " ").trim().take(120), image?.removePrefix("/")?.ifBlank { null })
    }

    /** "Tony Stark / Iron Man" goes by either. */
    private fun names(c: FranchiseCharacter): Set<String> = c.name.lowercase().split('/')
        .mapTo(HashSet()) { n -> n.replace(marks, " ").trim().removePrefix("the ").ifEmpty { n.trim() } }

    /** The same person playing the same character, even when two lists don't write the name quite the same. */
    fun same(a: FranchiseCharacter, b: FranchiseCharacter): Boolean =
        FranchiseRepository.faceKey(a.actor) == FranchiseRepository.faceKey(b.actor) && names(a).any { it in names(b) }

    /** Who the road has met so far. */
    private class Met {
        private val by = HashMap<String, MutableSet<String>>()
        fun knows(c: FranchiseCharacter): Boolean = by[FranchiseRepository.faceKey(c.actor)]?.let { k -> names(c).any { it in k } } == true
        fun add(c: FranchiseCharacter): Boolean {
            val known = by.getOrPut(FranchiseRepository.faceKey(c.actor)) { HashSet() }
            val names = names(c)
            return names.none { it in known }.also { known += names }
        }
    }

    private fun covers(listed: FranchiseNode, node: FranchiseNode): Boolean {
        if (listed.tv != node.tv || !(listed.tmdb != null && listed.tmdb == node.tmdb || listed.imdb != null && listed.imdb == node.imdb)) return false
        if (listed.seasons.isNotEmpty() && node.seasons.isNotEmpty() && listed.seasons.none { it in node.seasons }) return false
        val a = listed.episodeFrom ?: return true
        val b = node.episodeFrom ?: return true
        return a <= (node.episodeTo ?: Int.MAX_VALUE) && b <= (listed.episodeTo ?: Int.MAX_VALUE)
    }

    /**
     * The cast of [node] out of [billed], its main cast in billing order. For a title on one of the app's own road maps
     * ([packs]) our list decides, with whoever that road map had already met before it: this road may start later.
     */
    fun titleCast(node: FranchiseNode, packs: List<FranchisePack>, billed: List<FranchiseCharacter>): TitleCast {
        val listed = ArrayList<FranchiseCharacter>()
        val before = ArrayList<FranchiseCharacter>()
        for (p in packs) {
            val order = p.nodesOf(p.routes.first())
            if (order.all { it.introduces.isEmpty() }) continue
            val at = order.indices.filter { covers(order[it], node) }
            if (at.isEmpty()) continue
            at.forEach { i -> order[i].introduces.forEach { c -> if (listed.none { same(it, c) }) listed += c } }
            before += order.take(at.first()).flatMap { it.introduces }
        }
        if (listed.isEmpty() && before.isEmpty()) return TitleCast(billed)
        fun face(c: FranchiseCharacter) = if (c.image != null) c else c.copy(image = billed.firstOrNull { same(it, c) }?.image)
        val auto = ArrayList<FranchiseCharacter>()
        billed.forEach { b -> if (listed.none { same(it, b) }) before.firstOrNull { same(it, b) }?.let { c -> if (auto.none { same(it, c) }) auto += face(c) } }
        listed.mapTo(auto, ::face)
        return TitleCast(auto, billed.filter { b -> auto.none { same(it, b) } })
    }

    /**
     * Who each chapter of [nodes] introduces: a character once, where the road first meets them, and up to [MAX] a
     * chapter, taken from its titles in turn. A title that isn't in [casts] yet introduces nobody.
     */
    fun intros(nodes: List<FranchiseNode>, casts: Map<String, TitleCast>, choice: RoadCastChoice): List<RoadIntro> {
        val met = Met()
        val others = Met()
        // Somebody the road introduces later isn't also offered where they only pass by.
        val introduced = Met().apply { nodes.forEach { n -> casts[castKey(n)]?.auto?.forEach(::add) } }
        val out = ArrayList<RoadIntro>()
        var start = 0
        for (end in 1..nodes.size) {
            if (end < nodes.size && nodes[end].group == nodes[start].group) continue
            val lists = nodes.subList(start, end).map { n ->
                val c = casts[castKey(n)] ?: TitleCast(emptyList())
                val auto = c.auto.filter(met::add)
                Triple(n, auto, c.spare.filter { !introduced.knows(it) && others.add(it) })
            }
            val picked = LinkedHashSet<String>()
            var i = 0
            while (picked.size < MAX && lists.any { i < it.second.size }) {
                lists.forEach { (_, auto, _) -> auto.getOrNull(i)?.let { if (picked.size < MAX) picked += key(it) } }
                i++
            }
            var on = 0
            var spare = 0
            val faces = lists.flatMap { (n, auto, extra) -> (auto + extra).map { n to it } }.mapNotNull { (n, c) ->
                val k = key(c)
                val automatic = k in picked
                val wanted = (k in choice.into || automatic && k !in choice.out) && on < MAX
                if (wanted) on++ else if (!automatic && ++spare > OFFERED) return@mapNotNull null
                RoadFace(c, k, n, automatic, wanted)
            }.distinctBy { it.key }
            out += RoadIntro(nodes[start].group, faces)
            start = end
        }
        return out
    }

    /** [choice] with [face] put in, or taken out. */
    fun toggle(choice: RoadCastChoice, face: RoadFace): RoadCastChoice {
        val out = choice.out - face.key
        val into = choice.into - face.key
        return if (face.on) choice.copy(out = if (face.auto) out + face.key else out, into = into)
        else choice.copy(out = out, into = if (face.auto) into else into + face.key)
    }

    /** What a cast is looked up by: the title, and which of its seasons. */
    fun castKey(n: FranchiseNode): String = "${if (n.tv) "t" else "m"}:${n.tmdb ?: n.imdb}:${n.seasons.joinToString("+")}:${n.episodeFrom ?: ""}-${n.episodeTo ?: ""}"

    /** The titles and chapters the cast was checked for: when it is no longer the same, it is worth another look. */
    fun checked(items: List<RoadItem>): String = items.joinToString("|") { x ->
        when (x) {
            is RoadItem.Chapter -> "#"
            is RoadItem.Stop -> castKey(x.node())
        }
    }.hashCode().toString(36)

    /** [nodes] with the people their chapters introduce on them. */
    fun fill(nodes: List<FranchiseNode>, casts: Map<String, TitleCast>, choice: RoadCastChoice): List<FranchiseNode> {
        if (choice.off) return nodes
        val by = intros(nodes, casts, choice).flatMap { it.faces }.filter { it.on }.groupBy({ it.node.key }, { it.who })
        return nodes.map { n -> by[n.key]?.let { n.copy(introduces = it) } ?: n }
    }
}
