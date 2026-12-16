package app.convoy

import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.tasks.await

/** Where the group's past rides are saved. Behind an interface so tests can stand in for it. */
interface RideServer {
    /** Calls [onParts] with every part that's new or changed since [since] (server clock), now and whenever there's more. Returns how to stop. */
    fun watch(group: String, since: Long, onParts: (List<RidePart>) -> Unit): () -> Unit

    /** Saves my part and my trail together. Comes back once the server has them, however long there's no signal. */
    suspend fun save(group: String, part: RidePart, trail: String)

    /** Names a ride for everyone, through one of its parts. Comes back once the server has it. */
    suspend fun rename(group: String, partId: String, by: String, text: String)

    /** My odometer readings for a ride that's there already; null takes one away. Comes back once the server has it. */
    suspend fun odometer(group: String, partId: String, start: Int?, end: Int?)

    /** A rider's full trail, as [PathCode] text. Throws without signal. */
    suspend fun trail(group: String, partId: String): String?
}

/**
 * Past rides in the group's part of the Realtime Database, next to its riders and halts:
 *   groups/{code}/rides/{startedAt}_{uid}   one rider's part ([RidePart.fields]), {title}, changedAt
 *   groups/{code}/trails/{startedAt}_{uid}  {uid, path}: their full trail, read only when the ride is opened
 * Anyone with the group code can read them. Nobody can delete them (see database.rules.json).
 */
object FirebaseRides : RideServer {
    private fun group(code: String): DatabaseReference = FirebaseDatabase.getInstance().getReference("groups/$code")

    override fun watch(group: String, since: Long, onParts: (List<RidePart>) -> Unit): () -> Unit {
        val changes = group(group).child("rides").orderByChild("changedAt").startAt(since.toDouble())
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) =
                onParts(snapshot.children.mapNotNull { s -> (s.value as? Map<*, *>)?.let(RidePart::from)?.takeIf { it.id == s.key } })

            override fun onCancelled(error: DatabaseError) {
                Log.w("Convoy", "past rides listener cancelled: ${error.message}")
            }
        }
        changes.addValueEventListener(listener)
        return { changes.removeEventListener(listener) }
    }

    override suspend fun save(group: String, part: RidePart, trail: String) {
        // Field by field, so saving again (the answer got lost) leaves a name the group gave it alone.
        val fields = part.fields() + ("changedAt" to ServerValue.TIMESTAMP)
        val title = part.title?.let { mapOf("rides/${part.id}/title" to title(part.uid, it.text)) }.orEmpty()
        group(group).updateChildren(
            fields.mapKeys { "rides/${part.id}/${it.key}" } + title + ("trails/${part.id}" to mapOf("uid" to part.uid, "path" to trail))
        ).await()
    }

    override suspend fun rename(group: String, partId: String, by: String, text: String) {
        group(group).child("rides/$partId").updateChildren(mapOf("title" to title(by, text), "changedAt" to ServerValue.TIMESTAMP)).await()
    }

    override suspend fun odometer(group: String, partId: String, start: Int?, end: Int?) {
        group(group).child("rides/$partId")
            .updateChildren(mapOf("odoStart" to start, "odoEnd" to end, "changedAt" to ServerValue.TIMESTAMP)).await()
    }

    override suspend fun trail(group: String, partId: String): String? =
        group(group).child("trails/$partId/path").get().await().value as? String

    private fun title(by: String, text: String) = mapOf("text" to text, "by" to by, "ts" to ServerValue.TIMESTAMP)
}
