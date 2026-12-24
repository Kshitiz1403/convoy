package app.convoy

import org.json.JSONArray
import org.json.JSONObject

/** A group I'm in, with what this phone last heard of it: the list of groups has to work without a signal too. */
data class MyGroup(
    val code: String,
    /** Everyone else in it, by name. */
    val friends: List<String> = emptyList(),
    /** When anybody in it last rode; 0 if not known. */
    val rodeAt: Long = 0,
    /** When I last had it open. */
    val openedAt: Long = 0,
)

/** Someone with my name, and where. */
data class Namesake(val name: String, val where: String)

/**
 * The groups I'm in. One of them is open: its friends, places and rides are what Convoy shows, and a ride is with that one.
 * The others still reach me with ride invites and SOS. Pure logic, unit-tested; [Ride] keeps it on this phone.
 */
object Groups {
    fun parse(json: String?): List<MyGroup> = runCatching {
        val list = JSONArray(json ?: return emptyList())
        (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val friends = o.optJSONArray("friends") ?: JSONArray()
            MyGroup(o.getString("code"), (0 until friends.length()).map(friends::getString), o.optLong("rodeAt"), o.optLong("openedAt"))
        }.distinctBy { it.code }
    }.getOrDefault(emptyList())

    fun toJson(groups: List<MyGroup>): String = JSONArray().apply {
        for (g in groups) put(JSONObject().put("code", g.code).put("friends", JSONArray(g.friends)).put("rodeAt", g.rodeAt).put("openedAt", g.openedAt))
    }.toString()

    /** With [code] in it: up to 0.46.0 there was only the one group, which wasn't in any list. */
    fun with(groups: List<MyGroup>, code: String?): List<MyGroup> =
        if (code == null || groups.any { it.code == code }) groups else groups + MyGroup(code)

    fun opened(groups: List<MyGroup>, code: String, now: Long): List<MyGroup> =
        with(groups, code).map { if (it.code == code) it.copy(openedAt = now) else it }

    fun without(groups: List<MyGroup>, code: String): List<MyGroup> = groups.filter { it.code != code }

    /** The one to open after leaving another: where I was last. */
    fun next(groups: List<MyGroup>): MyGroup? = groups.maxByOrNull { it.openedAt }

    /** What the server says about who's in a group. */
    fun heard(groups: List<MyGroup>, code: String, riders: Collection<Rider>, myId: String?): List<MyGroup> = groups.map { g ->
        if (g.code != code) g
        // Positions come every few seconds, and nobody needs to know to the minute.
        else g.copy(friends = friends(riders, myId), rodeAt = riders.maxOfOrNull { it.ts }.takeIf { (it ?: 0) - g.rodeAt > 10 * 60_000L } ?: g.rodeAt)
    }

    /** By name, so a group always reads the same. Someone who reinstalled is in it twice, under one name; so am I. */
    fun friends(riders: Collection<Rider>, myId: String?): List<String> {
        val me = riders.firstOrNull { it.uid == myId }?.name
        return riders.filter { it.uid != myId && it.name.isNotBlank() && it.name != "?" && !it.name.equals(me, ignoreCase = true) }
            .map { it.name }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    }

    /** The other groups, as they're listed: someone riding first, then the one I had open last. */
    fun others(groups: List<MyGroup>, open: String, riding: Map<String, List<String>>): List<MyGroup> =
        groups.filter { it.code != open }.sortedWith(compareBy({ riding[it.code].isNullOrEmpty() }, { -it.openedAt }))

    /** Who's on a ride there right now. */
    fun riding(riders: Collection<Rider>, myId: String?, now: Long): List<String> = friends(riders.filter { Names.ridingNow(it, now) }, myId)

    /** As the title of a line: "Meera and Ravi", "Group K7QX2M". */
    fun title(g: MyGroup): String = if (g.friends.isEmpty()) "Group ${g.code}" else label(g)

    /** In a sentence: "the group with Meera and Ravi", "group K7QX2M". */
    fun inWords(g: MyGroup): String = if (g.friends.isEmpty()) "group ${g.code}" else "the group with ${label(g)}"

    /** Where a push is from: "your group with Meera". [sender] is in its title already. */
    fun from(g: MyGroup, sender: String): String {
        val others = g.friends.filter { !it.equals(sender, ignoreCase = true) }
        return if (others.isEmpty()) "group ${g.code}" else "your group with ${who(others)}"
    }

    /** What a group is called: "Meera and Ravi", "Kabir, Meera and 2 more". With nobody else in it yet, its code. */
    fun label(g: MyGroup): String = if (g.friends.isEmpty()) g.code else who(g.friends)

    /** Someone who goes by [name] already, in the open group ([riders]) or one of the [others]: names are the same everywhere. */
    fun namesake(name: String, riders: Collection<Rider>, myId: String?, others: List<MyGroup>): Namesake? {
        Names.taken(name, riders, myId)?.let { return Namesake(it.name, "this group") }
        val mine = Names.clean(name)
        for (g in others) g.friends.firstOrNull { Names.clean(it).equals(mine, ignoreCase = true) }?.let { return Namesake(it, from(g, it)) }
        return null
    }

    fun who(names: List<String>): String = RideText.names(if (names.size > 3) names.take(2) + "${names.size - 2} more" else names)
}
